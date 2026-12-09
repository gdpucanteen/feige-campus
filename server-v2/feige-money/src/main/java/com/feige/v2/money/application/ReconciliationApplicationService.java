package com.feige.v2.money.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.FourWayReconciliation;
import com.feige.v2.money.domain.reconciliation.ReconciliationDifference;
import com.feige.v2.money.domain.reconciliation.ReconciliationSnapshot;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.ReconciliationPort;
import com.feige.v2.money.port.RefundOrderRepository;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.money.port.WalletRepository;

/**
 * 对账用例：订单 / 账本 / 钱包投影 / 渠道账单四方比对，产出差异并开补偿工单。
 *
 * <p>本服务只读不改：任何差异都不会自动抹平余额，也不会自动改订单状态。
 * 需要修正时只有一条路——{@link #reverseAsCompensation} 由已开工单的人工裁决触发，
 * 在账本上追加红冲分录（保留原分录）并留审计。
 */
public class ReconciliationApplicationService {

    private static final String RESOURCE_PAYMENT_ORDER = "payment_order";

    /**
     * 渠道账单口径时区：微信/天阙的 {@code bill_date} 是北京时间自然日。
     * 与 {@code StatementApplicationService#CHANNEL_BILLING_ZONE} 必须同一口径，
     * 否则"按订单推导账单日"和"账单导入窗口"会把同一笔收款归到不同日期。
     */
    private static final java.time.ZoneId CHANNEL_BILLING_ZONE = java.time.ZoneId.of("Asia/Shanghai");
    private static final String RESOURCE_COMPENSATION_CASE = "compensation_case";

    private final PaymentOrderRepository orders;
    private final RefundOrderRepository refunds;
    private final SettlementRepository settlements;
    private final WalletRepository wallets;
    private final LedgerApplicationService ledger;
    private final CompensationCaseRepository cases;
    private final ReconciliationPort channelBooks;
    private final DomainEventPublisher events;
    private final AuditTrailPort audit;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final MoneyIdGenerator ids;
    private V2Metrics metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public ReconciliationApplicationService(PaymentOrderRepository orders, RefundOrderRepository refunds,
                                            SettlementRepository settlements, WalletRepository wallets,
                                            LedgerApplicationService ledger, CompensationCaseRepository cases,
                                            ReconciliationPort channelBooks, DomainEventPublisher events,
                                            AuditTrailPort audit, UnitOfWork unitOfWork, TimeProvider time,
                                            MoneyIdGenerator ids) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.cases = Objects.requireNonNull(cases, "cases");
        this.channelBooks = Objects.requireNonNull(channelBooks, "channelBooks");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    public record ReconciliationReport(PublicId paymentOrderId, long tenantId, Money orderAmount,
                                       List<ReconciliationDifference> differences,
                                       Map<ReconciliationDifference.Kind, PublicId> caseByDifference,
                                       Money walletAvailable, Money walletFrozen, boolean statementConsidered) {

        public ReconciliationReport {
            differences = List.copyOf(differences);
            caseByDifference = Map.copyOf(caseByDifference);
        }

        public boolean clean() {
            return differences.isEmpty();
        }
    }

