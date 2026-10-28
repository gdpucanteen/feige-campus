package com.feige.v2.money.application;

import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.settlement.SettlementLegPlanner;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.PayoutGateway;
import com.feige.v2.money.port.SettlementRepository;

/**
 * 结算用例：把跨上下文的 {@link SettlementCommand} 落成"账本分录 + 业务结算状态 + 事件"。
 *
 * <p>放款、骑手收益、VIP、AI 额度、积分兑换、赞赏、提现全部走这一条路：业务域只发命令，不碰余额。
 * 三条幂等防线：
 * <ol>
 *   <li>账本以 {@code businessEventId} 唯一 —— 重复命令不会二次落账；</li>
 *   <li>结算记录以 {@code (tenantId, orderId, kind)} 唯一 —— 同一订单同一类型只成功一次；</li>
 *   <li>状态迁移用 version CAS —— 并发命令只有一个能进入 SETTLED。</li>
 * </ol>
 */
public class SettlementApplicationService {

    private static final String RESOURCE_SETTLEMENT = "settlement";

    private final SettlementRepository settlements;
    private final LedgerApplicationService ledger;
    private final DomainEventPublisher events;
    private final AuditTrailPort audit;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;

    public SettlementApplicationService(SettlementRepository settlements, LedgerApplicationService ledger,
                                        DomainEventPublisher events, AuditTrailPort audit, UnitOfWork unitOfWork,
                                        TimeProvider time, MoneyIdGenerator ids) {
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    /**
     * 真实出款渠道（F）：缺省是拒绝式实现（503）。装配处用 {@link #setPayoutGateway} 注入真实
     * 商户/银行适配器；未注入时调用 {@link #requestRealPayout} 一律 503，且在推进任何"已出款"
     * 终态之前拒绝——冻结资金保持冻结，不误记去向。
     */
    private PayoutGateway payoutGateway = new com.feige.v2.money.port.UnconfiguredPayoutGateway();

    public void setPayoutGateway(PayoutGateway gateway) {
        this.payoutGateway = gateway == null ? new com.feige.v2.money.port.UnconfiguredPayoutGateway() : gateway;
    }

    public PayoutGateway payoutGateway() {
        return payoutGateway;
    }

    /**
     * 提现真实出款接入点：把一笔 PENDING 结算事实交给出款渠道打款。
     *
     * <p>fail-closed：未接渠道时此处抛 {@code CAPABILITY_NOT_CONFIGURED}(503)，且<b>不</b>改动账本或
     * 结算状态——调用方应保持结算单 PENDING，配置补齐后以同一 businessEventId（商户单号幂等键）重试。
     * 渠道异步受理后，最终到账以 transfer 回调为准（接入侧补回调验签路由）。
     */
    public PayoutGateway.PayoutAck requestRealPayout(SettlementRecord record) {
        return requestRealPayout(record, null);
    }

    /**
     * 带收款人渠道标识的重载：微信商家转账要求收款人 openid（转账 appId 下的），
     * 由调用方（提现放款链路）从微信绑定解析后传入；null 交给适配器按无标识拒绝。
     */
    public PayoutGateway.PayoutAck requestRealPayout(SettlementRecord record, String payeeIdentifier) {
        Objects.requireNonNull(record, "record");
        return payoutGateway.payout(new PayoutGateway.PayoutRequest(
                record.tenantId(), record.settlementId(), record.payeeAccountId(), record.amount(),
                record.businessEventId(), payeeIdentifier));
    }

    /** 真实出款渠道是否已接通（false = 拒绝式实现，放款走人工打款+台账记录的既有口径）。 */
    public boolean payoutGatewayConfigured() {
        return payoutGateway.configured();
    }

    public record SettlementResult(PublicId settlementId, String businessEventId,
                                   SettlementCommand.SettlementKind kind, PublicId orderId, Money amount,
                                   SettlementRecord.State state, boolean ledgerReplayed, int entryCount) {

        public boolean fundsMovedNow() {
            return !ledgerReplayed && state == SettlementRecord.State.SETTLED;
        }
    }

    public SettlementResult settle(SettlementCommand command, PublicId operatorId) {
        return settle(command, operatorId, LedgerBalanceSlot.AVAILABLE);
    }

    /**
     * @param customerSlot 客户侧动用哪个槽位。提现在申请时已冻结资金，出款必须走
     *                     {@link LedgerBalanceSlot#FROZEN}，否则会二次扣减可用余额
     */
    public SettlementResult settle(SettlementCommand command, PublicId operatorId, LedgerBalanceSlot customerSlot) {
        Objects.requireNonNull(command, "command");
        // 结算 = 结算单 + 账本分录 + 事件 + 审计的多步写，任何一步单独落地都是一条资金差异。
        SettlementResult result;
        try {
            result = unitOfWork.inTransaction(() -> settleInTx(command, operatorId, customerSlot, true));
        } catch (PostingFailed failure) {
            persistPostingFailure(failure);
            throw failure.cause();
        }
        return result;
    }

    /**
     * 提现放款专用入口：只允许既有 PENDING 结算出款。
     *
     * <p>为什么单独开一条：管理端"放款"与"驳回"是两个事务，旧实现先读状态再调用 {@link #settle}，
     * 两个事务交错时驳回已提交、放款仍按内存里的 PENDING 继续——被驳回的提现被放款，并可能
     * 吃掉同钱包其它冻结余额。这里用行锁 + 事务内终态断言把判断和出款绑在一起：
     * 驳回方先提交则放款读到 FAILED 直接拒绝；放款方先拿到行锁则驳回方等待，最终由版本 CAS 裁决。
     */
    public SettlementResult settlePendingOnly(SettlementCommand command, PublicId operatorId,
                                              LedgerBalanceSlot customerSlot) {
        Objects.requireNonNull(command, "command");
        SettlementResult result;
        try {
            result = unitOfWork.inTransaction(() -> {
                SettlementRecord locked = settlements.findByBusinessEventForUpdate(command.businessEventId())
                        .orElseThrow(() -> ErrorCode.SETTLEMENT_NOT_ELIGIBLE
                                .of("提现 " + command.aggregateId() + " 没有结算记录，拒绝放款"));
                if (locked.state() != SettlementRecord.State.PENDING) {
                    throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("提现 " + command.aggregateId() + " 状态 "
                            + locked.state() + " 不可放款（只有 PENDING 可以放款）");
                }
                return settleInTx(command, operatorId, customerSlot, false);
            });
        } catch (PostingFailed failure) {
            persistPostingFailure(failure);
            throw failure.cause();
        }
        return result;
    }

    /**
     * 落账失败的事实，在回滚之后另起一个工作单元落地。
     *
     * <p>{@code JooqUnitOfWork} 对从 action 抛出的异常整体回滚，而 jOOQ 的
     * {@code ThreadLocalTransactionProvider} 不支持嵌套事务，所以在 {@code settleInTx} 里
     * {@code save(FAILED)} 必然落空：那笔结算单随分录一起消失，{@code settleInTx} 里
     * "重试 FAILED 单"的分支在生产上永远进不去，事后对账只剩"钱没动，为什么没动"。
     * 资金写仍然整体回滚（这是对的），只有失败事实改到回滚之后写。
     */
    private void persistPostingFailure(PostingFailed failure) {
        SettlementCommand command = failure.command();
        Instant at = failure.failedAt();
        try {
            unitOfWork.inTransaction(() -> {
                SettlementRecord existing = settlements.findByBusinessEvent(command.businessEventId()).orElse(null);
                if (existing == null) {
                    // 首次尝试的那行 PENDING 已随回滚消失，这里补一行 FAILED 作为该业务事实的唯一留痕。
                    settlements.insert(SettlementRecord.request(command, failure.settlementId(), failure.operatorId(), at)
                            .failed(failure.detail(), at));
                } else if (!existing.isSettled() && existing.state() != SettlementRecord.State.FAILED) {
                    settlements.save(existing.failed(failure.detail(), at), existing.expectedVersion());
                }
                // 已是 FAILED 就不再重复迁移状态（FAILED→FAILED 不是合法迁移），但每一次尝试都必须
                // 在审计面上留一条：状态是这条事实的现在，审计是它的过程——重试再失败若无痕，
                // 运维只能看见"一笔老失败"，看不见它刚刚又失败过一次。
                auditSystem(failure.tenantId(), "SETTLEMENT_POSTING_FAILED", failure.settlementId(), "FAILED",
                        failure.detail(), command.traceId(), at);
                return null;
            });
        } catch (RuntimeException durableWriteFailure) {
            // 本模块不引日志依赖（领域层保持框架无关）。原始失败仍是调用方看到的第一因，
            // 而"连失败事实都没落成"挂在它身上一起走，不再无声。
            failure.cause().addSuppressed(durableWriteFailure);
        }
    }

    /** 落账失败 + 回滚后重写失败事实所需的现场。只在用例内部传递，不外泄。 */
    private static final class PostingFailed extends RuntimeException {

        private final transient V2Exception cause;
        private final transient long tenantId;
        private final transient PublicId settlementId;
        private final transient PublicId operatorId;
        private final transient SettlementCommand command;
        private final transient Instant failedAt;

        PostingFailed(V2Exception cause, long tenantId, PublicId settlementId, PublicId operatorId,
                      SettlementCommand command, Instant failedAt) {
            super(cause.getMessage(), cause);
            this.cause = cause;
            this.tenantId = tenantId;
            this.settlementId = settlementId;
            this.operatorId = operatorId;
            this.command = command;
            this.failedAt = failedAt;
        }

        @Override
        public synchronized V2Exception getCause() {
            return cause;
        }

        V2Exception cause() {
            return cause;
        }

        long tenantId() {
            return tenantId;
        }

        PublicId settlementId() {
            return settlementId;
        }

        PublicId operatorId() {
            return operatorId;
        }

        SettlementCommand command() {
            return command;
        }

        Instant failedAt() {
            return failedAt;
        }

        String detail() {
            return cause.detail();
        }
    }

    private SettlementResult settleInTx(SettlementCommand command, PublicId operatorId,
                                        LedgerBalanceSlot customerSlot, boolean allowFailedRetry) {
        if (command.tenantId() == null) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("结算命令缺少租户上下文");
        }
        long tenantId = command.tenantId();
        Instant now = time.now();

        Optional<SettlementRecord> existing = settlements.findByBusinessEvent(command.businessEventId());
        if (existing.isPresent() && existing.get().isSettled()) {
            // 同一业务事实重投：直接返回首次结果，不再产生第二笔资金事实。
            SettlementRecord done = existing.get();
            return new SettlementResult(done.settlementId(), done.businessEventId(), done.kind(), done.orderId(),
                    done.amount(), done.state(), true, 0);
        }
        SettlementRecord inFlight = existing.orElse(null);
        requireNotAlreadyDone(settlements.findByUniqueKey(tenantId, command.aggregateId(), command.kind(),
                SettlementRecord.scopeSuffixOf(command)), command);

        PublicId settlementId = inFlight == null ? ids.next() : inFlight.settlementId();
        List<LedgerLeg> legs = planLegs(command, settlementId, customerSlot);
        boolean newlyRequested = inFlight == null;
        SettlementRecord record = newlyRequested
                ? settlements.insert(SettlementRecord.request(command, settlementId, operatorId, now))
                : inFlight;
        if (newlyRequested) {
            events.publish(EventKind.SETTLEMENT_REQUESTED, ids.next(), record.settlementId(), tenantId, now,
                    command.traceId(), payload(record, now));
        } else if (record.state() == SettlementRecord.State.FAILED) {
            if (!allowFailedRetry) {
                // 提现放款路径：FAILED 是"已驳回"的终局（解冻已做），绝不能按"重试"复活。
                throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of("结算 " + record.settlementId()
                        + " 状态 FAILED（已驳回/已失败），不允许复活");
            }
            record = settlements.save(record.retried(now), record.expectedVersion());
        }

        LedgerApplicationService.PostResult posted;
        try {
            posted = ledger.post(command.businessEventId(), tenantId, legs, operatorId);
        } catch (V2Exception ex) {
            // 乐观锁冲突是“这次没抢到”，不是“这笔结算失败”：把整笔回滚，让调用方/重试器在
            // 新事务里重读余额后重试。若在这里落 FAILED，一笔可自愈的并发冲突会被写成终态，
            // 提现路径的 FAILED 又是不可复活（P1-6 的资金冻结）。
            if (ex.errorCode() == ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                throw ex;
            }
            // 此刻仍在外层工作单元里：这里写任何行都会随下面的异常一起回滚，
            // 所以只把现场带出去，失败事实由 settle() 在回滚之后另起工作单元落。
            throw new PostingFailed(ex, tenantId, record.settlementId(), operatorId, command, now);
        }
        SettlementRecord settled = settlements.save(record.settled(now), record.expectedVersion());
        events.publish(EventKind.SETTLEMENT_SUCCEEDED, ids.next(), settled.settlementId(), tenantId, now,
                command.traceId(), payload(settled, now));
        auditSystem(tenantId, "SETTLEMENT_SUCCEEDED", settled.settlementId(), "OK",
                settled.kind() + " " + settled.amount() + " entries=" + posted.posting().entries().size()
                        + " ledgerReplayed=" + posted.replayed(), command.traceId(), now);
        return new SettlementResult(settled.settlementId(), settled.businessEventId(), settled.kind(),
                settled.orderId(), settled.amount(), settled.state(), posted.replayed(),
                posted.posting().entries().size());
    }

