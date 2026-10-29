package com.feige.v2.money.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.money.port.WalletRepository;

/**
 * 钱包用例：入账、冻结/解冻、提现申请与出款。
 *
 * <p>本服务<b>不直接写余额</b>：每一次变更都是一笔账本分录，钱包读模型由
 * {@link LedgerApplicationService} 从分录净增量推导。因此"钱包里凭空多出的钱"在结构上不可能出现。
 *
 * <p>提现是两阶段的：申请时把资金冻结到 FROZEN 槽位并登记 PENDING 结算记录，
 * 出款时以 {@link LedgerBalanceSlot#FROZEN} 消费同一笔结算命令，避免"冻结 + 出款"扣两次。
 */
public class WalletApplicationService {

    private static final String RESOURCE_WALLET = "wallet_account";

    private final LedgerApplicationService ledger;
    private final LedgerRepository ledgerStore;
    private final WalletRepository wallets;
    private final SettlementRepository settlements;
    private final SettlementApplicationService settleUseCase;
    private final IdempotentCommandRepository idempotency;
    private final DomainEventPublisher events;
    private final AuditTrailPort audit;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;

    /**
     * 提现总开关（forum_setting money.withdrawalEnabled，fail-closed）：缺省=允许（既有单测行为不变）。
     * false 时 requestWithdrawal 在冻结分录/登记结算单/幂等占有之前拒绝——不冻结资金、不改账。
     */
    private java.util.function.BooleanSupplier withdrawalEnabled = () -> true;

    /** 提现总开关注入（2026-10-28 backlog）：热读 forum_setting。 */
    public void setWithdrawalEnabled(java.util.function.BooleanSupplier withdrawalEnabled) {
        this.withdrawalEnabled = Objects.requireNonNull(withdrawalEnabled, "withdrawalEnabled");
    }

    public WalletApplicationService(LedgerApplicationService ledger, LedgerRepository ledgerStore,
                                    WalletRepository wallets, SettlementRepository settlements,
                                    SettlementApplicationService settleUseCase, IdempotentCommandRepository idempotency,
                                    DomainEventPublisher events, AuditTrailPort audit, UnitOfWork unitOfWork,
                                    TimeProvider time, MoneyIdGenerator ids) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.ledgerStore = Objects.requireNonNull(ledgerStore, "ledgerStore");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.settleUseCase = Objects.requireNonNull(settleUseCase, "settleUseCase");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    public record SlotCommand(long tenantId, PublicId accountId, Money amount, String businessEventId,
                              PublicId sourceId, String reason, PublicId operatorId, String traceId) {

        public SlotCommand {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(businessEventId, "businessEventId");
            Objects.requireNonNull(sourceId, "sourceId");
        }
    }

    public record WalletActionResult(PublicId accountId, Money available, Money frozen, String businessEventId,
                                     boolean replayed) {
    }

    public record TopUpResult(PublicId walletAccountId, Money amount, boolean replayed, String businessEventId) {
    }

    public record WithdrawalResult(PublicId withdrawalId, PublicId walletAccountId, Money amount,
                                   SettlementRecord.State state, boolean replayed) {
    }

    /**
     * 人工/补偿入账（正常充值入账由支付确认路径完成）。
     *
     * <p>幂等键由调用方给出（通常是补偿工单号派生的确定性字符串），因此同一次补偿重放不会二次加钱。
     */
    public TopUpResult creditTopUp(SlotCommand command) {
        return unitOfWork.inTransaction(() -> creditTopUpInTx(command));
    }