    /**
     * durable worker 入口：任务参数只可能带账单日；没带时按订单自身推导——
     * 已收款用 paidAt 的<b>渠道账单口径日</b>（北京时间；渠道按交易成功日记账），没收款用今天。
     * 渠道侧规则是否参与由"该日账单是否已导入"决定，不让"账单还没下来"判成差异。
     */
    public ReconciliationReport reconcileFromQueue(PublicId paymentOrderId, String params) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        LocalDate statementDate = null;
        if (params != null && !params.isBlank()) {
            for (String part : params.split("\\|")) {
                if (part.startsWith("date=")) {
                    statementDate = LocalDate.parse(part.substring("date=".length()));
                }
            }
        }
        if (statementDate == null) {
            // 必须与 StatementApplicationService 的账单日窗口同一口径（Asia/Shanghai），
            // 否则同一笔订单在两条路径上会被归到不同账单日。
            statementDate = order.paidAt() == null
                    ? time.now().atZone(CHANNEL_BILLING_ZONE).toLocalDate()
                    : order.paidAt().atZone(CHANNEL_BILLING_ZONE).toLocalDate();
        }
        boolean statementLoaded = channelBooks.statementImported(order.tenantId(), order.channel(), order.merchantId(),
                statementDate);
        return reconcilePaymentOrder(paymentOrderId, statementDate, statementLoaded);
    }

    /**
     * 单笔订单四方对账。
     *
     * @param statementDate    渠道账单归属日；账单尚未导入时传当天并置 {@code statementLoaded=false}
     * @param statementLoaded  是否已导入该日账单；未导入时跳过渠道侧规则，避免把"账单还没下来"判成差异
     */
    public ReconciliationReport reconcilePaymentOrder(PublicId paymentOrderId, LocalDate statementDate,
                                                     boolean statementLoaded) {
        // 单笔对账 = 差异工单 + 事件 + 审计；逐单一个边界，一批里某单失败不该回滚别人已登记的差异。
        return unitOfWork.inTransaction(() -> reconcilePaymentOrderInTx(paymentOrderId, statementDate,
                statementLoaded));
    }

    private ReconciliationReport reconcilePaymentOrderInTx(PublicId paymentOrderId, LocalDate statementDate,
                                                          boolean statementLoaded) {
        PaymentOrder order = orders.requireById(paymentOrderId);
        Instant now = time.now();
        ReconciliationSnapshot snapshot = snapshotOf(order, statementDate, statementLoaded, now);
        List<ReconciliationDifference> differences = FourWayReconciliation.INSTANCE.compare(snapshot);
        Map<ReconciliationDifference.Kind, PublicId> caseIds = new LinkedHashMap<>();
        for (ReconciliationDifference difference : differences) {
            metrics.reconciliationDifference(difference.kind().name());
            CompensationCase opening = CompensationCase.open(ids.next(), order.tenantId(),
                    difference.compensationKind(), difference.subjectType(), difference.subjectId(),
                    difference.discrepancyAmount(), difference.kind() + ": " + difference.detail(), null,
                    order.traceId(), now);
            CompensationCaseRepository.OpenResult opened = cases.openIfAbsent(opening);
            caseIds.put(difference.kind(), opened.caseId());
            if (opened.createdThisCall()) {
                events.publish(EventKind.LEDGER_COMPENSATION_REQUIRED, ids.next(), opened.caseId(), order.tenantId(),
                        now, order.traceId(), new MoneyEventPayloads.CompensationRequired(opened.caseId(),
                                difference.compensationKind(), difference.subjectType(), difference.subjectId(),
                                difference.discrepancyAmount(), difference.detail(), now));
            }
        }
        audit("RECONCILIATION_RUN", order.tenantId(), RESOURCE_PAYMENT_ORDER, paymentOrderId,
                differences.isEmpty() ? "CLEAN" : "DIFFERENCE",
                "differences=" + differences.size() + " statementLoaded=" + statementLoaded, order.traceId(), now);
        return new ReconciliationReport(paymentOrderId, order.tenantId(), order.amount(), differences, caseIds,
                snapshot.wallet().available(), snapshot.wallet().frozen(), statementLoaded);
    }

    /** 定时任务入口：账单是否可用由导入任务的成功与否决定。 */
    public List<ReconciliationReport> reconcileBatch(List<PublicId> paymentOrderIds, LocalDate statementDate,
                                                    boolean statementLoaded) {
        List<ReconciliationReport> reports = new ArrayList<>(paymentOrderIds.size());
        for (PublicId orderId : paymentOrderIds) {
            reports.add(reconcilePaymentOrder(orderId, statementDate, statementLoaded));
        }
        return List.copyOf(reports);
    }

    /** 差异未清零即视为门禁不通过（发布前检查用），但不会因此修改任何资金数据。 */
    public void requireClean(ReconciliationReport report) {
        if (!report.clean()) {
            throw ErrorCode.RECONCILIATION_DIFFERENCE.of("订单 " + report.paymentOrderId() + " 存在 "
                    + report.differences().size() + " 条对账差异，已进入补偿队列");
        }
    }

    /** 管理端工单分页：租户由可信身份上下文传入，状态可选，ID 倒序。 */
    public com.feige.v2.kernel.pagination.CursorPage<CompensationCase> listCasesInTenant(
            long tenantId, java.util.Set<CompensationCase.State> states, String cursor, int limit) {
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("补偿工单查询缺少租户上下文");
        }
        return cases.findPageByTenant(tenantId, states, cursor, limit);
    }

    /** 管理端按 ID 读取：跨校与不存在同答 404。 */
    public CompensationCase requireCaseInTenant(long tenantId, PublicId caseId) {
        CompensationCase found = cases.requireById(caseId);
        if (found.tenantId() != tenantId) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("补偿工单不存在: " + caseId);
        }
        return found;
    }

    /**
     * 红冲候选（P0-05）：工单差异主体在本校账本里真实落过的业务事件。
     * 管理端只能从这些事件里选，不允许自由输入；与 {@link #reverseAsCompensation} 的
     * 事件归属校验同源（sourceId == case.subjectId）。
     */
    public List<LedgerEntry> originalEventsOfCase(long tenantId, PublicId caseId) {
        CompensationCase found = requireCaseInTenant(tenantId, caseId);
        if (!found.isOpen()) {
            throw ErrorCode.CONFLICT.of("工单 " + caseId + " 状态 " + found.state() + " 已终态，不能红冲");
        }
        return ledger.entriesBySource(tenantId, found.subjectId());
    }

    /**
     * 工单裁决：只改工单状态并留审计。
     *
     * <p>"通过"不等于改账：需要修正资金时必须另外调用 {@link #reverseAsCompensation}，
     * 这样每一笔余额变动都能追溯到一条红冲分录。OPEN 状态的工单由裁决人先认领再结单，
     * 保证工单轨迹里始终有经办人。
     */
    public CompensationCase resolveCase(PublicId caseId, PublicId operatorId, boolean approved, String note,
                                        long expectedVersion) {
        return unitOfWork.inTransaction(
                () -> resolveCaseInTx(caseId, operatorId, approved, note, expectedVersion));
    }

    private CompensationCase resolveCaseInTx(PublicId caseId, PublicId operatorId, boolean approved, String note,
                                             long expectedVersion) {
        CompensationCase caseToResolve = cases.requireById(caseId);
        if (caseToResolve.version() != expectedVersion) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("工单 " + caseId + " 已被其他管理员处理");
        }
        Instant now = time.now();
        CompensationCase staged = caseToResolve.claimForAdjudication(operatorId, now);
        CompensationCase updated = approved ? staged.resolve(note, operatorId, now) : staged.reject(note, operatorId, now);
        CompensationCase saved = cases.save(updated, caseToResolve.expectedVersion());
        audit(approved ? "COMPENSATION_CASE_RESOLVED" : "COMPENSATION_CASE_REJECTED", saved.tenantId(),
                RESOURCE_COMPENSATION_CASE, caseId, "OK", note, saved.traceId(), now);
        return saved;
    }

    /**
     * 人工修正的唯一资金出口：对已落账的业务事实追加红冲分录。
     *
     * <p>P0-05 三道守卫缺一不可：
     * <ol>
     *   <li><b>租户一致</b>：原分录的 tenantId 必须等于工单 tenantId——否则 A 校工单可以冲 B 校账；</li>
     *   <li><b>事件归属</b>：原分录的每一腿 sourceId 必须等于工单差异主体 subjectId——拿到任意
     *       businessEventId 也不能借一张无关工单红冲；</li>
     *   <li><b>一次消费</b>：红冲成功即在同一事务里认领并关闭工单；终态工单不能再次作为修正依据。</li>
     * </ol>
     *
     * @param requiredCaseId 必须是一张处于 OPEN/IN_REVIEW 的工单，保证每次红冲都有裁决依据
     */
    public LedgerApplicationService.PostResult reverseAsCompensation(String originalBusinessEventId,
                                                                    String reversalBusinessEventId,
                                                                    PublicId requiredCaseId, PublicId operatorId,
                                                                    String reason) {
        // 红冲 = 反向分录 + 工单状态 + 审计。三者不同提交会出现"钱冲了但工单还 OPEN"，
        // 于是同一张工单可以被再冲一次。
        return unitOfWork.inTransaction(() -> reverseAsCompensationInTx(originalBusinessEventId,
                reversalBusinessEventId, requiredCaseId, operatorId, reason));
    }

    private LedgerApplicationService.PostResult reverseAsCompensationInTx(String originalBusinessEventId,
                                                                         String reversalBusinessEventId,
                                                                         PublicId requiredCaseId,
                                                                         PublicId operatorId, String reason) {
        CompensationCase caseToUse = cases.requireById(requiredCaseId);
        if (operatorId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("人工红冲必须记录操作者");
        }
        if (!caseToUse.isOpen()) {
            throw ErrorCode.CONFLICT.of("工单 " + requiredCaseId + " 状态 " + caseToUse.state() + " 不可执行资金修正");
        }
        if (reason == null || reason.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("人工红冲必须写明原因");
        }
        LedgerPosting original = ledger.postingOf(originalBusinessEventId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND
                        .of("待红冲的业务事实在账本中不存在: " + originalBusinessEventId));
        // 1）租户隔离：原分录必须与工单同租户（P0-05 的跨校红冲缺口）。
        if (original.tenantId() != caseToUse.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("原资金事件不属于工单所在租户，拒绝跨校红冲");
        }
        // 2）事件归属：每一腿的来源事实必须就是工单差异主体（外部拿到别的 businessEventId 也无效）。
        boolean belongsToSubject = !original.entries().isEmpty()
                && original.entries().stream().allMatch(entry -> caseToUse.subjectId().equals(entry.sourceId()));
        if (!belongsToSubject) {
            throw ErrorCode.CONFLICT.of("原资金事件不属于工单 " + requiredCaseId + " 的差异主体 "
                    + caseToUse.subjectType() + ":" + caseToUse.subjectId() + "，拒绝红冲");
        }
        LedgerApplicationService.PostResult reversed = ledger.reverse(originalBusinessEventId,
                reversalBusinessEventId, operatorId);
        // 3）一次消费：认领 + 结单在同一事务；OPEN 先落 IN_REVIEW（轨迹里始终有经办人）。
        Instant now = time.now();
        CompensationCase claimed = caseToUse.claimForAdjudication(operatorId, now);
        if (!claimed.equals(caseToUse)) {
            claimed = cases.save(claimed, caseToUse.expectedVersion());
        }
        CompensationCase resolved = claimed.resolve(
                "已按工单红冲: original=" + originalBusinessEventId + " reversal=" + reversalBusinessEventId
                        + " reason=" + reason, operatorId, now);
        cases.save(resolved, claimed.expectedVersion());
        audit("COMPENSATION_REVERSAL_POSTED", caseToUse.tenantId(), RESOURCE_COMPENSATION_CASE, requiredCaseId, "OK",
                reason + " original=" + originalBusinessEventId + " reversal=" + reversalBusinessEventId,
                caseToUse.traceId(), now);
        return reversed;
    }

    private ReconciliationSnapshot snapshotOf(PaymentOrder order, LocalDate statementDate, boolean statementLoaded,
                                              Instant now) {
        String currency = order.amount().currency();
        Money zero = Money.ofMinor(0L, currency);
        LedgerPosting capture = ledger.postingOf(order.captureBusinessEventId()).orElse(null);
        int captureEntries = countCaptureEntries(order, currency);
        Money refundTotal = zero;
        for (RefundOrder refund : refunds.findByPaymentOrder(order.orderId())) {
            if (refund.state() != RefundState.SUCCEEDED) {
                continue;
            }
            refundTotal = refundTotal.add(ledger.postingOf(refund.payoutBusinessEventId())
                    .map(LedgerPosting::grossAmount)
                    .orElseGet(() -> zero));
        }
        Money settledTotal = zero;
        Money refundSettledTotal = zero;
        for (SettlementRecord record : settlements.findByOrder(order.orderId())) {
            if (record.state() != SettlementRecord.State.SETTLED) {
                continue;
            }
            if (isRefundKind(record.kind())) {
                refundSettledTotal = refundSettledTotal.add(record.amount());
            } else {
                settledTotal = settledTotal.add(record.amount());
            }
        }
        PublicId walletAccountId = walletAccountOf(order);
        WalletAccount view = wallets.find(walletAccountId).orElse(null);
        LedgerAccount.DerivedBalances derived = ledger.deriveBalances(walletAccountId);
        ReconciliationPort.ChannelStatementLine line = statementLoaded
                ? channelBooks.findLine(order.channel(), order.merchantId(), statementDate, order.orderId())
                        .orElse(null)
                : null;
        return new ReconciliationSnapshot(order.orderId(), order.tenantId(), currency,
                new ReconciliationSnapshot.OrderFacts(order.amount(), order.state(), order.channelTransactionId(),
                        order.isExpired(now)),
                new ReconciliationSnapshot.LedgerFacts(
                        capture == null ? zero : capture.grossAmount(), refundTotal, captureEntries, 0),
                new ReconciliationSnapshot.WalletFacts(view == null ? zero : view.available(),
                        view == null ? zero : view.frozen(), derived),
                new ReconciliationSnapshot.ChannelFacts(statementLoaded, line != null && line.paid(),
                        line == null ? zero : line.billedAmount(),
                        line == null ? null : line.channelTransactionId()),
                new ReconciliationSnapshot.SettlementFacts(settledTotal, refundSettledTotal));
    }

    /**
     * 统计该订单在账本里的收款分录条数。
     *
     * <p>不只看 businessEventId：一条"换了幂等键的重复收款"在 businessEventId 维度完全合法，
     * 只有按账户分录统计才能暴露出来。
     */
    private int countCaptureEntries(PaymentOrder order, String currency) {
        LedgerAccount payee = ledger.account(order.payeeAccountId());
        if (!payee.currency().equals(currency)) {
            return 0;
        }
        LedgerDirection increaseSide = payee.nature().increasesOn();
        int count = 0;
        for (LedgerEntry entry : ledger.allEntries(order.payeeAccountId(), LedgerBalanceSlot.AVAILABLE)) {
            if (entry.direction() == increaseSide
                    && entry.sourceId().equals(order.orderId())
                    && (entry.sourceType() == com.feige.v2.money.domain.ledger.LedgerSourceType.TOP_UP
                    || entry.sourceType() == com.feige.v2.money.domain.ledger.LedgerSourceType.PAYMENT_CAPTURE)) {
                count++;
            }
        }
        return count;
    }

    /** 对账要看的是"用户侧钱包"：入账账户本身有读模型时用它，否则用订单登记的钱包。 */
    private PublicId walletAccountOf(PaymentOrder order) {
        LedgerAccount payee = ledger.account(order.payeeAccountId());
        return payee.projectsToWallet() ? payee.accountId() : order.walletAccountId();
    }

    private static boolean isRefundKind(SettlementCommand.SettlementKind kind) {
        return kind == SettlementCommand.SettlementKind.ESCROW_REFUND
                || kind == SettlementCommand.SettlementKind.VIP_REFUND
                || kind == SettlementCommand.SettlementKind.AI_TOKEN_REFUND
                || kind == SettlementCommand.SettlementKind.ACTIVITY_REFUND;
    }

    private void audit(String action, long tenantId, String resourceType, PublicId resourceId, String outcome,
                       String detail, String traceId, Instant at) {
        audit.record(AuditTrailPort.AuditFact.system(ids.next(), tenantId, action, resourceType, resourceId, outcome,
                detail, traceId, at));
    }
}
