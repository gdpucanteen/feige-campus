package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.trade.PriceChange;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 二手交易应用服务：状态机唯一的落库通道（门面）。
 *
 * <p>职责边界（附录 A §3.3）：
 * <ul>
 *   <li>租户与操作者只认服务端签发的 {@link ActiveTenant}，请求体里的 schoolId 不参与判定；</li>
 *   <li>写命令以 {@code 操作者 + 动作 + 幂等键} 抢占执行权，事件消费以 {@code messageId} 抢占 Inbox，
 *       重放返回首次结果而不是二次执行；</li>
 *   <li>资金只通过 {@link SettlementCommandPort} 投递命令、只通过 {@link PaymentQueryPort} 复核事实，
 *       本类不存在任何"改余额"的代码路径；</li>
 *   <li>每次迁移都产出 {@link StateMove} 审计并与 CAS 更新、事件 Outbox 同事务——全部写用例的
 *       方法体整体包在 {@link UnitOfWork} 里，只有入参校验留在边界外；</li>
 *   <li>超时不起线程：只按游标返回待处理任务，由 platform 调度器逐条回调 {@link #applyTimeout}。</li>
 *   <li><b>R-14 拆分第一刀（2026-10-22）</b>：只读查询 {@link #listMine} /
 *       {@link #findForActor} / {@link #dueTimeouts} 的实现已迁到同包
 *       {@link SecondhandListingReadService}；本类保留同名公开方法做门面委托（行为/签名不变）。</li>
 *   <li><b>R-14 拆分第二刀（2026-10-22）</b>：写路径实现迁到同包 {@link SecondhandOrderService}
 *       （订单生命周期）与 {@link SecondhandArbitrationService}（仲裁）；**事务边界仍在
 *       本类 public 方法的 {@link UnitOfWork#inTransaction} 上**，新类只承载"已在工作单元内"的方法体。
 *       构造器签名、Controller/worker/IT 调用点、public records/错误码/状态机语义均未改。</li>
 * </ul>
 */
public class TradeApplicationService {

    private static final int MAX_SCAN_LIMIT = 200;

    private final UnitOfWork unitOfWork;
    private final SecondhandOrderService orderWrites;

    /**
     * 一批订单的到账期截止时刻（V179）：控制器展示"货款到账期至某时、期满可提现"。
     *
     * <p>空表 = 没这回事（未出账 / 已解冻 / 未接线），视图如实省略，不倒推一个时间。
     */
    public java.util.Map<PublicId, java.time.Instant> payoutHoldUntilOf(long tenantId,
                                                                       java.util.Collection<PublicId> orderIds) {
        return orderWrites.payoutHoldUntilOf(tenantId, orderIds);
    }

    /**
     * 本单当前最多能退多少（V184 只读投影）：仲裁队列在裁决前显示上限。
     *
     * <p>与退款/取消的同一条口子同源（{@link SecondhandOrderService#refundCeiling}），
     * 控制器不得自己拿 paidAmount 重算——两处规则一旦走偏，运营会先看到假上限再吃 400。
     */
    public Money refundCeilingOf(SecondhandOrder order) {
        return orderWrites.refundCeiling(order);
    }

    private final SecondhandArbitrationService arbitrationWrites;
    private final SecondhandListingReadService readService;
    /** 审计端口同时承担管理端订单时间线的读路径（与写入同表同形）。 */
    private final AuditTrailPort audit;

    // ------------------------------------------------------------------ 命令与查询入参

    public record PlaceSecondhandOrder(long tenantId, PublicId listingId, PublicId sellerId, PublicId buyerId,
                                       String itemTitle, Money price, int quantity, String traceId,
                                       String pickupAddress, String remark, Money errandFee) {

        /** 不含跑腿费的旧口径：errandFee = 0，与本次合票改动前完全等价。 */
        public PlaceSecondhandOrder(long tenantId, PublicId listingId, PublicId sellerId, PublicId buyerId,
                                    String itemTitle, Money price, int quantity, String traceId,
                                    String pickupAddress, String remark) {
            this(tenantId, listingId, sellerId, buyerId, itemTitle, price, quantity, traceId, pickupAddress,
                    remark, Money.ZERO_CNY);
        }

        public PlaceSecondhandOrder {
            if (errandFee == null) errandFee = Money.ZERO_CNY;
        }
    }

    /** 支付到账通知：由支付上下文（验签 + 复核）投递；本服务仍会回查支付事实，通知本身不作为事实来源。 */
    public record PaymentSucceededNotice(long tenantId, PublicId orderId, PublicId paymentId, Money paidAmount,
                                         String messageId, String traceId) {
    }

    public record ShipOrder(long tenantId, PublicId orderId, String carrierCode, String trackingNo,
                            String note, String approvalRef, String traceId) {
    }

    public record ConfirmReceipt(long tenantId, PublicId orderId, String approvalRef, String reason, String traceId) {
    }

    public record ReturnGoods(long tenantId, PublicId orderId, String approvalRef, String traceId) {
    }

    public record RequestRefund(long tenantId, PublicId orderId, PublicId ticketId, Money amount, String reason,
                                String approvalRef, String traceId) {
    }

    public record ApproveRefund(long tenantId, PublicId orderId, PublicId ticketId, Money amount, String approvalRef,
                                String reason, String traceId) {
    }

    /** 卖家拒绝退款申请：理由必填（买家页据此显示否决原因）。 */
    public record RejectRefund(long tenantId, PublicId orderId, String reason, String traceId) {
    }

    /** 买家撤销退款申请：回到"已付款待发货"，无需理由。 */
    public record WithdrawRefund(long tenantId, PublicId orderId, String traceId) {
    }

    public record RefundReceipt(long tenantId, PublicId orderId, PublicId ticketId, Money refundedAmount,
                                String messageId, String traceId) {
    }

    /**
     * 退款命令被资金侧拒绝的回执（V177）。
     *
     * <p>只有一种情形要落欠款台账：付款方<b>不是</b>担保持有户，而是卖家的收款钱包——那说明货款早已
     * 放给卖家，他提走了钱，退款自然付不出。担保户退款被拒是另一类异常（余额/冻结问题），
     * 记成卖家欠款会把平台的账错算到个人头上，所以这里按付款账户严格分开。
     */
    public record RefundRejection(long tenantId, PublicId orderId, PublicId payerAccountId, Money amount,
                                  PublicId ticketId, String reason, String traceId) {
    }

    public record FileArbitration(long tenantId, PublicId orderId, PublicId respondentId, String claim,
                                  String traceId) {
    }

    public record SubmitArbitrationEvidence(long tenantId, PublicId orderId, PublicId caseId, String fileReference,
                                            String description, String traceId) {
    }

    public record RuleArbitration(long tenantId, PublicId orderId, PublicId caseId, ArbitrationCase.Ruling ruling,
                                  Money refundAmount, String approvalRef, String reason, String traceId) {
    }

    public record ExecuteArbitration(long tenantId, PublicId orderId, PublicId caseId, String reason,
                                     String traceId) {
    }

    public record ReleaseEscrow(long tenantId, PublicId orderId, String approvalRef, String traceId) {
    }

    public record SettlementReceipt(long tenantId, PublicId orderId, String businessEventId, boolean success,
                                    String reason, String traceId) {
    }

    public record CancelOrder(long tenantId, PublicId orderId, String approvalRef, String reason, String traceId) {
    }

    public record CloseOrder(long tenantId, PublicId orderId, String approvalRef, String reason, String traceId) {
    }

    public record Reprice(long tenantId, PublicId orderId, Money newPrice, String traceId) {
    }

    public record RepriceResult(SecondhandOrder order, PriceChange change) {
    }

    public record ScanQuery(String cursor, int limit) {

        public ScanQuery {
            if (limit <= 0 || limit > MAX_SCAN_LIMIT) {
                throw ErrorCode.VALIDATION_FAILED.of("扫描批量必须落在 1~" + MAX_SCAN_LIMIT + " 之间: " + limit);
            }
        }
    }

    public enum TimeoutKind {
        /** 未付款超时关闭并释放库存。 */
        PAYMENT_TIMEOUT,
        /** 卖家发货超时：买家可无责取消，资金进入待退款。 */
        SHIPMENT_OVERDUE,
        /** 买家沉默到期：系统自动确认收货。 */
        AUTO_CONFIRM,
        /** 卖家未响应退款申请：系统自动审核通过并投递退款命令。 */
        REFUND_AUTO_APPROVAL,
        /** 已具备放款条件但命令未投递或回执丢失：按同一幂等键重投。 */
        SETTLEMENT_SUBMIT,
        /** 买家确认收货后长期无人点“完成放款”：按兜底宽限期自动放款，避免担保资金无限期滞留。 */
        AUTO_RELEASE
    }

    /** 超时任务只是"某单某类到期"的游标条目；{@code deadline} 为空表示该单暂不可处理。 */
    public record TimeoutTask(PublicId orderId, long tenantId, TimeoutKind kind, Instant deadline) {
    }

    public record ShippedPayload(PublicId orderId, PublicId buyerId, PublicId sellerId, String trackingNo) {
    }

    public record CompletedPayload(PublicId orderId, PublicId buyerId, PublicId sellerId, long heldMinor) {
    }

    public record RefundFinalPayload(PublicId orderId, PublicId buyerId, String paymentState, long refundedMinor) {
    }

    public record SettlementRequestedPayload(String businessEventId, String kind, PublicId orderId, long amountMinor) {
    }

    // ------------------------------------------------------------------ 装配

    /** 业务指标端口：装配期由 CommerceConfiguration.compose 在构造后注入（门面转发给订单写路径）。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        orderWrites.setMetrics(metrics);
    }

    /** 成长体系接线端口：装配期由 bootstrap 注入（门面转发给二手订单写路径）。 */
    public void setGrowthEventPort(com.feige.v2.kernel.growth.GrowthEventPort growth) {
        orderWrites.growth = growth == null ? com.feige.v2.kernel.growth.GrowthEventPort.NOOP : growth;
    }

    /**
     * 来源失效联动（V155）：二手全额退款时收口它叫出来的跑腿单。
     * 装配期由 {@code CommerceConfiguration} 用跑腿应用服务的方法引用注入；缺省 noop。
     */
    /** V172：把"平台垫付查询"转发给二手写路径（结算放款要用它扣回）。 */
    /** V173：把售后冻结转发给二手写路径（放款记冻结、提现闸门按台账扣）。 */
    /** 卖家售后欠款台账（V177）：提现/发布/放款三处闸门与退款被拒回执共用同一个服务实例。 */
    public void setSellerDebts(SecondhandSellerDebtService sellerDebts) {
        orderWrites.setSellerDebts(sellerDebts);
    }

    public void setPayoutHolds(SecondhandPayoutHoldService payoutHolds) {
        orderWrites.setPayoutHolds(payoutHolds);
    }

    /**
     * 交易节点时限（V183）：兜底放款等待与仲裁举证窗，三处共用同一个服务实例——
     * 写入路径按租户精判、扫描路径按租户算到期时刻。
     */
    public void setTradeNodeSettings(SecondhandTradeNodeSettingsService nodeSettings) {
        orderWrites.setTradeNodeSettings(nodeSettings);
        arbitrationWrites.setTradeNodeSettings(nodeSettings);
        readService.setTradeNodeSettings(nodeSettings);
    }

    /** 跑腿取货判据（未收货取消窗口）转发；缺省不接线 = 严格 NOT_SHIPPED。 */
    public void setErrandPickup(com.feige.v2.commerce.port.SecondhandErrandPickupPort port) {
        orderWrites.setErrandPickup(port);
    }

    public void setErrandAdvances(com.feige.v2.commerce.port.ErrandAdvancePort advances) {
        orderWrites.setErrandAdvances(advances);
    }

    public void setErrandInvalidation(com.feige.v2.commerce.port.ErrandSourceInvalidationPort port) {
        orderWrites.setErrandInvalidation(port);
    }

    /**
     * 信用分服务后置接线（P1-S8）：compose 里 credit 晚于 trades 构造，用 setter 补线，
     * 让仲裁裁决同事务落败诉扣分（{@code onArbitrationLoss} 从死代码变成生效规则）。
     */
    public void setCreditService(SecondhandCreditApplicationService credits) {
        arbitrationWrites.setCredits(credits);
    }

    /** 二手下单总开关（forum_setting commerce.secondhandOrderEnabled）：缺省=允许（既有单测行为不变）。 */
    private java.util.function.BooleanSupplier orderEnabled = () -> true;

    /** 二手下单总开关注入（2026-10-28 backlog）：热读 forum_setting。false 时 placeOrder 如实拒绝。 */
    public void setOrderEnabled(java.util.function.BooleanSupplier orderEnabled) {
        this.orderEnabled = java.util.Objects.requireNonNull(orderEnabled, "orderEnabled");
    }

    /**
     * 交易时限热供值（2026-11-10）：只影响 SHIPMENT_OVERDUE 与 AUTO_CONFIRM 两类扫描。
     * 装配层把 {@code TradeDeadlinePolicy} 接进来；不注入时沿用 {@code CommercePolicy} 静态窗口。
     */
    public void setTradeDeadlines(com.feige.v2.commerce.domain.support.TradeDeadlineSource deadlines) {
        readService.setTradeDeadlines(deadlines);
    }

    public TradeApplicationService(SecondhandOrderRepository orders,
                                   ReservationRepository reservations,
                                   SettlementCommandPort settlements,
                                   PaymentQueryPort payments,
                                   NotificationPort notifications,
                                   IdempotentCommandRepository idempotency,
                                   DomainEventPublisher events,
                                   AuditTrailPort audit,
                                   OrderNumberGenerator identifiers,
                                   TimeProvider time,
                                   CommercePolicy policy,
                                   UnitOfWork unitOfWork) {
        this(orders, reservations, settlements, payments, notifications, idempotency, events, audit, identifiers,
                time, policy, unitOfWork,
                (accountId, tenantId) -> new StudentVerificationSnapshotPort.Snapshot(
                        com.feige.v2.contracts.access.VerificationStatus.VERIFIED, tenantId, true),
                null, null, null, null);
    }

    public TradeApplicationService(SecondhandOrderRepository orders,
                                   ReservationRepository reservations,
                                   SettlementCommandPort settlements,
                                   PaymentQueryPort payments,
                                   NotificationPort notifications,
                                   IdempotentCommandRepository idempotency,
                                   DomainEventPublisher events,
                                   AuditTrailPort audit,
                                   OrderNumberGenerator identifiers,
                                   TimeProvider time,
                                   CommercePolicy policy,
                                   UnitOfWork unitOfWork,
                                   StudentVerificationSnapshotPort verifications) {
        this(orders, reservations, settlements, payments, notifications, idempotency, events, audit, identifiers,
                time, policy, unitOfWork, verifications, null, null, null, null);
    }

    public TradeApplicationService(SecondhandOrderRepository orders,
                                   ReservationRepository reservations,
                                   SettlementCommandPort settlements,
                                   PaymentQueryPort payments,
                                   NotificationPort notifications,
                                   IdempotentCommandRepository idempotency,
                                   DomainEventPublisher events,
                                   AuditTrailPort audit,
                                   OrderNumberGenerator identifiers,
                                   TimeProvider time,
                                   CommercePolicy policy,
                                   UnitOfWork unitOfWork,
                                   StudentVerificationSnapshotPort verifications,
                                   SecondhandGlobalSettingRepository secondhandSettings,
                                   SecondhandMembershipEntitlementRepository memberships,
                                   SecondhandFeeSnapshotRepository feeSnapshots) {
        this(orders, reservations, settlements, payments, notifications, idempotency, events, audit, identifiers,
                time, policy, unitOfWork, verifications, secondhandSettings, memberships, feeSnapshots, null);
    }

    public TradeApplicationService(SecondhandOrderRepository orders,
                                   ReservationRepository reservations,
                                   SettlementCommandPort settlements,
                                   PaymentQueryPort payments,
                                   NotificationPort notifications,
                                   IdempotentCommandRepository idempotency,
                                   DomainEventPublisher events,
                                   AuditTrailPort audit,
                                   OrderNumberGenerator identifiers,
                                   TimeProvider time,
                                   CommercePolicy policy,
                                   UnitOfWork unitOfWork,
                                   StudentVerificationSnapshotPort verifications,
                                   SecondhandGlobalSettingRepository secondhandSettings,
                                   SecondhandMembershipEntitlementRepository memberships,
                                   SecondhandFeeSnapshotRepository feeSnapshots,
                                   SecondhandListingRepository listings) {
        Objects.requireNonNull(orders, "orders");
        Objects.requireNonNull(reservations, "reservations");
        Objects.requireNonNull(settlements, "settlements");
        Objects.requireNonNull(payments, "payments");
        Objects.requireNonNull(notifications, "notifications");
        Objects.requireNonNull(idempotency, "idempotency");
        Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        Objects.requireNonNull(identifiers, "identifiers");
        Objects.requireNonNull(time, "time");
        Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        Objects.requireNonNull(verifications, "verifications");
        if ((secondhandSettings == null) != (memberships == null)
                || (memberships == null) != (feeSnapshots == null)) {
            throw new IllegalArgumentException("二手设置、会员与费率快照三项必须同时提供或同时缺省");
        }
        this.orderWrites = new SecondhandOrderService(orders, reservations, settlements, payments, notifications,
                idempotency, events, audit, identifiers, time, policy, verifications, secondhandSettings,
                memberships, feeSnapshots, listings);
        this.arbitrationWrites = new SecondhandArbitrationService(orderWrites, identifiers, time, policy);
        this.readService = new SecondhandListingReadService(orders, policy, time);
    }

    // ------------------------------------------------------------------ 写路径：下单与支付

    public SecondhandOrder placeOrder(PlaceSecondhandOrder command, ActiveTenant actor, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        actor.requireSameTenant(command.tenantId());
        Invariant.check(actor.role().administrative() || actor.actorId().equals(command.buyerId()),
                ErrorCode.ACCESS_DENIED, "只能以本人身份下单");
        Invariant.check(command.quantity() > 0, ErrorCode.VALIDATION_FAILED, "购买数量必须为正");
        Invariant.check(command.price() != null && !command.price().isNegative(),
                ErrorCode.VALIDATION_FAILED, "下单金额非法");
        // 二手下单总开关（commerce.secondhandOrderEnabled）：0=关闭下单。在买家认证/占库存/落订单事务之前
        // 如实抛 CONFLICT，绝不占库存没单。默认 true=行为不变。
        if (!orderEnabled.getAsBoolean()) {
            throw ErrorCode.CONFLICT.of("二手下单当前关闭，请稍后再试");
        }
        orderWrites.requireCertifiedBuyer(actor);

        return unitOfWork.inTransaction(() -> orderWrites.placeOrderInTx(command, actor, idempotencyKey));
    }

    /**
     * 消费支付到账事件（{@code PAYMENT_SUCCEEDED} 语义，由调用方投递）。
     * 先以 {@code messageId} 抢 Inbox，再回查支付上下文核对金额与账户，两者一致才推进状态机。
     */
    public SecondhandOrder consumePaymentSucceeded(PaymentSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        Invariant.requireText(notice.messageId(), ErrorCode.VALIDATION_FAILED, "支付事件缺少 messageId");
        SecondhandOrder order = orderWrites.load(notice.tenantId(), notice.orderId());
        // fundsArrived 而不是 capturesFunds：退款在途的订单钱已经记过一次账，
        // 重投的通知必须按重放返回，否则它会把在履约的订单当成"未付款首投"处理。
        if (order.paymentState().fundsArrived()) {
            return order;
        }
        if (order.terminal()) {
            // 订单已终态而钱到账（超时关闭后旧支付页又付了一次）：这笔钱此刻挂在担保持有账户里，
            // 而没有任何订单状态指向它。按"无事发生"返回就等于让它在对账里凭空消失——
            // 至少落一条可查询的事实，退款要走工单，不由消费回调私自发起。
            return unitOfWork.inTransaction(() -> orderWrites.recordOrphanedPayment(notice, order));
        }
        return unitOfWork.inTransaction(() -> orderWrites.consumePaymentSucceededInTx(notice));
    }

    // ------------------------------------------------------------------ 写路径：履约

    public SecondhandOrder ship(ShipOrder command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.shipInTx(command, actor));
    }

    /** 买家确认收货；管理员强制确认走同一入口，但必须带审批引用。 */
    public SecondhandOrder confirmReceipt(ConfirmReceipt command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.confirmReceiptInTx(command, actor));
    }

    public SecondhandOrder returnGoods(ReturnGoods command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.returnGoodsInTx(command, actor));
    }

    // ------------------------------------------------------------------ 写路径：退款

    public SecondhandOrder requestRefund(RequestRefund command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.requestRefundInTx(command, actor));
    }

    /**
     * 退款审核通过后立刻投递退款命令。资金上下文以 {@code <orderId>:ESCROW_REFUND:<ticketId>}
     * 唯一键去重，因此重复审核最多产生同一条命令，不会退两次钱。
     */
    public SettlementSubmission approveRefund(ApproveRefund command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.approveRefundInTx(command, actor));
    }

    /** 退款到账回执：此刻才把订单落到部分/全额退款，并广播终态。 */
    /** 退款被拒回执（V177）：V179 起只发失败通知，不再记欠款；V181 起准备金也已拆除。 */
    public SecondhandOrder refundRejected(RefundRejection rejection) {
        Objects.requireNonNull(rejection, "rejection");
        Invariant.requireNonNull(rejection.amount(), ErrorCode.VALIDATION_FAILED, "退款被拒回执缺少金额");
        return unitOfWork.inTransaction(() -> orderWrites.refundRejectedInTx(rejection));
    }

    public SecondhandOrder confirmRefund(RefundReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        Invariant.requireText(receipt.messageId(), ErrorCode.VALIDATION_FAILED, "退款回执缺少 messageId");
        return unitOfWork.inTransaction(() -> orderWrites.confirmRefundInTx(receipt));
    }

    // ------------------------------------------------------------------ 写路径：仲裁

    public SecondhandOrder fileArbitration(FileArbitration command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> arbitrationWrites.fileArbitrationInTx(command, actor));
    }

    public SecondhandOrder submitArbitrationEvidence(SubmitArbitrationEvidence command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> arbitrationWrites.submitArbitrationEvidenceInTx(command, actor));
    }

    public SecondhandOrder ruleArbitration(RuleArbitration command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "仲裁裁决需要管理员身份");
        return unitOfWork.inTransaction(() -> arbitrationWrites.ruleArbitrationInTx(command, actor));
    }

    /** 执行裁决：退款类裁决同时投递退款命令；继续履行/放款/驳回类裁决不产生退款命令。 */
    public Optional<SettlementSubmission> executeArbitration(ExecuteArbitration command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "执行仲裁裁决需要管理员身份");
        return unitOfWork.inTransaction(() -> arbitrationWrites.executeArbitrationInTx(command, actor));
    }

    // ------------------------------------------------------------------ 写路径：放款与结算回执

    /**
     * 申请担保放款并生成 {@code SettlementCommand}。已放款成功时抛
     * {@link ErrorCode#SETTLEMENT_ALREADY_DONE}，重复调用只会重投同一幂等键。
     */
    public SettlementSubmission releaseEscrow(ReleaseEscrow command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        SecondhandOrder order = orderWrites.load(command.tenantId(), command.orderId());
        return unitOfWork.inTransaction(() ->
                orderWrites.release(order, orderWrites.supervisionFor(actor, "申请担保放款", command.approvalRef()),
                        command.traceId()).submission());
    }

    /** 资金上下文的结算回执；失败会把订单退回可重试态，不留"申请中"僵尸记录。 */
    public SecondhandOrder recordSettlementResult(SettlementReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        return unitOfWork.inTransaction(() -> orderWrites.recordSettlementResultInTx(receipt));
    }

    // ------------------------------------------------------------------ 写路径：取消 / 关闭 / 改价

    public SecondhandOrder cancel(CancelOrder command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.cancelInTx(command, actor));
    }

    public SecondhandOrder close(CloseOrder command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.closeInTx(command, actor));
    }

    /** 卖家降价：改价事实单独产出，供降价提醒与后续争议追溯。 */
    public RepriceResult reprice(Reprice command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> orderWrites.repriceInTx(command, actor));
    }

    // ------------------------------------------------------------------ 超时扫描与处理

    /** 只返回待处理游标，不自己起线程；调度器逐条回调 {@link #applyTimeout}。 */
    public CursorPage<TimeoutTask> dueTimeouts(TimeoutKind kind, ScanQuery query) {
        return readService.dueTimeouts(kind, query);
    }

    /** 订单详情倒计时用：与 {@code dueTimeouts(AUTO_CONFIRM)} 同一口径，设置 0 返回 empty。 */
    public Optional<Instant> autoConfirmDeadline(SecondhandOrder order) {
        return readService.autoConfirmDeadline(order);
    }

    /** 买方付款截止（V184）：与 {@code dueTimeouts(PAYMENT_TIMEOUT)} 同一口径，配置成不自动关单时为空。 */
    public Optional<Instant> paymentDeadline(SecondhandOrder order) {
        return readService.paymentDeadline(order);
    }

    /** 卖家发货截止：与 {@code dueTimeouts(SHIPMENT_OVERDUE)} 同一口径，配置成 0 时为空。 */
    public Optional<Instant> shipmentDeadline(SecondhandOrder order) {
        return readService.shipmentDeadline(order);
    }

    /** 兜底放款截止（V183）：与 {@code applyTimeout(AUTO_RELEASE)} 同一口径，钱已放/退款在途时为空。 */
    public Optional<Instant> autoReleaseDeadline(SecondhandOrder order) {
        return readService.autoReleaseDeadline(order);
    }

    /** 退款协商截止（V187）：与 {@code dueTimeouts(REFUND_AUTO_APPROVAL)} 同一口径，窗口关闭时为空。 */
    public Optional<Instant> refundDecisionDeadline(SecondhandOrder order) {
        return readService.refundDecisionDeadline(order);
    }

    /** 评价截止（2026-11-14）：与评价端点同一口径；0=不设限或未完结点为空（客户端据此不显示截止）。 */
    public Optional<Instant> ratingDeadline(SecondhandOrder order) {
        return readService.ratingDeadline(order);
    }

    /** 单个超时任务的处理入口；条件已不满足（被人工推进）时返回空，调度器据此跳过。 */
    public Optional<SecondhandOrder> applyTimeout(TimeoutTask task, String traceId) {
        Objects.requireNonNull(task, "task");
        return unitOfWork.inTransaction(() -> orderWrites.applyTimeoutInTx(task, traceId));
    }

    // ------------------------------------------------------------------ 只读用例

    /**
     * {@code GET /secondhand/orders}：我买到的 / 我卖出的。
     *
     * <p>租户取自服务端签发的 {@link ActiveTenant}，当事人取自 {@link ActiveTenant#actorId()}——
     * 两个条件都不可由请求体覆盖；请求体式的 {@code sellerId} 一律不参与判定。
     */
    public CursorPage<SecondhandOrder> listMine(ActiveTenant actor, ListOrders query) {
        return readService.listMine(actor, query);
    }

    /**
     * {@code GET /secondhand/orders/{id}}：只读自己参与的订单。
     *
     * <p>三段语义各有其因：
     * <ul>
     *   <li>不存在、或属于别的学校 → {@code RESOURCE_NOT_FOUND}。跨校不能用 403，否则单号本身
     *       就成了"这单在另一所学校存在"的判据；</li>
     *   <li>同校但既非买家也非卖家 → {@code ACCESS_DENIED}（契约在这里给的是 403）；</li>
     *   <li>管理员可读，用于客诉与仲裁处置，读取本身不产生任何状态迁移。</li>
     * </ul>
     */
    public SecondhandOrder findForActor(ActiveTenant actor, PublicId orderId) {
        return readService.findForActor(actor, orderId);
    }

    /**
     * 管理端订单时间线（{@code GET /admin/orders/{id}} 的第二段）：先走与详情相同的当事人/管理员
     * 读权限，再按订单号取 {@code trade_order_move} 的迁移历史。非管理员只能看到自己参与的订单。
     */
    public java.util.List<StateMove> orderTimeline(ActiveTenant actor, PublicId orderId) {
        SecondhandOrder order = readService.findForActor(actor, orderId);
        return audit.history(order.tenantId(), order.orderId());
    }

    /**
     * 卖家同意买家退款：只允许该单卖家本人；工单号/主张金额取聚合里的待审批事实，
     * 不接受客户端自报金额。审批后仍由资金回执决定是否真正退款（与管理员通道同一出口）。
     */
    public SettlementSubmission approveSellerRefund(ActiveTenant actor, PublicId orderId, String reason,
                                                    String traceId) {
        SecondhandOrder order = readService.findForActor(actor, orderId);
        if (!order.sellerId().equals(actor.actorId())) {
            throw com.feige.v2.kernel.error.ErrorCode.ACCESS_DENIED.of("只有该订单卖家可以审批退款");
        }
        Money amount = order.pendingRefundAmount();
        if (amount == null) {
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("当前没有待审批的退款申请");
        }
        // 买家申请时只冻结主张金额、不落工单（工单由服务端在审批时现造）；已审批的重试沿用
        // 聚合里登记的在途工单，保证同一笔退款不会因重试换号而出账两次。
        PublicId ticket = order.pendingRefundTicket() != null
                ? order.pendingRefundTicket() : PublicId.random();
        return approveRefund(new ApproveRefund(actor.tenantId(), orderId, ticket, amount, null,
                reason == null || reason.isBlank() ? "卖家同意退款" : reason, traceId), actor);
    }

    /** 订单费用快照（下单时冻结；无快照返回 empty，供用户订单视图展示明细）。 */
    public java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> feeSnapshot(
            long tenantId, PublicId orderId) {
        return orderWrites.feeSnapshot(tenantId, orderId);
    }

    /**
     * 卖家拒绝退款申请：订单回到"已付款待发货"，理由随单回显给买家。
     *
     * <p>只有卖家本人（或管理员）能调用；拒绝落库与审计同事务，超时自动审批随后不会再看到这条申请。
     * 退款命令已投出（审批后待回执）或申请已由仲裁接管时，领域层一律 409——
     * 这两个时刻钱/裁决已不由单方意见决定。
     */
    public SecondhandOrder rejectSellerRefund(ActiveTenant actor, PublicId orderId, String reason, String traceId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        return unitOfWork.inTransaction(() -> orderWrites.rejectRefundInTx(
                new RejectRefund(actor.tenantId(), orderId, reason, traceId), actor));
    }

    /** 买家撤销退款申请：与卖家拒绝同一条回到 PAID 的迁移；已投出退款命令后不可撤销。 */
    public SecondhandOrder withdrawRefund(ActiveTenant actor, PublicId orderId, String traceId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        return unitOfWork.inTransaction(() -> orderWrites.withdrawRefundInTx(
                new WithdrawRefund(actor.tenantId(), orderId, traceId), actor));
    }

    /** 订单列表查询：角色视角 + 可选派生状态过滤 + 游标 + 页大小（state=null = 全部）。 */
    public record ListOrders(SecondhandOrderRepository.PartyRole role, SecondhandOrderRepository.ListState state,
                             String cursor, int limit) {

        private static final int MAX_PUBLIC_PAGE_SIZE = 100;

        public ListOrders {
            Objects.requireNonNull(role, "role");
            if (limit < 1 || limit > MAX_PUBLIC_PAGE_SIZE) {
                throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PUBLIC_PAGE_SIZE + "，收到 " + limit);
            }
        }
    }
}