    private TopUpResult creditTopUpInTx(SlotCommand command) {
        LedgerAccount wallet = requireWalletAccount(command.tenantId(), command.accountId(), command.amount());
        LedgerAccount cash = ledger.platformAccount(command.tenantId(), LedgerAccountType.USER_WALLET,
                AccountNature.ASSET);
        cash.requireCurrency(command.amount().currency());
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(cash.accountId(), cash.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE,
                command.amount(), LedgerSourceType.TOP_UP, command.sourceId(), null));
        legs.add(new LedgerLeg(wallet.accountId(), wallet.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE,
                command.amount(), LedgerSourceType.TOP_UP, command.sourceId(), null));
        LedgerApplicationService.PostResult posted = ledger.post(command.businessEventId(), command.tenantId(), legs,
                command.operatorId());
        audit(RESOURCE_WALLET, command.tenantId(), "WALLET_TOP_UP_POSTED", wallet.accountId(),
                posted.replayed() ? "REPLAYED" : "OK",
                "amount=" + command.amount() + " key=" + command.businessEventId(), command.traceId());
        return new TopUpResult(wallet.accountId(), command.amount(), posted.replayed(), command.businessEventId());
    }

    /** 冻结：AVAILABLE -> FROZEN 的同账户双式转移，超额冻结会因 FROZEN 链不足而失败。 */
    public WalletActionResult freeze(SlotCommand command) {
        return slotTransfer(command, true);
    }

    /** 解冻：FROZEN -> AVAILABLE。 */
    public WalletActionResult unfreeze(SlotCommand command) {
        return slotTransfer(command, false);
    }

    /**
     * 提现申请：校验可用余额 -> 冻结资金 -> 登记 PENDING 结算记录。
     *
     * <p>此处不产生出款事实；出款只能由 {@link #completeWithdrawal} 消费已冻结的槽位。
     */
    public WithdrawalResult requestWithdrawal(long tenantId, PublicId walletAccountId, Money amount,
                                             IdempotencyKey idempotencyKey, PublicId operatorId, String traceId) {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        // 提现总开关（money.withdrawalEnabled，fail-closed）：在冻结分录、登记 PENDING 结算单、幂等占有
        // 之前如实抛 CONFLICT——关闭时不冻结资金、不产生任何账变/结算记录。默认 true=行为不变。
        if (!withdrawalEnabled.getAsBoolean()) {
            throw ErrorCode.CONFLICT.of("提现功能当前关闭，请稍后再试");
        }
        // 申请提现 = 冻结分录 + 结算单 + 幂等占有与完成 + 事件 + 审计。半程落地会出现"钱冻住了但没单"，
        // 既不能出款也解不回冻（解冻要按单号找幂等键）。
        return unitOfWork.inTransaction(
                () -> requestWithdrawalInTx(tenantId, walletAccountId, amount, idempotencyKey, operatorId, traceId));
    }

    private WithdrawalResult requestWithdrawalInTx(long tenantId, PublicId walletAccountId, Money amount,
                                                  IdempotencyKey idempotencyKey, PublicId operatorId,
                                                  String traceId) {
        LedgerAccount wallet = requireWalletAccount(tenantId, walletAccountId, amount);
        Instant now = time.now();
        String scopedKey = idempotencyKey.scopedTo(operatorId, "request-withdrawal");
        String digest = walletAccountId.value() + '|' + amount.currency() + ':' + amount.minor();
        // 已完成重放的快路径：与充值下单同款（见 PaymentApplicationService）——
        // 重试不排队等占有行锁，避免同键风暴在锁链尾部饿死到守卫预算耗尽。
        Optional<IdempotentCommandRepository.CommandRecord> decided = idempotency.find(scopedKey);
        if (decided.isPresent() && decided.get().completed()) {
            decided.get().requireSameRequest(digest);
            SettlementRecord prior = settlements.requireById(PublicId.parse(decided.get().resultRef()));
            return new WithdrawalResult(prior.settlementId(), walletAccountId, prior.amount(), prior.state(), true);
        }
        IdempotentCommandRepository.CommandRecord reserved =
                idempotency.reserve(scopedKey, operatorId, digest, now);
        if (!reserved.createdThisCall()) {
            reserved.requireSameRequest(digest);
            if (reserved.completed()) {
                SettlementRecord existing = settlements.requireById(PublicId.parse(reserved.resultRef()));
                return new WithdrawalResult(existing.settlementId(), walletAccountId, existing.amount(),
                        existing.state(), true);
            }
            throw ErrorCode.IDEMPOTENT_REPLAY.of("同一幂等键的提现申请正在处理中");
        }
        WalletAccount view = wallets.find(walletAccountId)
                .orElseGet(() -> WalletAccount.open(walletAccountId, wallet.tenantId(), wallet.ownerId(),
                        wallet.currency(), now));
        if (view.available().isLessThan(amount)) {
            throw ErrorCode.WITHDRAW_INSUFFICIENT_BALANCE
                    .of("钱包 " + walletAccountId + " 可提现余额 " + view.available() + " 不足 " + amount);
        }
        PublicId withdrawalId = ids.next();
        SettlementCommand payout = withdrawalCommand(tenantId, withdrawalId, walletAccountId, amount, now, traceId);
        LedgerApplicationService.PostResult frozen = ledger.post(payout.businessEventId() + ":freeze", tenantId,
                freezeLegs(wallet, amount, withdrawalId), operatorId);
        if (frozen.replayed()) {
            throw ErrorCode.LEDGER_ENTRY_DUPLICATE.of("提现 " + withdrawalId + " 的冻结分录已存在，拒绝重复受理");
        }
        SettlementRecord record = settlements.insert(SettlementRecord.request(payout, withdrawalId, operatorId, now));
        idempotency.complete(scopedKey, withdrawalId.value(), now);
        events.publish(EventKind.WITHDRAWAL_REQUESTED, ids.next(), withdrawalId, tenantId, now, traceId,
                new MoneyEventPayloads.WithdrawalRequested(withdrawalId, walletAccountId, amount,
                        record.businessEventId(), now));
        audit(RESOURCE_WALLET, tenantId, "WITHDRAWAL_REQUESTED", withdrawalId, "OK",
                "amount=" + amount + " wallet=" + walletAccountId, traceId);
        return new WithdrawalResult(withdrawalId, walletAccountId, amount, record.state(), false);
    }

    /**
     * 提现出款：以冻结槽位为付款来源，落 WITHDRAWAL 结算分录。
     *
     * <p>只有 PENDING 可放款（V77 显式前置闸）。这里先读一次只用于快速失败消息；
     * <b>真正的裁决在 {@link SettlementApplicationService#settlePendingOnly} 的事务内行锁上</b>：
     * 旧实现"先读 PENDING、再调用 settle"留了一个窗口——放款方读到 PENDING 后、出款事务提交前，
     * 驳回方先提交（解冻 + FAILED），放款仍按内存里的 PENDING 继续，被驳回的单被放款，
     * 并可能吃掉同钱包其它冻结余额。行锁 + 事务内终态断言把窗口关掉。
     */
    public WithdrawalResult completeWithdrawal(PublicId withdrawalId, PublicId operatorId) {
        return completeWithdrawal(withdrawalId, operatorId, null);
    }

    /** 真实出款渠道是否已接通（控制器据此决定是否解析收款人 openid）。 */
    public boolean payoutGatewayConfigured() {
        return settleUseCase.payoutGatewayConfigured();
    }

    /**
     * 放款重载：{@code payeeIdentifier} 非空且真实出款渠道已接通时，
     * 先走渠道出款预检（fail-closed：渠道拒绝即整单保持 PENDING，账本不动），再落账。
     * 渠道未接通 / 标识为空 = 人工打款 + 台账记录的既有口径，行为与引入前完全一致。
     */
    public WithdrawalResult completeWithdrawal(PublicId withdrawalId, PublicId operatorId,
                                               String payeeIdentifier) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        if (record.state() != SettlementRecord.State.PENDING) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("提现 " + withdrawalId + " 状态 " + record.state()
                    + " 不可放款（只有 PENDING 可以放款）");
        }
        // 渠道出款预检：必须在账本落账**之前**——钱先出去、账后记账；失败即中止（PENDING 可重试，
        // 渠道按幂等键防重复打款）。放在事务外避免跨网络持有行锁。
        // 网关已接通却没有收款人标识时必须拒绝：跳过预检会把"没打款"记成 SETTLED（fail-open）。
        if (settleUseCase.payoutGatewayConfigured()) {
            if (payeeIdentifier == null || payeeIdentifier.isBlank()) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                        "真实出款已启用，但提现账户缺少微信 openid，拒绝按人工口径落账");
            }
            settleUseCase.requestRealPayout(record, payeeIdentifier);
        }
        SettlementCommand payout = payoutCommand(record);
        SettlementApplicationService.SettlementResult settled;
        try {
            settled = settleUseCase.settlePendingOnly(payout, operatorId, LedgerBalanceSlot.FROZEN);
        } catch (V2Exception ex) {
            // 落账失败已被 SettlementApplicationService 在回滚后写成 FAILED；FAILED 不是可驳回/可放款态，
            // 若不同时解冻，这笔冻结额就再也没有释放路径（用户看到"没成"，钱却取不出来）。
            releaseFailedPayout(withdrawalId, operatorId);
            throw ex;
        }
        return new WithdrawalResult(record.settlementId(), record.payerAccountId(), record.amount(),
                settled.state(), settled.ledgerReplayed());
    }

    /**
     * 放款失败后的资金收口：仅当结算单确实停在 FAILED（即失败事实已落库）才解冻。
     * 解冻幂等键与 {@link #rejectWithdrawal} 同源（{@code <event>:unfreeze}），
     * 即便两条路径并发也只可能形成一笔反向分录。
     */
    private void releaseFailedPayout(PublicId withdrawalId, PublicId operatorId) {
        unitOfWork.inTransaction(() -> {
            SettlementRecord record = settlements.requireById(withdrawalId);
            requireWithdrawal(record);
            if (record.state() != SettlementRecord.State.FAILED) {
                return null;
            }
            LedgerAccount wallet = requireWalletAccount(record.tenantId(), record.payerAccountId(), record.amount());
            ledger.post(record.businessEventId() + ":unfreeze", record.tenantId(),
                    unfreezeLegs(wallet, record.amount(), withdrawalId), operatorId);
            audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_PAYOUT_FAILED_RELEASED", withdrawalId,
                    "FAILED", "放款失败已解冻: " + record.failureReason(), record.traceId());
            return null;
        });
    }

    /** 提现被拒：解冻回到 AVAILABLE，并把结算记录置 FAILED（不出款）。 */
    public WithdrawalResult rejectWithdrawal(PublicId withdrawalId, String reason, PublicId operatorId) {
        return unitOfWork.inTransaction(() -> rejectWithdrawalInTx(withdrawalId, reason, operatorId));
    }

    /**
     * 管理端提现队列（V77）：本校全部用户的 WITHDRAWAL 单，租户收窄后整表翻页。
     * 读取不判角色——角色闸在 Web 边界（moneyOperator），本方法只负责"只看到本校"。
     */
    public CursorPage<SettlementRecord> withdrawalQueueInTenant(long tenantId, String cursor, int pageSize,
                                                                java.util.Set<SettlementRecord.State> states) {
        return settlements.findWithdrawalsByTenant(tenantId, cursor, pageSize, states);
    }

    /**
     * 管理端裁决前的事实读取：必须是 WITHDRAWAL 单且属于本校，否则与不存在同答 404
     * （不向邻校管理员泄漏他校提现单的存在性）。
     */
    public SettlementRecord requireWithdrawalInTenant(long tenantId, PublicId withdrawalId) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        if (record.tenantId() != tenantId) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("提现单不存在: " + withdrawalId);
        }
        return record;
    }

    private WithdrawalResult rejectWithdrawalInTx(PublicId withdrawalId, String reason, PublicId operatorId) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        // 与 settlePendingOnly 统一锁序：先结算行、后账本账户。旧顺序（先冻结/解冻账本再改结算行）
        // 与"放款"（先结算行后账本）构成 AB-BA：两管理员同时点放款/驳回即可能死锁。
        record = settlements.findByBusinessEventForUpdate(record.businessEventId()).orElse(record);
        // 状态前置断言（D-B15-003）：只在 PENDING 上驳回。落解冻分录之前就拦下越态请求，
        // 而不是先动账、再让聚合在 save 时拒绝——事务回滚能兜住资金，但那时报出的
        // LEDGER_INSUFFICIENT_BALANCE 会把人工排查引向余额而非状态机。
        if (record.state() != SettlementRecord.State.PENDING) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("提现 " + withdrawalId + " 状态 " + record.state()
                    + " 不可驳回（只有 PENDING 可以驳回）");
        }
        Instant now = time.now();
        LedgerAccount wallet = requireWalletAccount(record.tenantId(), record.payerAccountId(), record.amount());
        ledger.post(record.businessEventId() + ":unfreeze", record.tenantId(),
                unfreezeLegs(wallet, record.amount(), withdrawalId), operatorId);
        SettlementRecord failed = settlements.save(record.failed(reason, now), record.expectedVersion());
        audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_REJECTED", withdrawalId, "FAILED",
                reason == null ? "风控/渠道拒绝" : reason, failed.traceId());
        return new WithdrawalResult(withdrawalId, wallet.accountId(), record.amount(), failed.state(), false);
    }

    public WalletAccount requireWallet(PublicId accountId) {
        return wallets.require(accountId);
    }

    /**
     * 对外读取钱包读模型（按账户）：跨租户与不存在同答 404。
     *
     * <p>{@link #requireWallet} 保留给内部编排（提现/冻结流程已在命令里带租户），公开面一律走本方法，
     * 免得 REST 层自己去比 {@code tenantId()}——那正是审计里"控制器手搓租户判断"的成因。
     */
    public WalletAccount walletInTenant(long tenantId, PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        WalletAccount wallet = wallets.require(accountId);
        if (wallet.tenantId() != tenantId) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("钱包不存在: " + accountId);
        }
        return wallet;
    }

    /**
     * {@code GET /wallet}：当前租户内、当前用户自己的钱包余额快照。
     *
     * <p>归属由"租户 + ownerId"两个条件同时决定，客户端无从指定别人的账户。
     * 钱包读模型在首笔资金事实投影时才建档，因此"从未发生过资金动作"的账户会 404——
     * 读用例不建档也不记账（建档是 {@code openWalletAccount} 的写职责）。
     */
    public WalletAccount walletOf(long tenantId, PublicId ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        return wallets.findByOwner(tenantId, ownerId).orElseThrow(
                () -> ErrorCode.RESOURCE_NOT_FOUND.of("租户 " + tenantId + " 用户 " + ownerId + " 尚无钱包读模型"));
    }

    /**
     * {@code GET /withdrawals/{id}}：租户内的提现单。
     *
     * <p>除租户外还复核 {@code kind}：拿放款单号来查提现同样返回 404，避免"提现单"变成一个
     * 可以按任意结算记录遍历的入口。
     */
    public SettlementRecord findWithdrawalForTenant(long tenantId, PublicId withdrawalId) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        if (record.tenantId() != tenantId || record.kind() != SettlementCommand.SettlementKind.WITHDRAWAL) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("提现单不存在: " + withdrawalId);
        }
        return record;
    }

    /** 用户可见的提现详情必须同时属于本租户及本人的钱包账户。 */
    public SettlementRecord findWithdrawalForOwner(long tenantId, PublicId ownerId, PublicId withdrawalId) {
        Objects.requireNonNull(ownerId, "ownerId");
        SettlementRecord record = findWithdrawalForTenant(tenantId, withdrawalId);
        PublicId accountId = findWalletAccount(tenantId, ownerId).map(LedgerAccount::accountId).orElse(null);
        if (!record.payerAccountId().equals(accountId)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("提现单不存在: " + withdrawalId);
        }
        return record;
    }

    /**
     * {@code GET /withdrawals}：我的提现单（游标翻页）。
     *
     * <p>提现记录的付款方就是申请人在本租户的钱包账户，因此先把"用户"收敛成"本租户的钱包账户"，
     * 再按账户查——用户身份不出现在 settlement 行上，这一跳必须发生在用例内而不是控制器里。
     * 尚未开户的用户没有提现可查，直接得到空页。
     */
    public CursorPage<SettlementRecord> listWithdrawals(long tenantId, PublicId ownerId, String cursor,
                                                        int pageSize) {
        return listWithdrawals(tenantId, ownerId, cursor, pageSize, Set.of());
    }

    public CursorPage<SettlementRecord> listWithdrawals(long tenantId, PublicId ownerId, String cursor,
                                                        int pageSize, Set<SettlementRecord.State> states) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(states, "states");
        int size = MoneyPage.requireSize(pageSize, "提现单");
        PublicId walletAccountId = findWalletAccount(tenantId, ownerId).map(LedgerAccount::accountId).orElse(null);
        if (walletAccountId == null) {
            return CursorPage.empty();
        }
        return settlements.findWithdrawalsByPayerAccount(tenantId, walletAccountId, cursor, size, states);
    }

    /**
     * 风控冻结账户：只改账户配置，不写分录也不改余额；被冻结后任何新记账都会被
     * {@code LEDGER_ACCOUNT_FROZEN} 拒绝（红冲除外）。
     */
    public LedgerAccount riskFreezeAccount(PublicId accountId, PublicId operatorId, String reason, String traceId) {
        return changeFrozenFlag(accountId, true, operatorId, reason, traceId);
    }

    public LedgerAccount riskUnfreezeAccount(PublicId accountId, PublicId operatorId, String reason, String traceId) {
        return changeFrozenFlag(accountId, false, operatorId, reason, traceId);
    }

    private LedgerAccount changeFrozenFlag(PublicId accountId, boolean frozen, PublicId operatorId, String reason,
                                           String traceId) {
        // 账户配置改写与审计同提交：风控冻结"生效但没留痕"在事后追责时与没做过无法区分。
        return unitOfWork.inTransaction(
                () -> changeFrozenFlagInTx(accountId, frozen, operatorId, reason, traceId));
    }

    private LedgerAccount changeFrozenFlagInTx(PublicId accountId, boolean frozen, PublicId operatorId,
                                               String reason, String traceId) {
        LedgerAccount account = ledger.account(accountId);
        LedgerAccount updated = ledger.updateAccountConfig(account.withFrozen(frozen, account.version()),
                account.version());
        audit(RESOURCE_WALLET, account.tenantId(), frozen ? "ACCOUNT_RISK_FROZEN" : "ACCOUNT_RISK_UNFROZEN",
                accountId, "OK", "operator=" + operatorId + " reason=" + reason, traceId);
        return updated;
    }

    /**
     * {@code GET /wallet/ledger}：我的钱包流水（不可变追加事实，只读不记账）。
     *
     * <p>三处收敛，缺一处都会变成越权读别人账本：
     * <ol>
     *   <li>账户由"租户 + ownerId"解析，客户端不传 accountId；</li>
     *   <li>{@code slot} 显式给出（对外流水通常只要 {@link LedgerBalanceSlot#AVAILABLE}）；</li>
     *   <li>{@code sourceTypes} 空集合 = 不过滤，非空 = 只取这些来源；契约的
     *       {@code LedgerCategory} 与这里的映射由交付层负责，映射不出来的类别（TIP/SCORE_REDEEM/
     *       AI_USAGE/AI_REFUND/ADJUSTMENT 在分录上统统落成 SETTLEMENT 或 REVERSAL）必须拒绝而不是
     *       退化成"不过滤"，否则用户换个类别就能看到全量流水。</li>
     * </ol>
     */
    public CursorPage<LedgerEntry> statementOf(long tenantId, PublicId ownerId, LedgerBalanceSlot slot,
                                               Set<LedgerSourceType> sourceTypes, String cursor, int pageSize) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(slot, "slot");
        int size = MoneyPage.requireSize(pageSize, "流水");
        PublicId walletAccountId = findWalletAccount(tenantId, ownerId).map(LedgerAccount::accountId).orElse(null);
        if (walletAccountId == null) {
            return CursorPage.empty();
        }
        return ledgerStore.findEntriesByAccount(walletAccountId, slot,
                sourceTypes == null ? Set.of() : Set.copyOf(sourceTypes), cursor, size);
    }

    /**
     * 管理端资金流水（契约 {@code adminListFundsLedger}）：按租户读全部分录——入款
     * （充值/支付 capture）、出款（提现出账/退款）、冻结解冻与结算各腿都在同一张
     * 追加式分录表里，方向与来源是分录落账时固化的事实。
     *
     * <p>租户谓词由交付层从管理员令牌解出后传入（仓储再钉一次）：校级管理员只见本校区，
     * 平台管理员切到哪个校区就看哪个校区的账。
     */
    public CursorPage<LedgerEntry> tenantLedgerOf(long tenantId, Set<LedgerSourceType> sourceTypes,
                                                  LedgerDirection direction, String cursor, int pageSize) {
        if (tenantId <= 0) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("资金流水查询必须限定租户");
        }
        int size = MoneyPage.requireSize(pageSize, "资金流水");
        return ledgerStore.findTenantEntries(tenantId,
                sourceTypes == null ? Set.of() : Set.copyOf(sourceTypes), direction, cursor, size);
    }

    private WalletActionResult slotTransfer(SlotCommand command, boolean freezing) {
        // 冻结/解冻 = 分录 + 审计 + 投影读，前两件必须同提交（第三件只读，落在边界内顺手拿一致快照）。
        return unitOfWork.inTransaction(() -> slotTransferInTx(command, freezing));
    }

    private WalletActionResult slotTransferInTx(SlotCommand command, boolean freezing) {
        LedgerAccount account = requireWalletAccount(command.tenantId(), command.accountId(), command.amount());
        List<LedgerLeg> legs = freezing ? freezeLegs(account, command.amount(), command.sourceId())
                : unfreezeLegs(account, command.amount(), command.sourceId());
        LedgerApplicationService.PostResult posted = ledger.post(command.businessEventId(), command.tenantId(), legs,
                command.operatorId());
        audit(RESOURCE_WALLET, command.tenantId(), freezing ? "WALLET_FROZEN" : "WALLET_UNFROZEN", account.accountId(),
                posted.replayed() ? "REPLAYED" : "OK", "amount=" + command.amount() + " reason=" + command.reason(),
                command.traceId());
        WalletAccount view = wallets.find(command.accountId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("钱包读模型不存在: " + command.accountId()));
        return new WalletActionResult(view.accountId(), view.available(), view.frozen(), command.businessEventId(),
                posted.replayed());
    }

    private List<LedgerLeg> freezeLegs(LedgerAccount account, Money amount, PublicId sourceId) {
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(account.accountId(), account.nature().decreasesOn(), LedgerBalanceSlot.AVAILABLE,
                amount, LedgerSourceType.FREEZE, sourceId, null));
        legs.add(new LedgerLeg(account.accountId(), account.nature().increasesOn(), LedgerBalanceSlot.FROZEN,
                amount, LedgerSourceType.FREEZE, sourceId, null));
        return legs;
    }

    private List<LedgerLeg> unfreezeLegs(LedgerAccount account, Money amount, PublicId sourceId) {
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(account.accountId(), account.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE,
                amount, LedgerSourceType.UNFREEZE, sourceId, null));
        legs.add(new LedgerLeg(account.accountId(), account.nature().decreasesOn(), LedgerBalanceSlot.FROZEN,
                amount, LedgerSourceType.UNFREEZE, sourceId, null));
        return legs;
    }

    private LedgerAccount requireWalletAccount(long tenantId, PublicId accountId, Money amount) {
        LedgerAccount account = ledger.account(accountId);
        account.requireTenant(tenantId);
        account.requireCurrency(amount.currency());
        return account;
    }

    private void requireWithdrawal(SettlementRecord record) {
        if (record.kind() != SettlementCommand.SettlementKind.WITHDRAWAL) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("结算 " + record.settlementId() + " 不是提现记录");
        }
    }

    private SettlementCommand withdrawalCommand(long tenantId, PublicId withdrawalId, PublicId walletAccountId,
                                                Money amount, Instant now, String traceId) {
        return new SettlementCommand("withdrawal:" + withdrawalId + ":payout",
                SettlementCommand.SettlementKind.WITHDRAWAL, withdrawalId, "withdrawal", tenantId, walletAccountId,
                null, amount, now, traceId);
    }

    /** 从已登记的结算记录还原出款命令，避免调用方各拼一份幂等键。 */
    private SettlementCommand payoutCommand(SettlementRecord record) {
        return new SettlementCommand(record.businessEventId(), record.kind(), record.orderId(), record.aggregateType(),
                record.tenantId(), record.payerAccountId(), record.payeeAccountId(), record.amount(),
                record.requestedAt(), record.traceId());
    }

    private void audit(String resourceType, long tenantId, String action, PublicId resourceId, String outcome,
                       String detail, String traceId) {
        audit.record(AuditTrailPort.AuditFact.system(ids.next(), tenantId, action, resourceType, resourceId, outcome,
                detail, traceId, time.now()));
    }

    public Optional<LedgerAccount> findWalletAccount(long tenantId, PublicId ownerId) {
        return ledger.findAccountOfOwner(tenantId, LedgerAccountType.USER_WALLET, ownerId);
    }

    /** 支付/下单路径必须带币种：同一用户可并存多币种钱包，裸 owner 查询会取到错误币种。 */
    public Optional<LedgerAccount> findWalletAccount(long tenantId, PublicId ownerId, String currency) {
        return ledger.findAccountOfOwner(tenantId, LedgerAccountType.USER_WALLET, ownerId, currency);
    }

    public LedgerAccount openWalletAccount(long tenantId, PublicId ownerId, String currency) {
        Optional<LedgerAccount> existing = findWalletAccount(tenantId, ownerId, currency);
        if (existing.isPresent()) {
            return existing.get();
        }
        return ledgerStore.openAccount(
                LedgerAccount.open(ids.next(), tenantId, LedgerAccountType.USER_WALLET, ownerId, currency));
    }
}