    /**
     * 撤销一笔已完成的结算：账本侧追加红冲分录，业务侧状态置 REVERSED。
     *
     * <p>红冲幂等键固定为 {@code <原幂等键>:reversal}，因此重复撤销只会落一次反向分录。
     */
    public SettlementResult reverseSettlement(PublicId settlementId, String reason, PublicId operatorId) {
        return unitOfWork.inTransaction(() -> reverseSettlementInTx(settlementId, reason, operatorId));
    }

    private SettlementResult reverseSettlementInTx(PublicId settlementId, String reason, PublicId operatorId) {
        SettlementRecord record = settlements.requireById(settlementId);
        if (!record.isSettled()) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE
                    .of("结算 " + settlementId + " 状态 " + record.state() + " 不可撤销");
        }
        Instant now = time.now();
        LedgerApplicationService.PostResult reversed = ledger.reverse(record.businessEventId(),
                record.businessEventId() + ":reversal", operatorId);
        SettlementRecord updated = settlements.save(record.reversed(reason, now), record.expectedVersion());
        auditSystem(updated.tenantId(), "SETTLEMENT_REVERSED", updated.settlementId(), "OK",
                (reason == null ? "人工撤销" : reason) + " reversalKey=" + reversed.posting().businessEventId(),
                updated.traceId(), now);
        return new SettlementResult(updated.settlementId(), updated.businessEventId(), updated.kind(),
                updated.orderId(), updated.amount(), updated.state(), false, reversed.posting().entries().size());
    }

    /**
     * 解析命令涉及的账户并生成记账腿。
     *
     * <p>公开是为了让提现这类"先生成结算事实、再自行落账"的用例复用同一套规则，
     * 避免出现第二种记账口径。
     */
    public List<LedgerLeg> planLegs(SettlementCommand command, PublicId settlementId,
                                    LedgerBalanceSlot customerSlot) {
        Map<PublicId, LedgerAccount> accounts = new LinkedHashMap<>();
        if (command.payerAccountId() != null) {
            accounts.put(command.payerAccountId(), requireUsableAccount(command, command.payerAccountId()));
        }
        if (command.payeeAccountId() != null) {
            accounts.put(command.payeeAccountId(), requireUsableAccount(command, command.payeeAccountId()));
        }
        return SettlementLegPlanner.INSTANCE.plan(command, accounts, settlementId,
                platformAccounts(command.tenantId(), command.amount().currency()), customerSlot);
    }

    public Optional<SettlementRecord> findByBusinessEvent(String businessEventId) {
        return settlements.findByBusinessEvent(businessEventId);
    }

    public SettlementRecord requireById(PublicId settlementId) {
        return settlements.requireById(settlementId);
    }

    /**
     * 对外读取结算记录：跨租户与不存在同答 404，避免结算单号成为跨校存在性探针。
     *
     * <p>提现单是 {@code kind=WITHDRAWAL} 的结算记录，路由 {@code GET /withdrawals/{id}} 应调用
     * {@link WalletApplicationService#findWithdrawalForTenant}（它在租户之外还复核 kind）。
     */
    public SettlementRecord findForTenant(long tenantId, PublicId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        SettlementRecord record = settlements.requireById(settlementId);
        if (record.tenantId() != tenantId) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("结算记录不存在: " + settlementId);
        }
        return record;
    }

    public List<SettlementRecord> settlementsOfOrder(PublicId orderId) {
        return settlements.findByOrder(orderId);
    }

    private void requireNotAlreadyDone(Optional<SettlementRecord> byKey, SettlementCommand command) {
        if (byKey.isEmpty()) {
            return;
        }
        SettlementRecord existing = byKey.get();
        if (existing.isSettled()) {
            throw ErrorCode.SETTLEMENT_ALREADY_DONE
                    .of("订单 " + command.aggregateId() + " 的 " + command.kind() + " 已完成结算");
        }
        if (!existing.businessEventId().equals(command.businessEventId())) {
            throw ErrorCode.SETTLEMENT_ALREADY_DONE.of("订单 " + command.aggregateId() + " 的 " + command.kind()
                    + " 已由幂等键 " + existing.businessEventId() + " 在处理，拒绝换键重复结算");
        }
    }

    private LedgerAccount requireUsableAccount(SettlementCommand command, PublicId accountId) {
        LedgerAccount account = ledger.account(accountId);
        account.requireTenant(command.tenantId());
        account.requireCurrency(command.amount().currency());
        return account;
    }

    /** 平台对手账户按需解析：缺失的科目只有在被某类结算真正用到时才报错。 */
    private SettlementLegPlanner.PlatformAccounts platformAccounts(long tenantId, String currency) {
        return new SettlementLegPlanner.PlatformAccounts(
                findPlatform(tenantId, LedgerAccountType.USER_WALLET, AccountNature.ASSET, currency),
                findPlatform(tenantId, LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY, currency),
                findPlatform(tenantId, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE, currency),
                findPlatform(tenantId, LedgerAccountType.VIP_LIABILITY, AccountNature.LIABILITY, currency),
                quotaPools(tenantId, currency));
    }

    private Map<LedgerAccountType, LedgerAccount> quotaPools(long tenantId, String currency) {
        Map<LedgerAccountType, LedgerAccount> pools = new EnumMap<>(LedgerAccountType.class);
        for (LedgerAccountType type : List.of(LedgerAccountType.AI_TOKEN, LedgerAccountType.SCORE)) {
            LedgerAccount pool = findPlatform(tenantId, type, AccountNature.LIABILITY, currency);
            if (pool != null) {
                pools.put(type, pool);
            }
        }
        return pools;
    }

    private LedgerAccount findPlatform(long tenantId, LedgerAccountType type, AccountNature nature, String currency) {
        return ledger.findPlatformAccount(tenantId, type, nature)
                .filter(account -> account.currency().equals(currency))
                .orElse(null);
    }

    private MoneyEventPayloads.SettlementEvent payload(SettlementRecord record, Instant now) {
        return new MoneyEventPayloads.SettlementEvent(record.settlementId(), record.businessEventId(), record.kind(),
                record.orderId(), record.aggregateType(), record.payerAccountId(), record.payeeAccountId(),
                record.amount(), now);
    }

    private void auditSystem(long tenantId, String action, PublicId resourceId, String outcome, String detail,
                             String traceId, Instant at) {
        audit.record(AuditTrailPort.AuditFact.system(ids.next(), tenantId, action, RESOURCE_SETTLEMENT, resourceId,
                outcome, detail, traceId, at));
    }
}
