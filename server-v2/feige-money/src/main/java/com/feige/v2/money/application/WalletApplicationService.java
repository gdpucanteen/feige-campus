package com.feige.v2.money.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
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
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.port.PayoutGateway;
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
    /** 出款受理后排对账任务（LED-02）：与其它端口同源注入，不设退化空实现。 */
    private final DurableJobPort reconcileJobs;
    /** 出款受理后无法自动收敛的差异只能进补偿工单（P0-04），同样不设退化实现。 */
    private final CompensationCaseRepository compensationCases;

    /**
     * 提现总开关（forum_setting money.withdrawalEnabled，fail-closed）：缺省=允许（既有单测行为不变）。
     * false 时 requestWithdrawal 在冻结分录/登记结算单/幂等占有之前拒绝——不冻结资金、不改账。
     */
    private java.util.function.BooleanSupplier withdrawalEnabled = () -> true;

    /**
     * 出款受理后的对账超时窗（forum_setting money.payoutReconcileTimeoutMinutes）：渠道异步受理
     * （ACCEPTED_ASYNC）到"判定渠道终态不再会来"的等待分钟数。缺省 120；每次排期/裁决时热读，
     * 管理端改设置即对之后的所有受理生效。
     */
    private static final int DEFAULT_PAYOUT_RECONCILE_TIMEOUT_MINUTES = 120;

    private java.util.function.IntSupplier payoutReconcileTimeoutMinutes =
            () -> DEFAULT_PAYOUT_RECONCILE_TIMEOUT_MINUTES;

    /**
     * 单笔提现最低金额（forum_setting money.withdrawalMinAmountMinor，单位分，0=不限制）：
     * 缺省 0=不限制（既有单测行为不变）；生产装配热读 forum_setting（默认 100=¥1，与小程序/契约口径一致）。
     * 低于门槛时 requestWithdrawal 在冻结分录/登记结算单/幂等占有之前如实拒绝——不冻结资金、不改账。
     */
    private java.util.function.IntSupplier withdrawalMinAmountMinor = () -> 0;

    /** 提现总开关注入（2026-10-28 backlog）：热读 forum_setting。 */
    /**
     * 售后冻结合计（V173）：按 (租户, 钱包账户) 返回"看得见、提不走"的金额。
     * 缺省 null = 不冻结，行为与旧版完全一致；由二手交易的组合器注入。
     */
    private volatile BiFunction<Long, PublicId, Money> payoutHolds;
    /** 售后欠款查询（V177）：可提现 = 可用 − 售后冻结 − 欠款。 */
    private volatile BiFunction<Long, PublicId, Money> sellerDebts;

    /** 注入售后冻结查询；传 null 等于关闭（用于没有二手交易的部署或测试）。 */
    /**
     * 售后冻结合计（只读展示用）：与提现闸门同一个 lambda，不另起一份口径。
     * 未接线（部署里没有二手交易）时恒为零。
     */
    public Money afterSaleHold(long tenantId, PublicId walletAccountId) {
        return payoutHolds == null ? Money.ZERO_CNY : payoutHolds.apply(tenantId, walletAccountId);
    }

    public void setPayoutHolds(BiFunction<Long, PublicId, Money> payoutHolds) {
        this.payoutHolds = payoutHolds;
    }

    /**
     * 卖家售后欠款查询（V177）：(tenantId, walletAccountId) → 未清偿欠款合计。
     *
     * <p>传 null 等于没有欠款（没有二手交易的部署或测试）。这笔钱不是冻结、也不是平台收入——
     * 是"卖家的货款已经放给他、而买家的仲裁退款还没付出去"，所以先从可提额里扣掉，
     * 等他别的订单进账、退款重投成交后自动消失。
     */
    public void setSellerDebts(BiFunction<Long, PublicId, Money> sellerDebts) {
        this.sellerDebts = sellerDebts;
    }

    private Money sellerDebtOf(long tenantId, PublicId walletAccountId) {
        if (sellerDebts == null) {
            return Money.ZERO_CNY;
        }
        Money owed = sellerDebts.apply(tenantId, walletAccountId);
        if (owed.isNegative()) {
            throw ErrorCode.INTERNAL_ERROR.of("售后欠款额异常为负：" + owed);
        }
        return owed;
    }

    /** 提现被拒时把"为什么不是全额"说清楚：冻结是暂时扣着，欠款是要还给人家的。 */
    private static String describeLocks(Money held, Money owed) {
        StringBuilder text = new StringBuilder();
        if (!held.isZero()) {
            text.append(held).append(" 为二手订单售后冻结，订单结案/冻结期满后自动解冻");
        }
        if (!owed.isZero()) {
            if (text.length() > 0) {
                text.append("；");
            }
            text.append(owed).append(" 为二手售后欠款（买家退款尚未付清），补齐后自动解除");
        }
        return text.toString();
    }

    public void setWithdrawalEnabled(java.util.function.BooleanSupplier withdrawalEnabled) {
        this.withdrawalEnabled = Objects.requireNonNull(withdrawalEnabled, "withdrawalEnabled");
    }

    /** 单笔提现最低金额注入（2026-11-08 backlog）：热读 forum_setting，缺省 0=不限制。 */
    public void setWithdrawalMinAmountMinor(java.util.function.IntSupplier withdrawalMinAmountMinor) {
        this.withdrawalMinAmountMinor = Objects.requireNonNull(withdrawalMinAmountMinor, "withdrawalMinAmountMinor");
    }

    /**
     * 出款对账超时窗注入（LED-02）：热读 forum_setting（值域 5~10080 由 ForumSettingRegistry 校验）。
     */
    public void setPayoutReconcileTimeoutMinutes(java.util.function.IntSupplier timeoutMinutes) {
        this.payoutReconcileTimeoutMinutes = Objects.requireNonNull(timeoutMinutes, "timeoutMinutes");
    }

    public WalletApplicationService(LedgerApplicationService ledger, LedgerRepository ledgerStore,
                                    WalletRepository wallets, SettlementRepository settlements,
                                    SettlementApplicationService settleUseCase, IdempotentCommandRepository idempotency,
                                    DomainEventPublisher events, AuditTrailPort audit, UnitOfWork unitOfWork,
                                    TimeProvider time, MoneyIdGenerator ids, DurableJobPort reconcileJobs,
                                    CompensationCaseRepository compensationCases) {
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
        // 出款受理后的终态对账依赖持久化任务（LED-02）：没有任务出口的装配等于"受理后无人收敛"，
        // 与缺渠道凭据同级的装配错误，构造期即拒绝。
        this.reconcileJobs = Objects.requireNonNull(reconcileJobs, "reconcileJobs");
        // 受理后无法自动收敛的差异必须有补偿工单兜底（P0-04）：人工核实入口不能是"没有出口"。
        this.compensationCases = Objects.requireNonNull(compensationCases, "compensationCases");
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
        // money.withdrawalMinAmountMinor：单笔提现最低金额（分），0=不限制。校验位于一切资金动作之前，
        // 低于门槛如实拒绝——不冻结资金、不产生账变/结算单。重放语义与总开关一致：门槛调高后历史小额单的重放同样被拒。
        int minMinor = withdrawalMinAmountMinor.getAsInt();
        if (minMinor > 0 && amount.minor() < minMinor) {
            throw ErrorCode.VALIDATION_FAILED.of("单笔提现金额不得低于最低门槛（" + minMinor + " 分）");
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
        // 售后冻结（V173）："可提现"不是账面可用，还要扣掉仍在售后窗口里的货款。
        // 这笔钱在卖家页面上看得见，但确认收货后要等冻结期满（或仲裁结案）才能提。
        Money held = payoutHolds == null ? Money.ZERO_CNY : payoutHolds.apply(tenantId, walletAccountId);
        if (held.isNegative()) {
            throw ErrorCode.INTERNAL_ERROR.of("售后冻结额异常为负：" + held);
        }
        // 售后欠款（V177）：货款已放给他、买家的仲裁退款却还没付出去（他提走钱了）。
        // 这笔债先从可提额里扣掉——不扣的话，"提现跑路"就永远是逃债的最优解。
        Money owed = sellerDebtOf(tenantId, walletAccountId);
        Money locked = held.add(owed);
        Money withdrawable = locked.isZero() ? view.available()
                : view.available().isLessThan(locked) ? Money.ZERO_CNY
                : view.available().subtract(locked);
        if (withdrawable.isLessThan(amount)) {
            throw ErrorCode.WITHDRAW_INSUFFICIENT_BALANCE.of(held.isZero() && owed.isZero()
                    ? "钱包 " + walletAccountId + " 可提现余额 " + view.available() + " 不足 " + amount
                    : "钱包 " + walletAccountId + " 可提现余额 " + withdrawable + " 不足 " + amount + "（其中 "
                            + describeLocks(held, owed) + "）");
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
     * 放款重载（P0-04）：渠道未接通 = 人工打款台账口径；渠道接通时先请求真实出款，
     * <b>受理事实（PAYOUT_ACCEPTED + 渠道单号 + 受理时刻）先落库</b>，再决定是否同步落账。
     *
     * <p>三条硬口径：
     * <ul>
     *   <li>受理后（PAYOUT_ACCEPTED/STUCK）不得再次外呼、不得驳回、不得自动解冻；重复点击只补排对账任务。</li>
     *   <li>同步成功但账本失败：渠道可能已打款，冻结保持并开 SETTLEMENT_STUCK 补偿工单，绝不自动解冻。</li>
     *   <li>只有渠道/人工确认失败（{@link #confirmPayoutFailed}）才解冻；确认成功走
     *       {@link #confirmPayoutSucceeded} 落 SETTLED。</li>
     * </ul>
     */
    public WithdrawalResult completeWithdrawal(PublicId withdrawalId, PublicId operatorId,
                                               String payeeIdentifier) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        if (record.state() == SettlementRecord.State.PAYOUT_ACCEPTED
                || record.state() == SettlementRecord.State.STUCK) {
            // 渠道侧已有商户单号：重试只补排对账任务，不第二次外呼、不改状态。
            schedulePayoutReconcile(record);
            return new WithdrawalResult(record.settlementId(), record.payerAccountId(), record.amount(),
                    record.state(), true);
        }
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
            PayoutGateway.PayoutAck ack = settleUseCase.requestRealPayout(record, payeeIdentifier);
            record = recordChannelAcceptance(record, ack);
            if (ack.status() == PayoutGateway.Status.ACCEPTED_ASYNC) {
                // 受理≠到账：状态停在 PAYOUT_ACCEPTED、冻结不动，排对账任务等渠道终态。
                schedulePayoutReconcile(record);
                return new WithdrawalResult(record.settlementId(), record.payerAccountId(), record.amount(),
                        record.state(), false);
            }
        }
        SettlementCommand payout = payoutCommand(record);
        SettlementApplicationService.SettlementResult settled;
        try {
            settled = settleUseCase.settlePendingOnly(payout, operatorId, LedgerBalanceSlot.FROZEN);
        } catch (V2Exception ex) {
            // 账本失败事实已由 SettlementApplicationService 在回滚后落库（FAILED）。
            // 渠道已受理时这笔钱可能已经出去了：不解冻，转 STUCK + 补偿工单。
            settleLedgerFailure(withdrawalId, operatorId);
            throw ex;
        }
        return new WithdrawalResult(record.settlementId(), record.payerAccountId(), record.amount(),
                settled.state(), settled.ledgerReplayed());
    }

    /**
     * 渠道受理事实必须先于任何账本动作落库（P0-04）：这是"钱可能已经出去"的唯一本地证据。
     * 缺渠道单号的回执按能力错误拒绝——没有单号既无法对账也无法追款。
     */
    private SettlementRecord recordChannelAcceptance(SettlementRecord record, PayoutGateway.PayoutAck ack) {
        if (ack == null || ack.channelRef() == null || ack.channelRef().isBlank()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "出款渠道受理回执缺少渠道单号，拒绝把提现推进到已受理（无单号无法对账/追款）");
        }
        SettlementRecord accepted = record.acceptedByChannel(ack.channelRef(), time.now());
        SettlementRecord saved = settlements.save(accepted, record.expectedVersion());
        audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_PAYOUT_ACCEPTED", record.settlementId(), "ACCEPTED",
                "channelRef=" + ack.channelRef() + " status=" + ack.status(), record.traceId());
        return saved;
    }

    /** 出款受理成功点投递对账任务（LED-02）：去重键 {@code RECONCILE_PAYOUT:<withdrawalId>} 保证
     * 同一提现单只排一张——重复放款重试、worker 与人工并发都只形成一条收敛入口。
     * 排期失败按装配错误如实抛出：受理已发生而任务没排上等于"渠道可能已打款但本地永不收敛"。
     */
    private void schedulePayoutReconcile(SettlementRecord record) {
        Instant runAfter = time.now().plus(Duration.ofMinutes(payoutReconcileTimeoutMinutes.getAsInt()));
        reconcileJobs.schedule(new DurableJobPort.DurableJob(
                ids.next(), DurableJobPort.Kind.RECONCILE_PAYOUT,
                DurableJobPort.Kind.RECONCILE_PAYOUT + ":" + record.settlementId(),
                record.tenantId(), record.settlementId(), runAfter, 0, record.traceId()));
    }

    /** 出款对账裁决（worker 只看它决定结单/重投，不判业务）。 */
    public enum PayoutReconcileStatus {
        /** 超时窗已过且渠道未受理（历史/人工口径）：已置 FAILED 并解冻。 */
        RELEASED_ON_TIMEOUT,
        /** 超时窗已过且渠道已受理：已置 STUCK 并开补偿工单，冻结不动（P0-04）。 */
        MARKED_STUCK,
        /** 已是终态（SETTLED/FAILED/REVERSED/STUCK）：无需收敛。 */
        ALREADY_TERMINAL,
        /** 仍在超时窗内：不动，{@code recheckAfter} 后再看。 */
        NOT_DUE_YET
    }

    public record PayoutReconcileDecision(PayoutReconcileStatus status, Duration recheckAfter) {

        public static PayoutReconcileDecision done(PayoutReconcileStatus status) {
            return new PayoutReconcileDecision(status, Duration.ZERO);
        }
    }

    /**
     * 出款终态对账（LED-02 + P0-04）："渠道异步受理了这笔提现"之后的唯一收敛入口。
     *
     * <p>三条出口（与 durable job worker 的裁决一一对应）：
     * <ol>
     *   <li>已是终态/已转 STUCK → 跳过；</li>
     *   <li>仍在超时窗内 → 不动，报告还剩多久（超时窗热读：排期之后管理员调大窗口，任务早到也不误判）；</li>
     *   <li>超时：<b>渠道已受理</b>（channel_accepted_at 非空）→ 置 STUCK + 开 SETTLEMENT_STUCK
     *       补偿工单，冻结保持，绝不自动解冻；仅"无渠道受理事实"的历史/人工口径才保持
     *       旧的安全解冻路径（那时不存在渠道已打款的可能）。</li>
     * </ol>
     *
     * @param operatorId 人工触发对账时的操作者；worker 触发传 {@code null}（与账本 post 的
     *                   "渠道回调/worker 触发传 null"口径一致），审计 detail 里注明来源
     */
    public PayoutReconcileDecision reconcileAcceptedPayout(PublicId withdrawalId, PublicId operatorId) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        if (record.state() != SettlementRecord.State.PENDING
                && record.state() != SettlementRecord.State.PAYOUT_ACCEPTED) {
            return PayoutReconcileDecision.done(PayoutReconcileStatus.ALREADY_TERMINAL);
        }
        Duration timeout = Duration.ofMinutes(payoutReconcileTimeoutMinutes.getAsInt());
        Instant deadline = record.requestedAt().plus(timeout);
        Instant now = time.now();
        if (now.isBefore(deadline)) {
            // 未超时不动：哪怕任务被提前领取（超时窗被调大/手工触发），也不得赶在渠道终态之前判死。
            return new PayoutReconcileDecision(PayoutReconcileStatus.NOT_DUE_YET,
                    Duration.between(now, deadline));
        }
        return unitOfWork.inTransaction(() -> reconcileTimeoutInTx(withdrawalId, operatorId));
    }

    /** 锁内重验后的超时裁决：与驳回同锁序（先结算行后账本），并发方赢则以终态为准。 */
    private PayoutReconcileDecision reconcileTimeoutInTx(PublicId withdrawalId, PublicId operatorId) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        record = settlements.findByBusinessEventForUpdate(record.businessEventId()).orElse(record);
        if (record.state() != SettlementRecord.State.PENDING
                && record.state() != SettlementRecord.State.PAYOUT_ACCEPTED) {
            return PayoutReconcileDecision.done(PayoutReconcileStatus.ALREADY_TERMINAL);
        }
        Instant now = time.now();
        if (now.isBefore(record.requestedAt().plus(Duration.ofMinutes(payoutReconcileTimeoutMinutes.getAsInt())))) {
            return new PayoutReconcileDecision(PayoutReconcileStatus.NOT_DUE_YET,
                    Duration.between(now, record.requestedAt()
                            .plus(Duration.ofMinutes(payoutReconcileTimeoutMinutes.getAsInt()))));
        }
        String reason = "出款渠道受理后超过 " + payoutReconcileTimeoutMinutes.getAsInt()
                + " 分钟未收到到账终态，对账超时转人工核实（商户单号 " + record.businessEventId() + "）";
        if (record.channelAccepted()) {
            // P0-04：渠道已接单，钱可能已经出去——禁止解冻，转人工核实并把冻结留在原处。
            SettlementRecord stuck = settlements.save(record.stuck(reason, now), record.expectedVersion());
            openStuckCase(stuck, operatorId, reason);
            audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_RECONCILE_TIMEOUT", withdrawalId, "STUCK",
                    reason + " channelRef=" + record.channelRef() + " operator="
                            + (operatorId == null ? "worker:RECONCILE_PAYOUT" : operatorId),
                    stuck.traceId());
            return PayoutReconcileDecision.done(PayoutReconcileStatus.MARKED_STUCK);
        }
        LedgerAccount wallet = requireWalletAccount(record.tenantId(), record.payerAccountId(), record.amount());
        // 解冻幂等键与驳回/放款失败收口同源：三方并发只有一方能落这笔反向分录。
        ledger.post(record.businessEventId() + ":unfreeze", record.tenantId(),
                unfreezeLegs(wallet, record.amount(), withdrawalId), operatorId);
        SettlementRecord failed = settlements.save(record.failed(reason, now), record.expectedVersion());
        audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_RECONCILE_TIMEOUT", withdrawalId, "FAILED",
                reason + " operator=" + (operatorId == null ? "worker:RECONCILE_PAYOUT" : operatorId),
                failed.traceId());
        return PayoutReconcileDecision.done(PayoutReconcileStatus.RELEASED_ON_TIMEOUT);
    }

    /**
     * 账本落账失败后的资金收口（P0-04）：仅当结算单确实停在 FAILED 才处理。
     * <ul>
     *   <li>渠道已受理：钱可能已出 → 转 STUCK + 补偿工单，冻结保持，绝不解冻；</li>
     *   <li>渠道未受理（人工口径）：不存在渠道打款事实，解冻回可用（旧行为）。</li>
     * </ul>
     */
    private void settleLedgerFailure(PublicId withdrawalId, PublicId operatorId) {
        unitOfWork.inTransaction(() -> {
            SettlementRecord record = settlements.requireById(withdrawalId);
            requireWithdrawal(record);
            if (record.state() != SettlementRecord.State.FAILED) {
                return null;
            }
            if (record.channelAccepted()) {
                String reason = "渠道已受理但本地账本落账失败，冻结保持，待人工凭渠道单号核实（"
                        + record.failureReason() + "）";
                SettlementRecord stuck = settlements.save(record.stuck(reason, time.now()), record.expectedVersion());
                openStuckCase(stuck, operatorId, reason);
                audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_PAYOUT_FAILED_FROZEN", withdrawalId, "STUCK",
                        reason + " channelRef=" + record.channelRef(), stuck.traceId());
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

    /** 受理后无法自动收敛的差异统一进补偿工单（同单去重）。 */
    private void openStuckCase(SettlementRecord record, PublicId operatorId, String detail) {
        CompensationCase opening = CompensationCase.open(ids.next(), record.tenantId(),
                CompensationKind.SETTLEMENT_STUCK, "settlement_record", record.settlementId(), record.amount(),
                detail + " businessEvent=" + record.businessEventId()
                        + (record.channelRef() == null ? "" : " channelRef=" + record.channelRef()),
                operatorId, record.traceId(), time.now());
        CompensationCaseRepository.OpenResult opened = compensationCases.openIfAbsent(opening);
        audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_PAYOUT_STUCK", record.settlementId(), "STUCK",
                "caseId=" + opened.caseId() + " created=" + opened.createdThisCall() + " " + detail,
                record.traceId());
    }

    /**
     * 渠道/人工确认到账（P0-04 收敛出口）：消费已冻结槽位落账，状态 SETTLED。
     * 只允许已受理的单（PAYOUT_ACCEPTED/STUCK）；PENDING 未受理请走 completeWithdrawal。
     */
    public WithdrawalResult confirmPayoutSucceeded(PublicId withdrawalId, PublicId operatorId) {
        SettlementRecord record = settlements.requireById(withdrawalId);
        requireWithdrawal(record);
        if (record.state() != SettlementRecord.State.PAYOUT_ACCEPTED
                && record.state() != SettlementRecord.State.STUCK) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("提现 " + withdrawalId + " 状态 " + record.state()
                    + " 不是已受理待对账态，不能确认到账");
        }
        SettlementCommand payout = payoutCommand(record);
        SettlementApplicationService.SettlementResult settled;
        try {
            settled = settleUseCase.settlePendingOnly(payout, operatorId, LedgerBalanceSlot.FROZEN);
        } catch (V2Exception ex) {
            // 渠道已确认到账而本地账本失败：钱确定出去了，冻结绝不能因此释放（P0-04）。
            settleLedgerFailure(withdrawalId, operatorId);
            throw ex;
        }
        audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_PAYOUT_CONFIRMED_SUCCEEDED", withdrawalId,
                settled.state().name(), "channelRef=" + record.channelRef(), record.traceId());
        return new WithdrawalResult(record.settlementId(), record.payerAccountId(), record.amount(),
                settled.state(), settled.ledgerReplayed());
    }

    /**
     * 渠道/人工确认失败（P0-04 唯一解冻出口）：解冻回 AVAILABLE 并置 FAILED。
     * 只允许已受理的单；未受理的 PENDING 走 {@link #rejectWithdrawal}。
     */
    public WithdrawalResult confirmPayoutFailed(PublicId withdrawalId, String reason, PublicId operatorId) {
        return unitOfWork.inTransaction(() -> {
            SettlementRecord record = settlements.requireById(withdrawalId);
            requireWithdrawal(record);
            record = settlements.findByBusinessEventForUpdate(record.businessEventId()).orElse(record);
            if (record.state() != SettlementRecord.State.PAYOUT_ACCEPTED
                    && record.state() != SettlementRecord.State.STUCK) {
                throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("提现 " + withdrawalId + " 状态 " + record.state()
                        + " 不是已受理待对账态，不能按渠道失败解冻");
            }
            if (reason == null || reason.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("渠道确认失败必须写明依据（渠道回执/查询结果）");
            }
            Instant now = time.now();
            LedgerAccount wallet = requireWalletAccount(record.tenantId(), record.payerAccountId(), record.amount());
            ledger.post(record.businessEventId() + ":unfreeze", record.tenantId(),
                    unfreezeLegs(wallet, record.amount(), withdrawalId), operatorId);
            SettlementRecord failed = settlements.save(record.failed(reason, now), record.expectedVersion());
            audit(RESOURCE_WALLET, record.tenantId(), "WITHDRAWAL_PAYOUT_CONFIRMED_FAILED", withdrawalId, "FAILED",
                    reason + " channelRef=" + record.channelRef(), failed.traceId());
            return new WithdrawalResult(withdrawalId, wallet.accountId(), record.amount(), failed.state(), false);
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
        // 状态前置断言（D-B15-003 + P0-04）：只有"未受理的 PENDING"可驳回。渠道受理后
        // channel_accepted_at 非空，钱可能已经出去，解冻＝双出；解的出口只剩渠道确认失败。
        if (record.state() != SettlementRecord.State.PENDING || record.channelAccepted()) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("提现 " + withdrawalId + " 状态 " + record.state()
                    + (record.channelAccepted() ? "（渠道已受理 " + record.channelRef() + "）" : "")
                    + " 不可驳回（只有未受理的 PENDING 可以驳回）");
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

    // （QA-01，2026-11-02）riskUnfreezeAccount 已删除：零调用点、零测试引用的公开资金写方法
    // 等于"能改余额但没人测过"。解冻走风控人工流程接线时再回来，届时必须带审批与并发用例。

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

    /**
     * 提现结算命令：businessEventId（= 渠道商户单号幂等键）的<b>唯一生成点</b>。
     *
     * <p>键的派生源与不变量（V-05 取证结论，2026-11-02）：键 = {@code "withdrawal:" + withdrawalId
     * + ":payout"}，从提现单号确定性派生；{@code withdrawalId} 同时是结算单 {@code settlementId}
     * （见 {@link #requestWithdrawalInTx}：同一 id 用于登记结算单），而结算单一旦落库
     * {@code businessEventId} 就是持久字段。因此<b>任何重试路径都不得重新生成键</b>——放款重试
     * （{@link #completeWithdrawal}）、对账补偿（{@link #reconcileAcceptedPayout}）、驳回/解冻
     * 一律从结算单持久字段 {@code record.businessEventId()} 读回同一字符串（{@link #payoutCommand}），
     * 保证同一提现单无论到达渠道几次，商户单号逐字相同，渠道侧幂等防重复打款才成立。
     */
    private SettlementCommand withdrawalCommand(long tenantId, PublicId withdrawalId, PublicId walletAccountId,
                                                Money amount, Instant now, String traceId) {
        return new SettlementCommand("withdrawal:" + withdrawalId + ":payout",
                SettlementCommand.SettlementKind.WITHDRAWAL, withdrawalId, "withdrawal", tenantId, walletAccountId,
                null, amount, now, traceId);
    }

    /**
     * 从已登记的结算记录还原出款命令：键只从持久字段读回，<b>绝不重拼</b>——这是"重试=同商户单号"
     * 不变量的执行点（V-05）。冻结/解冻分录键（{@code <event>:freeze} / {@code <event>:unfreeze}）
     * 同理都是该持久键的确定性派生。
     */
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
