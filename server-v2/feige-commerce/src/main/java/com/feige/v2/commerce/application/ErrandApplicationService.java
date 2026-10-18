package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderServiceDay;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandDisputeRepository;
import com.feige.v2.commerce.port.ErrandLocationRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandPhoneWindowRepository;
import com.feige.v2.commerce.port.ErrandReceiptCodeRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 跑腿应用服务（V4）：接单（定位同意门槛）→ 证据化取货/送达 → 收货码/自动完结/管理员三种完成 →
 * 异议与售后 → 结算命令投递。
 *
 * <p>骑手收益的资金出口只有一个——{@link SettlementCommandPort}。三种完成方式都固化收益金额并
 * 投递同一条幂等键命令（{@code <orderId>:RIDER_EARNING}），重复完成、补偿重放、管理员重复操作
 * 最多产生同一条命令。完成事实（{@code errand_completion_fact}）在同一事务内写入且不可改写。
 *
 * <p>接单是并发最密集的动作：先复核骑手资质凭证与定位同意+首点，再由条件更新决定唯一胜出者。
 */
public class ErrandApplicationService {

    static final String ACTION_PLACE = "errand.place";
    static final String ACTION_PAYMENT = "errand.payment-consumed";
    static final String ACTION_ACCEPT = "errand.accept";
    /** 骑手放弃接单（P2-31）：订单退回接单广场的审计动作名。 */
    static final String ACTION_RELEASED = "errand.released";
    static final String ACTION_PICKED_UP = "errand.picked-up";
    static final String ACTION_DELIVERED = "errand.delivered";
    static final String ACTION_COMPLETE = "errand.complete";
    static final String ACTION_SETTLEMENT_SUBMIT = "errand.settlement-submit";
    static final String ACTION_SETTLEMENT_RECEIPT = "errand.settlement-receipt";
    static final String ACTION_DEBIT = "errand.rider-debit";
    /** 退款/扣回命令被资金上下文拒绝（P1-5 方向 1）：订单级留痕，此前 {@code ESCROW_REFUND} 被拒一个字都不留。 */
    static final String ACTION_REFUND_REJECTED = "errand.refund-rejected";
    /**
     * 同上，但**已超出重投窗口**（P1-5 方向 3，消费 {@code settlementRetryWindow}）。
     *
     * <p>与 {@link #ACTION_REFUND_REJECTED} 分开记码而不是加一列：审计是"每次真实发生的事件"的记录，
     * 被拒本身每次都是真事件，重投窗口只是给这条事件加一个"已经很久了"的判词。
     * 分开记码让运维能用一次审计查询数出"超窗被拒"的量，同时**不改变重投行为**（见 {@code submit}）。
     */
    static final String ACTION_REFUND_REJECTED_OVER_WINDOW = "errand.refund-rejected-over-window";
    static final String ACTION_CANCEL = "errand.cancel";
    static final String ACTION_EXPIRE = "errand.expire";
    static final String ACTION_REFUND_APPROVE = "errand.refund-approve";
    static final String ACTION_REFUND_RECEIPT = "errand.refund-receipt";
    static final String ACTION_ESCROW_RELEASE = "errand.escrow-release";
    static final String ACTION_DISPUTE_OPEN = "errand.dispute-open";
    static final String ACTION_DISPUTE_RESOLVE = "errand.dispute-resolve";
    static final String ACTION_ADMIN_COMPLETE = "errand.admin-complete";
    static final String ACTION_AUTO_COMPLETE = "errand.auto-complete";
    static final String ACTION_RISK_MARK = "errand.risk-mark";

    /** 争议明细的 kind 词表（与 {@code errand_dispute.kind} 列同源）。 */
    static final String DISPUTE_KIND_AWAITING_CONFIRMATION = "AWAITING_CONFIRMATION";
    static final String DISPUTE_KIND_POST_SALE = "POST_SALE";

    private static final int MAX_SCAN_LIMIT = 200;

    private final ErrandOrderRepository orders;
    private final SettlementCommandPort settlements;
    private final PaymentQueryPort payments;
    private final RiderEligibilityPort riderEligibility;
    private final NotificationPort notifications;
    private final IdempotentCommandRepository idempotency;
    private final DomainEventPublisher events;
    private final AuditTrailPort audit;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final CommercePolicy policy;
    private final UnitOfWork unitOfWork;
    private final ErrandEvidenceService evidenceService;
    private final ErrandLocationService locationService;
    private final ErrandReceiptCodeService receiptCodes;
    private final ErrandDisputeRepository disputes;
    private final ErrandPhoneWindowRepository phoneWindows;
    private final RiderProfileRepository riderProfiles;

    /**
     * 校园服务区域闸（6.1），<b>可空后置注入</b>：{@code null} = 不限制（测试台与存量装配的
     * 向后兼容口径——构造器签名不动，未配置区域闸的调用点行为不变）。生产装配
     * （V2CommerceConfiguration）在 compose 之后必须注入；一旦注入，接单时段判定即生效，
     * 没有区域配置的校园仍然放行（判据在 {@link ErrandCampusZoneService#assertServiceableAt}）。
     */
    private volatile ErrandCampusZoneService campusZones;

    @SuppressWarnings("parameter-number")
    public ErrandApplicationService(ErrandOrderRepository orders,
                                    SettlementCommandPort settlements,
                                    PaymentQueryPort payments,
                                    RiderEligibilityPort riderEligibility,
                                    NotificationPort notifications,
                                    IdempotentCommandRepository idempotency,
                                    DomainEventPublisher events,
                                    AuditTrailPort audit,
                                    OrderNumberGenerator identifiers,
                                    TimeProvider time,
                                    CommercePolicy policy,
                                    UnitOfWork unitOfWork,
                                    ErrandEvidenceService evidenceService,
                                    ErrandLocationService locationService,
                                    ErrandReceiptCodeService receiptCodes,
                                    ErrandDisputeRepository disputes,
                                    ErrandPhoneWindowRepository phoneWindows,
                                    RiderProfileRepository riderProfiles) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.riderEligibility = Objects.requireNonNull(riderEligibility, "riderEligibility");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.evidenceService = Objects.requireNonNull(evidenceService, "evidenceService");
        this.locationService = Objects.requireNonNull(locationService, "locationService");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.disputes = Objects.requireNonNull(disputes, "disputes");
        this.phoneWindows = Objects.requireNonNull(phoneWindows, "phoneWindows");
        this.riderProfiles = Objects.requireNonNull(riderProfiles, "riderProfiles");
    }

    /**
     * 后置注入校园服务区域闸（6.1）：只允许装配根在 compose 之后调用一次；
     * 传 {@code null} 显式关闭（与未注入同义，测试台向后兼容）。
     */
    public void setCampusZoneService(ErrandCampusZoneService campusZoneService) {
        this.campusZones = campusZoneService;
    }

    /**
     * SLA 救援任务服务（P1-15），<b>可空后置注入</b>：{@code DELIVERY_TIMEOUT} 只能靠它把
     * "货在骑手手上、钱在担保户"的单交给人工。构造器签名不动，未注入的调用点（单测）行为不变。
     *
     * <p>与校园区域闸不同的是：区域闸未注入 = 不限制（合理缺省），而本依赖未注入 =
     * 该告警无处可去。所以 {@code DELIVERY_TIMEOUT} 分支在未注入时**抛错**而不是静默跳过——
     * 宁可让调度每轮打一条 ERROR（配置缺失本来就该吵），也不接受"看起来处理过了"。
     */
    private volatile ErrandSlaTaskService slaTasks;

    /** 后置注入 SLA 救援任务服务（P1-15）：装配根在 compose 之后调用一次。 */
    public void setSlaTaskService(ErrandSlaTaskService slaTaskService) {
        this.slaTasks = slaTaskService;
    }

    // 关键操作结果埋点（跑腿下单）：默认 noop，纯单测零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配根在 compose 之后调用一次。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    // ------------------------------------------------------------------ 命令入参

    public record PlaceErrandOrder(
            long tenantId,
            PublicId campusId,
            int requiredRiderTier,
            int distanceMeters,
            Instant serviceWindowStart,
            Instant serviceWindowEnd,
            String pickUpPoint,
            String deliverToPoint,
            String itemType,
            String itemDescription,
            Long itemValueMinor,
            Money fee,
            ErrandFulfillmentPolicy fulfillmentPolicy,
            String traceId) {

        public PlaceErrandOrder {
            fulfillmentPolicy = Objects.requireNonNull(fulfillmentPolicy,
                    "fulfillmentPolicy：开单必须冻结履约策略快照");
        }
    }

    public record PaymentSucceededNotice(long tenantId, PublicId orderId, PublicId paymentId, Money paidAmount,
                                         String messageId, String traceId) {
    }

    /**
     * 接单命令。当日已接单量<b>不进命令</b>：它由 {@link #acceptInTx} 在持骑手档案行锁的事务内
     * 现算（P2-37），杜绝"读在事务外、用在事务内"的 TOCTOU，也杜绝任何调用方自报计数。
     */
    public record AcceptErrand(long tenantId, PublicId orderId,
                               ErrandOrder.LocationConsent locationConsent, String traceId) {
    }

    public record RecordPickup(long tenantId, PublicId orderId, String evidenceReference, String note,
                               String traceId) {
    }

    /** 骑手放弃接单（P2-31）：只有接单骑手本人、只有 ACCEPTED 态；订单退回 PAID 池。 */
    public record ReleaseErrand(long tenantId, PublicId orderId, String reason, String traceId) {
    }

    public record RecordDelivery(long tenantId, PublicId orderId, String evidenceReference, String note,
                                 String traceId) {
    }

    public record CancelErrand(long tenantId, PublicId orderId, ErrandCloseKind closeKind, String approvalRef,
                               String reason, String traceId) {
    }

    public record DeclareRiderDefault(long tenantId, PublicId orderId, String approvalRef, String reason,
                                      String traceId) {
    }

    public record ApproveRefund(long tenantId, PublicId orderId, PublicId ticketId, Money amount, String approvalRef,
                                String reason, String traceId) {
    }

    /** 管理员对已完成订单强制放款骑手收益（跑腿侧的 FORCE_RELEASE_ESCROW 用例）。 */
    public record ReleaseEarning(long tenantId, PublicId orderId, String approvalRef, String reason,
                                 String traceId) {
    }

    public record RefundReceipt(long tenantId, PublicId orderId, PublicId ticketId, Money refundedAmount,
                                String messageId, String traceId) {
    }

    public record SettlementReceipt(long tenantId, PublicId orderId, String businessEventId, boolean success,
                                    String reason, String traceId) {
    }

    /** 收货码完成入口：{@link #finishReceiptCodeCompletion}（原码只在该方法的核验参数中出现）。 */
    public record CompleteByReceiptCode(long tenantId, PublicId orderId, String traceId) {
    }

    public record OpenDispute(long tenantId, PublicId orderId, String category, String description,
                              String traceId) {
    }

    public record ResolveDispute(long tenantId, PublicId orderId, boolean upholdUser, String resolutionNote,
                                 String approvalRef, String reason, String traceId) {
    }

    public record AdminComplete(long tenantId, PublicId orderId, boolean capabilityOk, String approvalRef,
                                String reason, String traceId) {
    }

    public record MarkRisk(long tenantId, PublicId orderId, ErrandRiskLevel risk, String approvalRef,
                           String reason, String traceId) {
    }

    public record ScanQuery(String cursor, int limit) {

        public ScanQuery {
            if (limit <= 0 || limit > MAX_SCAN_LIMIT) {
                throw ErrorCode.VALIDATION_FAILED.of("扫描批量必须落在 1~" + MAX_SCAN_LIMIT + " 之间: " + limit);
            }
        }
    }

    public enum TimeoutKind {
        /** 未付款超时过期。 */
        PAYMENT_TIMEOUT,
        /** 无人接单超时：过期并退款。 */
        ACCEPTANCE_TIMEOUT,
        /**
         * 接单后不取货超时（P1-15）：骑手已接单但超过取货窗口仍未取货 ⇒ 视同不履约，
         * 走与管理员判定完全相同的违约回退链（订单过期 + 发布者全额退款 + 骑手违约扣款 + 通知）。
         * 判据是"货从未离开过发布者"，所以自动全额退款是安全且无歧义的。
         */
        PICKUP_TIMEOUT,
        /**
         * 取货后不送达超时（P1-15）：货已在骑手手上，"自动退款"会与"其实已经送到"冲突，
         * 所以本条**不做任何资金动作**，只把订单升级成 CRITICAL 层人工救援任务并告警，
         * 由管理员在取消/违约回退/人工完结之间裁决。
         */
        DELIVERY_TIMEOUT,
        /** 送达后用户未确认：到期做自动完结资格评估（合格自动完结，否则写阻断原因）。 */
        CONFIRMATION_TIMEOUT,
        /**
         * 资金命令已生成但未落地：完成单的收益放款、以及中止单（{@code CANCELLED}）的在途退款，
         * 都按同一幂等键重投（P1-5）。
         *
         * <p>两条路共用这一条扫描，是因为它们面对的是同一个失败窗口：命令已经造好、订单事实已经落库，
         * 但"投递"这一步要么在事务提交与投递之间崩掉、要么被资金上下文拒绝（账户冻结等）。扫描按
         * 订单当下的事实分流（完成 → 放款，中止 → 退款），重投都用同一幂等键，队列判 DUPLICATE。
         * 回执一到（{@code SETTLED} / {@code REFUNDED_*}），本条谓词自然不再命中。
         */
        SETTLEMENT_SUBMIT
    }

    public record TimeoutTask(PublicId orderId, long tenantId, TimeoutKind kind, Instant deadline) {
    }

    /** 完成动作的结果：推进后的订单与骑手收益命令投递结果（重放时也能拿到同一条命令）。 */
    public record CompletionResult(ErrandOrder order, SettlementSubmission submission) {
    }

    public record AcceptedPayload(PublicId orderId, PublicId riderId, PublicId publisherId, long tenantId) {
    }

    public record DeliveredPayload(PublicId orderId, PublicId riderId, String evidenceReference) {
    }

    public record SettlementDuePayload(PublicId orderId, PublicId riderId, long earningMinor) {
    }

    public record SettlementRequestedPayload(String businessEventId, String kind, PublicId orderId,
                                             long amountMinor) {
    }

    public record DisputePayload(PublicId orderId, PublicId openedBy, String category, boolean postSale) {
    }

    public record AutoCompletionBlockedPayload(PublicId orderId, String blockReason, String jobId) {
    }

    // ------------------------------------------------------------------ 下单与支付

    /**
     * 起送价（平台口径，¥2）：悬赏模式下发单人自主定价，低于起送价的悬赏不进接单广场——
     * 骑手搬送一趟的保底报酬。常数而非履约策略配置：起送价是全平台交易底线性事实，
     * 不随校园运营配置漂移；如需按校差异化再进 {@link ErrandFulfillmentPolicy}。
     */
    public static final long MIN_FEE_MINOR = 200;

    /**
     * 跑腿费上限（平台口径，¥100000 = 10_000_000 分，P2-15）。
     *
     * <p>悬赏买的是"一趟校园配送"，超过此额度不可能是真实业务。没有上限时，STUDENT 角色即可提交
     * {@code Long.MAX_VALUE}：下单成功，但完成时的 {@code CommercePolicy.netOf} 走
     * {@code Math.multiplyExact} 溢出抛 {@code ArithmeticException}（500），**该订单永远无法完成**，
     * 退款/扣款路径的 {@code Money.add} 同样可能溢出。契约 {@code feeAmountMinor.maximum} 与本值同数。
     */
    public static final long MAX_FEE_MINOR = 10_000_000L;

    public ErrandOrder placeOrder(PlaceErrandOrder command, ActiveTenant actor, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        try {
            actor.requireSameTenant(command.tenantId());
            Invariant.check(command.fee() != null && command.fee().isPositive(), ErrorCode.VALIDATION_FAILED,
                    "跑腿费必须为正");
            Invariant.check(command.fee().minor() >= MIN_FEE_MINOR, ErrorCode.VALIDATION_FAILED,
                    "跑腿费低于起送价 ¥" + MIN_FEE_MINOR / 100);
            Invariant.check(command.fee().minor() <= MAX_FEE_MINOR, ErrorCode.VALIDATION_FAILED,
                    "跑腿费超过上限 ¥" + MAX_FEE_MINOR / 100);

            ErrandOrder result = unitOfWork.inTransaction(() -> placeOrderInTx(command, actor, idempotencyKey));
            metrics.errandOrderCreate("success");
            return result;
        } catch (RuntimeException ex) {
            metrics.errandOrderCreate("failure");
            throw ex;
        }
    }

    /** 下单整链（幂等占有 + 订单 + 两次 CAS + 审计）一个工作单元。 */
    private ErrandOrder placeOrderInTx(PlaceErrandOrder command, ActiveTenant actor,
                                       IdempotencyKey idempotencyKey) {
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PLACE);
        Instant now = time.now();
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的下单仍在执行中，请稍后以同一键重试");
            return load(existing.get().tenantId(), existing.get().resultId());
        }
        PublicId orderId = identifiers.nextPublicId();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PLACE, orderId, now, null)),
                ErrorCode.CONFLICT, "下单请求正在处理中，请以同一幂等键重试");

        ErrandOrder created = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, command.tenantId(),
                identifiers.nextOrderNo(command.tenantId(), OrderNumberGenerator.Channel.ERRAND, now),
                actor.actorId(), command.campusId(), command.requiredRiderTier(), command.distanceMeters(),
                command.serviceWindowStart(), command.serviceWindowEnd(), command.pickUpPoint(),
                command.deliverToPoint(), command.itemType(), command.itemDescription(), command.itemValueMinor(),
                command.fee(), command.fulfillmentPolicy(), now));
        Supervision publisher = Supervision.byParty(actor.actorId(), actor.role(), "用户下单跑腿", now);
        if (!orders.insert(created)) {
            ErrandOrder concurrent = load(command.tenantId(), orderId);
            idempotency.complete(scopedKey, concurrent.orderId(), time.now());
            return concurrent;
        }
        audit.record(StateMove.of(ACTION_PLACE, created, created, publisher, command.traceId()));
        idempotency.complete(scopedKey, created.orderId(), time.now());
        return created;
    }

    public ErrandOrder consumePaymentSucceeded(PaymentSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        Invariant.requireText(notice.messageId(), ErrorCode.VALIDATION_FAILED, "支付事件缺少 messageId");
        ErrandOrder order = load(notice.tenantId(), notice.orderId());
        if (order.paymentState().capturesFunds() || order.terminal()) {
            return order;
        }
        return unitOfWork.inTransaction(() -> consumePaymentSucceededInTx(notice));
    }

    /** 支付事件消费整链一个工作单元。 */
    private ErrandOrder consumePaymentSucceededInTx(PaymentSucceededNotice notice) {
        ErrandOrder order = load(notice.tenantId(), notice.orderId());
        String scopedKey = ACTION_PAYMENT + ":" + notice.messageId();
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.EVENT_ALREADY_CONSUMED,
                    "同一支付事件正在被其他消费者处理");
            return load(order.tenantId(), order.orderId());
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, notice.paymentId(),
                        order.tenantId(), ACTION_PAYMENT, order.orderId(), time.now(), null)),
                ErrorCode.EVENT_ALREADY_CONSUMED, "支付事件正在被其他消费者处理");

        PaymentQueryPort.PaymentFacts facts = payments.findPayment(notice.paymentId())
                .orElseThrow(() -> ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER
                        .of("支付事实不存在: " + notice.paymentId()));
        Invariant.check(facts.tenantId() == order.tenantId(), ErrorCode.TENANT_MISMATCH, "支付事实与订单不属于同一学校");
        Invariant.check(facts.orderId().equals(order.orderId()), ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER,
                "支付事实所属订单与通知不一致");
        Invariant.check(facts.paidAmount().equals(notice.paidAmount()), ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH,
                "通知金额 " + notice.paidAmount() + " 与支付事实 " + facts.paidAmount() + " 不一致");

        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "payment.succeeded:" + notice.messageId(), notice.messageId(), time.now());
        ErrandOrder paid = order.confirmPayment(new ErrandOrder.PaymentConfirmation(facts.paymentId(),
                facts.paidAmount(), facts.payerAccountId(), facts.holdingAccountId(), facts.succeededAt()),
                channel, order.orderState(), order.version());
        commit(order, paid, ACTION_PAYMENT, channel, notice.traceId());
        idempotency.complete(scopedKey, paid.orderId(), time.now());
        notifyBroadcast(paid, "errand.order.paid");
        return paid;
    }

    // ------------------------------------------------------------------ 骑手履约

    /** 骑手抢单：资质复核 + 定位同意/首点门槛 + 条件更新，只有一名骑手能成功。 */
    public ErrandOrder accept(AcceptErrand command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> acceptInTx(command, actor));
    }

    /** 接单整链（资质复核 + 同意落库 + 条件更新 + 审计 + 事件 + 通知）一个工作单元。 */
    private ErrandOrder acceptInTx(AcceptErrand command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        // P2-37：按骑手串行。先锁该骑手的档案行（事务的第一条语句——InnoDB 的读视图在第一条
        // 【非锁定读】时才建立，先取锁保证其后的普通读看到竞争者已提交的接单事实）。
        // 不这样做时：同一骑手对两张不同订单并发接单会双双读到同一旧计数、双双通过配额判定、
        // 双双 CAS 成功（两笔落在不同订单行，谁都不冲突），"每日 N 单"的硬上限被整段绕过。
        riderEligibility.lockForAccept(actor.actorId());
        ErrandOrder order = load(command.tenantId(), command.orderId());
        if (order.riderId() != null) {
            throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已有骑手接单: " + order.orderId());
        }
        Instant now = time.now();
        // 校园服务区域闸（6.1）：接单时刻必须落在订单校园的任一开放时段内。
        // 未注入闸 = 不限制（测试台向后兼容）；注入后未配置区域的校园同样放行（向后兼容口径）。
        ErrandCampusZoneService zoneGate = this.campusZones;
        if (zoneGate != null) {
            zoneGate.assertServiceableAt(order.tenantId(), order.campusId(), now);
        }
        Invariant.check(!order.serviceWindowEnd().isBefore(now), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "服务时段已结束，不能再接单");
        // 当日接单量必须在本事务内、且在上述行锁之后统计：这是配额判定唯一的输入来源（P2-37）。
        RiderServiceDay day = RiderServiceDay.containing(now);
        int acceptedToday = orders.countAcceptedBetween(actor.tenantId(), actor.actorId(), day.from(), day.to());
        RiderEligibility eligibility = riderEligibility.evaluate(new RiderEligibilityPort.Request(
                actor.actorId(), order.orderId(), order.campusId(), order.tenantId(), order.requiredRiderTier(),
                order.distanceMeters(), order.serviceWindowStart(), order.serviceWindowEnd(), now,
                acceptedToday));
        // 接单时刻必须在资质凭证评估之后取证：凭证窗断言 paidAt ≤ evaluatedAt ≤ at——
        // 若先取 now 再评估，evaluatedAt 必然晚于 at，真实时钟下接单 100% 被拒（VC-157 实证）。
        Instant at = time.now();
        Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手接单", at);
        ErrandOrder accepted = order.accept(new ErrandOrder.RiderAcceptance(actor.actorId(), at), eligibility,
                command.locationConsent(), rider, order.orderState(), order.version());
        if (!orders.compareAndSet(accepted, ErrandOrderState.PAID, order.version())) {
            // CAS 失败：重新读取，若已被他人抢走就给出准确语义，否则按并发冲突让调用方重试。
            ErrandOrder current = load(order.tenantId(), order.orderId());
            if (current.riderId() != null) {
                throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已被其他骑手抢先接单");
            }
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("接单条件更新失败，请重试: " + current.orderState()
                    + "/v" + current.version());
        }
        // 定位同意 + 首点在同一事务落轨迹表——必须在 CAS 胜出之后：
        // 轨迹行 PK 是 order_id，先落库会让落败骑手的同意占住它，胜出骑手的同意反而被
        // "已存在"短路跳过，接单门槛的事实就记错了人。
        locationService.persistConsent(order.tenantId(), order.orderId(), actor.actorId(),
                command.locationConsent());
        audit.record(StateMove.of(ACTION_ACCEPT, order, accepted, rider, command.traceId()));
        publish(EventKind.ERRAND_ACCEPTED, accepted, command.traceId(),
                new AcceptedPayload(accepted.orderId(), accepted.riderId(), accepted.publisherId(),
                        accepted.tenantId()));
        notify(accepted.publisherId(), accepted, "errand.order.accepted");
        return accepted;
    }

    /**
     * 骑手放弃接单（P2-31）：订单退回接单广场，发布者不必重新下单与付款。
     *
     * <p>修的是"接错单没有出口"：此前 {@code ACCEPTED} 对骑手是单向的——不能取消、不能自查违约，
     * 订单被冻结在 {@code ACCEPTED}、骑手当日配额被永久吃掉，而四类超时谓词都不覆盖这个态。
     *
     * <p>本方法只做三件事，且都在同一个事务里：改写订单（退回 {@code PAID}、清 {@code rider_id}）、
     * 作废本单定位事实、留审计与告知。**不碰资金**——钱仍在担保户，发布者没被退款，订单继续有效，
     * 这正是"放回池子"与"取消+退款"的区别；要退款得走管理员的取消/违约回退通道。
     */
    public ErrandOrder releaseByRider(ReleaseErrand command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            String reason = command.reason() == null || command.reason().isBlank()
                    ? "骑手放弃接单" : "骑手放弃接单：" + command.reason().trim();
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), reason, time.now());
            ErrandOrder released = order.releaseByRider(rider, order.orderState(), order.version());
            commit(order, released, ACTION_RELEASED, rider, command.traceId());
            // 定位事实随放弃一起作废（删行，不是擦坐标）：persistConsent 以"这一单已有轨迹行"
            // 判定同意已登记，留着行会让下一位骑手的同意与首点被整段跳过，轨迹的 rider_id
            // 会继续挂在已经离开的骑手名下。
            locationService.discardForReleasedOrder(order.tenantId(), order.orderId());
            notify(released.publisherId(), released, "errand.order.released");
            return released;
        });
    }

    public ErrandOrder markPickedUp(RecordPickup command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Invariant.check(evidenceService.evaluate(command.tenantId(), command.orderId(),
                    ErrandEvidenceStage.PICKUP).transitionMayContinue(), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED,
                    "取货证据未满足订单快照策略，不能推进");
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手取货", time.now());
            ErrandOrder pickedUp = order.markPickedUp(new ErrandOrder.DeliveryProof(command.evidenceReference(),
                    command.note(), time.now()), rider, order.orderState(), order.version());
            commit(order, pickedUp, ACTION_PICKED_UP, rider, command.traceId());
            notify(order.publisherId(), pickedUp, "errand.order.picked-up");
            return pickedUp;
        });
    }

    public ErrandOrder markDelivered(RecordDelivery command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            var evaluation = evidenceService.evaluate(command.tenantId(), command.orderId(),
                    ErrandEvidenceStage.DELIVERY);
            Invariant.check(evaluation.transitionMayContinue(), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED,
                    "送达证据未满足订单快照策略（缺失 " + evaluation.missingCount() + " 张），不能送达");
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手送达", time.now());
            ErrandOrder delivered = order.markDelivered(new ErrandOrder.DeliveryProof(command.evidenceReference(),
                    command.note(), time.now()), rider, order.orderState(), order.version());
            commit(order, delivered, ACTION_DELIVERED, rider, command.traceId());
            // 送达即生成收货码（同事务）；实时定位采集停止（保留末点）；通知双方
            receiptCodes.generateFor(delivered);
            locationService.stopTracking(delivered.tenantId(), delivered.orderId());
            publish(EventKind.ERRAND_DELIVERED, delivered, command.traceId(),
                    new DeliveredPayload(delivered.orderId(), delivered.riderId(), command.evidenceReference()));
            notify(order.publisherId(), delivered, "errand.order.delivered");
            return delivered;
        });
    }

    // ------------------------------------------------------------------ 完成（三种方式，事实不可变）

    /**
     * 完成 + 结算的内部入口：完成迁移必须经由三种完成方式之一
     * （{@link #finishReceiptCodeCompletion} / {@link #adminComplete} / {@link #attemptAutoCompletion}），
     * 结算投递分两步，中间崩溃由 {@link TimeoutKind#SETTLEMENT_SUBMIT} 按同一幂等键重投。
     */
    private CompletionResult settleCompleted(ErrandOrder completed, Supervision supervision, String traceId) {
        publish(EventKind.ERRAND_SETTLEMENT_DUE, completed, traceId,
                new SettlementDuePayload(completed.orderId(), completed.riderId(),
                        completed.riderEarning().minor()));
        return new CompletionResult(completed, submitEarning(completed, supervision, traceId));
    }

    /**
     * 收货码完成的核心编排（command 携带原码仅供本方法核验）。
     *
     * <p>核验失败（错误码 / 锁定）也必须把计数与锁定<b>提交落库</b>：所以失败不在事务内就地抛异常
     * （那会连带回滚 {@code recordFailedAttempt}，使生产环境里"错满 N 次锁定"永不触发、4 位码可被
     * 枚举，P1-38），而是把核验结论带出事务、在事务提交之后再抛。成功路径仍是一个原子事务。
     */
    public CompletionResult finishReceiptCodeCompletion(long tenantId, PublicId orderId, String code,
                                                        ActiveTenant actor, IdempotencyKey idempotencyKey,
                                                        String traceId) {
        CodeAttemptOutcome outcome = unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(tenantId, orderId);
            requireSubmittingRider(order, actor);
            if (order.orderState().completed()) {
                Supervision replay = Supervision.byParty(actor.actorId(), actor.role(), "收货码完成重放", time.now());
                return CodeAttemptOutcome.completed(new CompletionResult(order,
                        submitEarning(order, replay, traceId)));
            }
            ErrandReceiptCodeService.Verification verification;
            try {
                verification = receiptCodes.verify(tenantId, orderId, code, actor.actorId(), idempotencyKey);
            } catch (V2Exception failure) {
                // A competing completion can commit between the initial load and receipt-code verification.
                // Treat that completed state as an idempotent replay instead of leaking a state-machine
                // denial from the verification sub-use-case.
                ErrandOrder current = load(tenantId, orderId);
                if (failure.errorCode() == ErrorCode.TRADE_STATE_TRANSITION_DENIED
                        && current.orderState().completed()) {
                    Supervision replay = Supervision.byParty(actor.actorId(), actor.role(), "收货码完成并发重放",
                            time.now());
                    return CodeAttemptOutcome.completed(new CompletionResult(current,
                            submitEarning(current, replay, traceId)));
                }
                throw failure;
            }
            if (verification.outcome() != ErrandReceiptCodeService.Verification.Outcome.VERIFIED) {
                // 不抛：让计数/锁定在本事务提交；拒绝在事务之外发出。
                return CodeAttemptOutcome.rejected(verification);
            }
            Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手收货码完成", time.now());
            ErrandOrder completed = order.completeByReceiptCode(rider, true, policy.riderEarning(order.fee()),
                    evidenceSummary(tenantId, orderId), order.orderState(), order.version());
            commit(order, completed, ACTION_COMPLETE, rider, traceId);
            onCompleted(completed, traceId);
            return CodeAttemptOutcome.completed(settleCompleted(completed, rider, traceId));
        });
        if (outcome.failure() != null) {
            ErrandReceiptCodeService.Verification failure = outcome.failure();
            throw failure.outcome() == ErrandReceiptCodeService.Verification.Outcome.LOCKED
                    ? ErrorCode.ERRAND_RECEIPT_CODE_LOCKED.of("收货码已锁定，请联系客服")
                    : ErrorCode.ERRAND_RECEIPT_CODE_INVALID.of("收货码不正确，剩余次数 "
                            + failure.remainingAttempts());
        }
        return outcome.completion();
    }

    /**
     * 收货码的提交人必须是订单当前骑手本人——与 {@code ErrandReceiptCodeService#verify}
     * 里那条判据逐字同源，在这里再判一次是因为<b>顺序</b>：
     *
     * <p>完成重放分支（订单已是终态时直接返回详情 + 重投收益命令）跑在核验之前，如果本校验排在
     * 它后面，同租户的任意已登录用户只要猜到订单 id，就能拿到这条订单的完整详情、并触发一次
     * 结算命令重投。收益命令本身按 {@code <orderId>:RIDER_EARNING} 幂等键去重，钱不会重复，
     * 但"越权读详情"与"越权触发资金投递"两件事都已经发生（ER-2）。
     */
    private static void requireSubmittingRider(ErrandOrder order, ActiveTenant actor) {
        Invariant.check(order.riderId() != null && order.riderId().equals(actor.actorId()),
                ErrorCode.ACCESS_DENIED, "只有接单骑手可以提交收货码");
    }

    /** 收货码核验结论的载体：失败也必须先提交计数，故不能就地抛异常（见 P1-38）。 */
    private record CodeAttemptOutcome(CompletionResult completion,
                                      ErrandReceiptCodeService.Verification failure) {

        static CodeAttemptOutcome completed(CompletionResult completion) {
            return new CodeAttemptOutcome(completion, null);
        }

        static CodeAttemptOutcome rejected(ErrandReceiptCodeService.Verification failure) {
            return new CodeAttemptOutcome(null, failure);
        }
    }

    /** 管理员人工完结（capability + 审批引用 + 原因强制）。 */
    public CompletionResult adminComplete(AdminComplete command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            if (order.orderState().completed()) {
                Supervision replay = supervisionFor(actor, reason(command.reason(), "管理员人工完结重放"),
                        command.approvalRef());
                return new CompletionResult(order, submitEarning(order, replay, command.traceId()));
            }
            Supervision admin = supervisionFor(actor, reason(command.reason(), "管理员人工完结"),
                    command.approvalRef());
            ErrandOrder completed = order.completeByAdmin(admin, command.capabilityOk(),
                    policy.riderEarning(order.fee()), evidenceSummary(command.tenantId(), command.orderId()),
                    order.orderState(), order.version());
            commit(order, completed, ACTION_ADMIN_COMPLETE, admin, command.traceId());
            onCompleted(completed, command.traceId());
            return settleCompleted(completed, admin, command.traceId());
        });
    }

    /**
     * 系统自动完结：到期扫描入口。资格在执行时按当前事实重估（不依赖创建时的缓存）；
     * 任一条件失败写明确阻断原因并进入救援队列，成功的写 {@code SYSTEM_AUTO_CONFIRM} 完成事实。
     */
    public Optional<ErrandOrder> attemptAutoCompletion(TimeoutTask task, String traceId) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(task.tenantId(), task.orderId());
            if (!order.orderState().awaitingConfirmation()) {
                return Optional.empty();
            }
            Instant now = time.now();
            boolean deadlineDue = order.autoCompleteDeadlineAt() != null
                    && !now.isBefore(order.autoCompleteDeadlineAt());
            var evidenceEvaluation = evidenceService.evaluate(order.tenantId(), order.orderId(),
                    ErrandEvidenceStage.PICKUP).transitionMayContinue()
                    && evidenceService.evaluate(order.tenantId(), order.orderId(),
                    ErrandEvidenceStage.DELIVERY).transitionMayContinue();
            boolean locationHealthy = locationHealthy(order);
            boolean disputeOpen = order.dispute().status().open();
            boolean refundInFlight = order.paymentState() == PaymentState.REFUND_REQUESTED;
            // 风险门槛走单一真源（P3-28）：MEDIUM 及以上阻断，除非快照带明确豁免；CRITICAL 即使豁免也不放行。
            boolean riskAllowsAutoCompletion =
                    !order.riskLevel().blocksAutoCompletion(order.policy().riskExempt());
            if (deadlineDue && evidenceEvaluation && locationHealthy && !disputeOpen && !refundInFlight
                    && riskAllowsAutoCompletion) {
                return Optional.of(autoComplete(order, traceId));
            }
            ErrandAutoCompletionBlockReason reason = evaluateBlockReason(deadlineDue, disputeOpen,
                    evidenceEvaluation, locationHealthy, refundInFlight, order);
            if (reason != ErrandAutoCompletionBlockReason.NONE
                    && reason != order.blockReason()) {
                Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                        "auto-complete blocked: " + reason.name(), task.kind().name() + ":" + order.orderId(),
                        now);
                ErrandOrder blocked = order.recordBlockReason(reason, system, order.orderState(), order.version());
                commit(order, blocked, ACTION_AUTO_COMPLETE, system, traceId);
                publish(EventKind.ERRAND_AUTO_COMPLETION_BLOCKED, blocked, traceId,
                        new AutoCompletionBlockedPayload(order.orderId(), reason.name(), null));
                notify(order.publisherId(), blocked, "errand.auto-completion.blocked");
                return Optional.of(blocked);
            }
            return Optional.empty();
        });
    }

    private ErrandOrder autoComplete(ErrandOrder order, String traceId) {
        String jobId = "auto-" + order.orderId().value();
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "自动完结：待确认到期且无阻断", jobId, time.now());
        ErrandOrder completed = order.completeBySystem(system, jobId,
                evidenceSummary(order.tenantId(), order.orderId()), policy.riderEarning(order.fee()),
                true, order.dispute().status().open(), true, locationHealthy(order),
                order.paymentState() == PaymentState.REFUND_REQUESTED, order.orderState(), order.version());
        commit(order, completed, ACTION_AUTO_COMPLETE, system, traceId);
        onCompleted(completed, traceId);
        // 与收货码/管理员完成同一条出口：立即投递收益命令（幂等键唯一），
        // 投递前崩溃由 SETTLEMENT_SUBMIT 超时按同一键重投，不会双入账。
        settleCompleted(completed, system, traceId);
        publish(EventKind.ERRAND_AUTO_COMPLETED, completed, traceId,
                new AutoCompletionBlockedPayload(completed.orderId(), "NONE", jobId));
        notify(order.publisherId(), completed, "errand.auto-completed");
        notify(completed.riderId(), completed, "errand.auto-completed");
        return completed;
    }

    private static ErrandAutoCompletionBlockReason evaluateBlockReason(boolean deadlineDue, boolean disputeOpen,
                                                                       boolean evidenceOk, boolean locationOk,
                                                                       boolean refundInFlight, ErrandOrder order) {
        if (!deadlineDue) {
            return ErrandAutoCompletionBlockReason.NONE;
        }
        if (disputeOpen) {
            return ErrandAutoCompletionBlockReason.USER_DISPUTE;
        }
        if (refundInFlight) {
            return ErrandAutoCompletionBlockReason.REFUND_PENDING;
        }
        if (!evidenceOk) {
            return ErrandAutoCompletionBlockReason.EVIDENCE_INCOMPLETE;
        }
        if (!locationOk) {
            return ErrandAutoCompletionBlockReason.LOCATION_ANOMALY;
        }
        // 与完结门槛同一判据（单一真源，P3-28）：此处能走到说明门槛已失败，故只可能是 HIGH_RISK 这一档；
        // 词表只有一个 HIGH_RISK，MEDIUM/HIGH/CRITICAL 三档在此共用同一标签（见报告 P3-28 二）。
        if (order.riskLevel().blocksAutoCompletion(order.policy().riskExempt())) {
            return ErrandAutoCompletionBlockReason.HIGH_RISK;
        }
        return ErrandAutoCompletionBlockReason.NONE;
    }

    private boolean locationHealthy(ErrandOrder order) {
        var summary = locationService.summary(order.tenantId(), order.orderId(), systemViewer(order.tenantId()));
        if (summary.status() == null) {
            return true;
        }
        return switch (ErrandLocationStatus.valueOf(summary.status())) {
            case ACTIVE, STOPPED, CONSENT_REQUIRED -> true;
            case STALE, JUMP_DETECTED, NETWORK_UNAVAILABLE -> false;
        };
    }

    private ActiveTenant systemViewer(long tenantId) {
        return new ActiveTenant(policy.systemOperatorId(), tenantId, tenantId,
                com.feige.v2.contracts.tenant.ActorRole.FINANCE_OPERATOR, 1L, java.util.Set.of());
    }

    private String evidenceSummary(long tenantId, PublicId orderId) {
        int pickup = evidenceService.evaluate(tenantId, orderId, ErrandEvidenceStage.PICKUP).acceptedCount();
        int delivery = evidenceService.evaluate(tenantId, orderId, ErrandEvidenceStage.DELIVERY).acceptedCount();
        return "pickup=" + pickup + ",delivery=" + delivery;
    }

    /** 完成后联动：手机号展示窗口落库（按快照分钟数）。 */
    private void onCompleted(ErrandOrder completed, String traceId) {
        ErrandFulfillmentPolicy snapshot = completed.policy();
        phoneWindows.upsert(new ErrandPhoneWindowRepository.Window(completed.orderId(), completed.tenantId(),
                "PARTICIPANTS", completed.completedAt(),
                completed.completedAt().plusSeconds(snapshot.phoneVisibleMinutes() * 60L), null, 1L));
    }

    // ------------------------------------------------------------------ 异议与售后

    /** 用户异议（待确认期）：打开即阻断自动完结；后台配置不能覆盖。 */
    public ErrandOrder openDispute(OpenDispute command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Supervision publisher = Supervision.byParty(actor.actorId(), actor.role(), "用户异议", time.now());
            ErrandOrder disputed = order.openDispute(command.category(), command.description(), publisher,
                    order.orderState(), order.version());
            commit(order, disputed, ACTION_DISPUTE_OPEN, publisher, command.traceId());
            disputes.insert(disputed.dispute(), order.orderId(), order.tenantId(), "AWAITING_CONFIRMATION");
            publish(EventKind.ERRAND_DISPUTE_OPENED, disputed, command.traceId(),
                    new DisputePayload(order.orderId(), actor.actorId(), command.category(), false));
            notify(order.riderId(), disputed, "errand.dispute.opened");
            return disputed;
        });
    }

    /** 售后期争议（完成后）：不改写完成事实。 */
    public ErrandOrder openPostCompletionDispute(OpenDispute command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Supervision publisher = Supervision.byParty(actor.actorId(), actor.role(), "售后争议", time.now());
            ErrandOrder disputed = order.openPostCompletionDispute(command.category(), command.description(),
                    publisher, order.orderState(), order.version());
            commit(order, disputed, ACTION_DISPUTE_OPEN, publisher, command.traceId());
            disputes.insert(disputed.dispute(), order.orderId(), order.tenantId(), "POST_SALE");
            publish(EventKind.ERRAND_DISPUTE_OPENED, disputed, command.traceId(),
                    new DisputePayload(order.orderId(), actor.actorId(), command.category(), true));
            return disputed;
        });
    }

    /**
     * 裁决待确认期异议：维持原判回到待确认（顺延自动完结窗口）；支持用户则终止订单并派生全额退款。
     *
     * <p>ER-1 收口：此前"支持用户"只改状态不退款，下一轮自动完结照样给骑手入账。现在支持用户
     * 会登记一张全额退款工单并立即投递 {@code ESCROW_REFUND}（与取消/违约回退同一条资金出口）。
     */
    public ErrandOrder resolveDispute(ResolveDispute command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Supervision admin = supervisionFor(actor, reason(command.reason(), "异议裁决"),
                    command.approvalRef());
            PublicId ticketId = refundTicketFor(command.upholdUser(), order);
            ErrandOrder resolved = order.resolveDispute(command.upholdUser(), command.resolutionNote(), ticketId,
                    admin, order.orderState(), order.version());
            commit(order, resolved, ACTION_DISPUTE_RESOLVE, admin, command.traceId());
            Invariant.check(disputes.update(resolved.dispute(), order.orderId(), order.tenantId(),
                            "AWAITING_CONFIRMATION", admin.operatorId()),
                    ErrorCode.CONFLICT, "争议已被并发裁决");
            submitRemainingRefund(resolved, admin, command.traceId());
            return resolved;
        });
    }

    /**
     * 裁决售后期争议：还原到原完成态（完成方式不可改写）；支持用户则派生全额退款（ER-3）。
     */
    public ErrandOrder resolvePostCompletionDispute(ResolveDispute command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Supervision admin = supervisionFor(actor, reason(command.reason(), "售后裁决"),
                    command.approvalRef());
            PublicId ticketId = refundTicketFor(command.upholdUser(), order);
            ErrandOrder restored = order.resolvePostCompletionDispute(command.upholdUser(),
                    command.resolutionNote(), ticketId, admin, order.orderState(), order.version());
            commit(order, restored, ACTION_DISPUTE_RESOLVE, admin, command.traceId());
            Invariant.check(disputes.update(restored.dispute(), order.orderId(), order.tenantId(),
                            "POST_SALE", admin.operatorId()),
                    ErrorCode.CONFLICT, "售后争议已被并发裁决");
            submitRemainingRefund(restored, admin, command.traceId());
            return restored;
        });
    }

    /**
     * 裁决/售后"支持用户"时的退款工单号：只有订单当前确实可退才登记，否则返回 null
     * （{@link #submitRemainingRefund} 会跳过）。未付款/已退清的订单没有退款要派生，
     * 聚合侧"支持用户必须带工单"的约束只在可退时成立。
     */
    private PublicId refundTicketFor(boolean upholdUser, ErrandOrder order) {
        return upholdUser && order.paymentState().refundable() ? identifiers.nextPublicId() : null;
    }

    /** 管理员登记风险等级（原因+审批走审计）；中高风险直接阻断自动完结。 */
    public ErrandOrder markRisk(MarkRisk command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Supervision admin = supervisionFor(actor, reason(command.reason(), "风险等级调整"),
                    command.approvalRef());
            ErrandOrder marked = order.markRisk(command.risk(), admin, order.orderState(), order.version());
            commit(order, marked, ACTION_RISK_MARK, admin, command.traceId());
            return marked;
        });
    }

    // ------------------------------------------------------------------ 结算

    public ErrandOrder recordSettlementResult(SettlementReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        return unitOfWork.inTransaction(() -> recordSettlementResultInTx(receipt));
    }

    private ErrandOrder recordSettlementResultInTx(SettlementReceipt receipt) {
        ErrandOrder order = load(receipt.tenantId(), receipt.orderId());
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                reason(receipt.reason(), "结算回执"), receipt.businessEventId(), time.now());
        ErrandOrder next = receipt.success()
                ? order.confirmSettlement(receipt.businessEventId(), channel, order.orderState(), order.version())
                : order.failSettlement(receipt.businessEventId(), channel, order.orderState(), order.version());
        commit(order, next, ACTION_SETTLEMENT_RECEIPT, channel, receipt.traceId());
        notify(next.riderId(), next, receipt.success() ? "errand.settlement.done" : "errand.settlement.failed");
        return next;
    }

    /**
     * 骑手收款方账户"缺才开"（P0-3）：收益入账与违约扣款落在同一个"待结算收益"账户上。
     *
     * <p>旧口径直接解析 USER_WALLET，而全仓没有任何生产代码给骑手开过户——纯骑手的第一笔
     * 完成必然 {@code RESOURCE_NOT_FOUND}，整个完成/违约回退事务回滚（订单永停、资金永停）。
     * 账户由 {@code uk_ledger_account(kind, owner_id, currency)} 保证唯一，重复调用幂等。
     */
    private PublicId riderSettlementAccount(ErrandOrder order) {
        return payments.ensureSettlementAccount(order.tenantId(), order.riderId(),
                PaymentQueryPort.SettlementPurpose.RIDER_EARNING, order.fee().currency());
    }

    /** 结算命令投递（幂等键 {@code <orderId>:RIDER_EARNING}）。资金上下文拒绝时立刻退回可重试态。 */
    private SettlementSubmission submitEarning(ErrandOrder order, Supervision supervision, String traceId) {
        revalidateRiderBeforeSettlement(order);
        PublicId riderAccount = riderSettlementAccount(order);
        SettlementCommand command = order.earningCommand(riderAccount, time.now(), traceId);
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(),
                    command.amount().minor()));
        } else if (outcome == SettlementCommandPort.Outcome.REJECTED) {
            ErrandOrder failed = order.failSettlement(command.businessEventId(), supervision, order.orderState(),
                    order.version());
            commit(order, failed, ACTION_SETTLEMENT_SUBMIT, supervision, traceId);
        }
        return new SettlementSubmission(command, outcome);
    }

    // ------------------------------------------------------------------ 取消 / 违约回退 / 退款

    public ErrandOrder cancel(CancelErrand command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> cancelInTx(command, actor));
    }

    /** 取消整链（状态 CAS + 退款命令投递）一个工作单元。 */
    private ErrandOrder cancelInTx(CancelErrand command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        ErrandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "取消跑腿订单"),
                command.approvalRef());
        ErrandOrder cancelled = order.cancel(command.closeKind(),
                order.abortsIntoRefund() ? identifiers.nextPublicId() : null,
                supervision, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, supervision, command.traceId());
        submitRemainingRefund(cancelled, supervision, command.traceId());
        return cancelled;
    }

    /** 骑手违约回退：订单过期、用户全额退款、对骑手投递 {@code RIDER_DEBIT}。 */
    public ErrandOrder declareRiderDefault(DeclareRiderDefault command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> declareRiderDefaultInTx(command, actor));
    }

    /** 违约回退整链（状态 CAS + 退款 + 骑手扣款命令 + 通知）一个工作单元。 */
    private ErrandOrder declareRiderDefaultInTx(DeclareRiderDefault command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return applyRiderDefault(command.tenantId(), command.orderId(),
                supervisionFor(actor, reason(command.reason(), "骑手违约回退"),
                        requireApproval(command.approvalRef())),
                command.traceId());
    }

    /**
     * 违约回退的载体（P1-15 抽出）：管理员判定与系统超时判定走**同一条链**，
     * 唯一差别是监督者（前者带审批引用，后者带超时任务身份）。
     *
     * <p>刻意不给系统侧复制一份实现：违约金比例、退款口径、扣款失败不回滚整链这些决定
     * 只允许有一个实现点，否则"超时自动违约"会慢慢长成与"人工判定违约"不同的第二套规则。
     */
    private ErrandOrder applyRiderDefault(long tenantId, PublicId orderId, Supervision supervision,
                                          String traceId) {
        ErrandOrder order = load(tenantId, orderId);
        Money penalty = policy.riderBreachPenalty(order.fee());
        ErrandOrder expired = order.declareRiderDefault(penalty,
                order.abortsIntoRefund() ? identifiers.nextPublicId() : null, supervision, order.orderState(),
                order.version());
        commit(order, expired, ACTION_EXPIRE, supervision, traceId);
        submitRemainingRefund(expired, supervision, traceId);
        if (penalty.isPositive()) {
            // 扣款从骑手的待结算收益账户走（缺才开）：从未入账的骑手会是空账户，
            // 由资金侧按余额不足拒绝并落审计，绝不把整个违约回退（含用户退款）一起回滚。
            submit(expired.debitCommand(riderSettlementAccount(expired),
                    time.now(), traceId), supervision, expired, traceId);
        }
        notify(expired.publisherId(), expired, "errand.rider.defaulted");
        return expired;
    }

    public SettlementSubmission approveRefund(ApproveRefund command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> approveRefundInTx(command, actor));
    }

    /**
     * 管理员强制放款（跑腿侧 {@code FORCE_RELEASE_ESCROW}）：对已完成订单按聚合固化的收益金额
     * 重投骑手收益结算命令，幂等键与正常完成同一条（{@code <orderId>:RIDER_EARNING}）。
     */
    public SettlementSubmission releaseEarning(ReleaseEarning command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            if (!order.orderState().completed()) {
                throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("跑腿订单未完成，没有可放款的担保收益: "
                        + order.orderState() + "（强制完成请使用管理员人工完结）");
            }
            Supervision supervision = supervisionFor(actor, reason(command.reason(), "跑腿担保放款"),
                    requireApproval(command.approvalRef()));
            SettlementSubmission submission = submitEarning(order, supervision, command.traceId());
            // 放款重放与 DUPLICATE 同样落审计事实：管理员确实按过这次按钮
            audit.record(StateMove.of(ACTION_ESCROW_RELEASE, order, order, supervision, command.traceId()));
            return submission;
        });
    }

    private SettlementSubmission approveRefundInTx(ApproveRefund command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        ErrandOrder order = load(command.tenantId(), command.orderId());
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "跑腿退款审核"),
                requireApproval(command.approvalRef()));
        ErrandOrder approved = order.approveRefund(new ErrandOrder.RefundTicket(command.ticketId(), command.amount(),
                reason(command.reason(), "跑腿退款审核")), supervision, order.orderState(), order.version());
        commit(order, approved, ACTION_REFUND_APPROVE, supervision, command.traceId());
        // 命令按聚合登记的工单取，而不是按调用方这次传进来的那个（P0-F）。
        return submit(approved.refundCommand(approved.pendingRefundTicket(), command.amount(), now,
                command.traceId()), supervision, approved, command.traceId());
    }

    public ErrandOrder confirmRefund(RefundReceipt receipt) {
        return unitOfWork.inTransaction(() -> confirmRefundInTx(receipt));
    }

    private ErrandOrder confirmRefundInTx(RefundReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        Invariant.requireText(receipt.messageId(), ErrorCode.VALIDATION_FAILED, "退款回执缺少 messageId");
        ErrandOrder order = load(receipt.tenantId(), receipt.orderId());
        if (order.paymentState() != PaymentState.REFUND_REQUESTED) {
            return order;
        }
        String scopedKey = ACTION_REFUND_RECEIPT + ":" + receipt.messageId();
        if (idempotency.lookup(scopedKey).isPresent()) {
            return order;
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey,
                        policy.systemOperatorId(), order.tenantId(), ACTION_REFUND_RECEIPT, order.orderId(),
                        time.now(), null)),
                ErrorCode.EVENT_ALREADY_CONSUMED, "退款回执正在被其他消费者处理");
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "refund.succeeded:" + receipt.messageId(), receipt.messageId(), time.now());
        ErrandOrder refunded = order.confirmRefund(new ErrandOrder.RefundTicket(receipt.ticketId(),
                receipt.refundedAmount(), "退款到账回执"), channel, order.orderState(), order.version());
        commit(order, refunded, ACTION_REFUND_RECEIPT, channel, receipt.traceId());
        idempotency.complete(scopedKey, refunded.orderId(), time.now());
        notify(refunded.publisherId(), refunded, "errand.refund.final");
        return refunded;
    }

    /**
     * 骑手以本人身份抢单。定位同意与首点由调用方（控制器）从请求绑定后传入；
     * 当日接单量由 {@link #acceptInTx} 在持锁事务内统计（P2-37），本方法不再预读。
     */
    public ErrandOrder acceptOwnOrder(PublicId orderId, ErrandOrder.LocationConsent consent, ActiveTenant actor,
                                      String traceId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(actor, "actor");
        return accept(new AcceptErrand(actor.tenantId(), orderId, consent, traceId), actor);
    }

    // ------------------------------------------------------------------ 只读用例

    /** 参与方读取单个订单（发布者/骑手本人；管理员也可读）。跨校/非参与方一律拒绝。 */
    public ErrandOrder findForParticipant(long tenantId, PublicId orderId, ActiveTenant viewer) {
        ErrandOrder order = load(tenantId, orderId);
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()));
        Invariant.check(participant || viewer.role().administrative(), ErrorCode.ACCESS_DENIED,
                "只有订单参与方可以读取该订单");
        return order;
    }

    // ------------------------------------------------------------------ 后台工作台（V4 读用例）

    /**
     * 后台跑腿订单筛选列表：租户谓词由仓储兑现（平台管理员也不跨校——本轮口径）；词表外的
     * 取值由交付层先拒，这里只透传。读用例不进事务。
     */
    public CursorPage<ErrandOrder> adminPage(long tenantId, AdminListFilter filter, String cursor, int limit) {
        Objects.requireNonNull(filter, "filter");
        return orders.findAdminPage(tenantId, filter.toPort(), cursor, ListErrands.pageSize(limit));
    }

    /**
     * 管理端用户行为时间线的跑腿面（契约 {@code adminUserTimeline}）：按当事人双视角
     * （发布者/骑手）原生读，游标与翻页收进仓储；limit 由调用方先行收口，读用例不进事务。
     */
    public CursorPage<ErrandOrder> adminUserTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        return orders.findAdminTimelinePage(tenantId, Objects.requireNonNull(userId, "userId"), cursor, limit);
    }

    /**
     * 管理端骑手列表（{@code GET /api/v2/admin/errand/riders}）：租户谓词与派生态过滤收进仓储，
     * keyset 游标由仓储翻译。展示半区（句柄/脱敏号/余额）由交付层按行组装——
     * 本用例只产出 commerce 域 own 的事实（骑手档案行）。查看单个用户的完整跑腿档案
     * （含计数与最近订单）仍走 {@link #userProfile}，那里才有查看即审计。
     */
    public CursorPage<RiderProfile> ridersForAdmin(long tenantId, RiderProfile.State state, String cursor, int limit) {
        return riderProfiles.findAdminPage(tenantId, state, time.now(), cursor, ListErrands.pageSize(limit));
    }

    /** 后台救援队列：本校被阻断自动完结的订单，按自动完结截止升序（NULL 最后）。 */
    public CursorPage<ErrandOrder> rescueQueue(long tenantId, String blockReason, String cursor, int limit) {
        return orders.findRescueQueue(tenantId, blockReason, cursor, ListErrands.pageSize(limit));
    }

    /** 后台单单详情的行事实：租户谓词下读取，不存在与别校的订单一律 RESOURCE_NOT_FOUND。 */
    public ErrandOrder orderForAdmin(long tenantId, PublicId orderId) {
        return load(tenantId, orderId);
    }

    /** 争议明细：两个 kind 里取存在的那个；无明细行回 empty（交付层按订单镜像 NONE 下发）。 */
    public Optional<AdminDisputeDetail> adminDispute(long tenantId, PublicId orderId) {
        return disputes.findDetail(tenantId, orderId, DISPUTE_KIND_AWAITING_CONFIRMATION)
                .or(() -> disputes.findDetail(tenantId, orderId, DISPUTE_KIND_POST_SALE))
                .map(detail -> new AdminDisputeDetail(detail.kind(), detail.dispute(), detail.resolvedBy()));
    }

    /** 手机号展示窗口事实（可见截止与隐藏原因），无窗口行回 empty。 */
    public Optional<PhoneWindowView> phoneWindow(long tenantId, PublicId orderId) {
        return phoneWindows.find(tenantId, orderId)
                .map(window -> new PhoneWindowView(window.visibleUntil(), window.hiddenReason()));
    }

    /** 收货码计数事实：哈希/盐版本/展示密文在投影上不存在，交付层想泄漏也拿不到。 */
    public Optional<ErrandReceiptCodeService.ReceiptStatus> receiptStatus(long tenantId, PublicId orderId) {
        return receiptCodes.statusForAdmin(tenantId, orderId);
    }

    // ------------------------------------------------------------------ 用户档案投影（E09 读用例）

    /**
     * 管理员查看用户的跑腿档案聚合投影：骑手档案切片 + 五项订单计数 + 最近参与的订单。
     * 调用方（交付层）负责 capability、理由与 {@code operation_audit} 一行；本用例只负责把
     * 租户谓词收进每一次仓储读取。真实手机号不经此投影（联系方式半区走
     * {@link ErrandContactService#profileContact}，那里只有脱敏号与绑定事实）。
     *
     * <p>账号是否存在于身份上下文本用例不判定：档案投影对不存在的账号就是全零事实
     * （这也是刻意的——不为管理员查询提供"账号存在性"的探测口）。
     */
    public ErrandUserProfile userProfile(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        RiderProfile profile = riderProfiles.findByRider(tenantId, userId).orElse(null);
        RiderSummary rider = profile == null ? null : new RiderSummary(profile.stateAt(time.now()),
                profile.qualification().level(), profile.qualification().suspendedUntil());
        return new ErrandUserProfile(userId, rider,
                new UserErrandStats(
                        orders.countByParty(tenantId, userId, ErrandOrderRepository.PartyRole.PUBLISHER),
                        orders.countByParty(tenantId, userId, ErrandOrderRepository.PartyRole.RIDER),
                        orders.countCompletedByParty(tenantId, userId,
                                ErrandOrderRepository.PartyRole.PUBLISHER),
                        orders.countCompletedByParty(tenantId, userId,
                                ErrandOrderRepository.PartyRole.RIDER),
                        disputes.countOpenedBy(tenantId, userId)),
                orders.findRecentByParty(tenantId, userId, RECENT_ORDER_LIMIT));
    }

    /** 档案投影固定取最近 5 单（契约 maxItems 5 的服务端口径）。 */
    public static final int RECENT_ORDER_LIMIT = 5;

    /** 骑手档案切片：无档案行时交付层下发 {@code rider=null}，不伪造 {@code NONE} 行。 */
    public record RiderSummary(RiderProfile.State state, RiderQualification.Level qualificationLevel,
                               java.time.Instant suspendedUntil) {
    }

    /** 五项订单计数：发布/接单两视角的总量与完成量 + 发起的争议数。 */
    public record UserErrandStats(int publishedCount, int riddenCount, int completedAsPublisher,
                                  int completedAsRider, int disputesOpened) {
    }

    /** 用户跑腿档案聚合投影（最近订单保留领域形状，出参闸在交付层 {@code rowOf}）。 */
    public record ErrandUserProfile(PublicId userId, RiderSummary rider, UserErrandStats errandStats,
                                    List<ErrandOrder> recentOrders) {
        public ErrandUserProfile {
            recentOrders = List.copyOf(recentOrders);
        }
    }

    /** 后台筛选条件（词表 {@code name()}，{@code null} 即不参与谓词）。 */
    public record AdminListFilter(String state, String blockReason, String riskLevel,
                                  Boolean disputeOpen, Boolean pendingConfirmation, Instant now) {

        private ErrandOrderRepository.AdminFilter toPort() {
            return new ErrandOrderRepository.AdminFilter(state, blockReason, riskLevel,
                    disputeOpen, pendingConfirmation, now);
        }
    }

    /** 争议明细投影：{@code kind} 是 AWAITING_CONFIRMATION/POST_SALE 词表值。 */
    public record AdminDisputeDetail(String kind, ErrandOrder.Dispute dispute, PublicId resolvedBy) {
    }

    /** 手机号窗口投影。 */
    public record PhoneWindowView(Instant visibleUntil, String hiddenReason) {
    }


    /** {@code GET /errand/orders}：我发布的 / 我接的（V4 状态为单值词表，支持服务端过滤）。 */
    public CursorPage<ErrandOrder> listMine(ActiveTenant actor, ListErrands query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        return orders.findPageByParty(query.role(), actor.tenantId(), actor.actorId(), query.cursor(),
                query.limit());
    }

    /** 骑手接单广场（{@code GET /errand/orders/open}）：本校 {@code PAID 且无骑手} 的订单池。 */
    public CursorPage<ErrandOrder> openPool(ActiveTenant actor, String cursor, int limit) {
        Objects.requireNonNull(actor, "actor");
        return orders.findOpenPool(actor.tenantId(), cursor, ListErrands.pageSize(limit));
    }

    /**
     * 跑腿订单列表查询：角色视角 + 游标 + 页大小（契约 {@code limit} 为 1~100）。
     */
    public record ListErrands(ErrandOrderRepository.PartyRole role, String cursor, int limit) {

        private static final int MAX_PUBLIC_PAGE_SIZE = 100;

        public ListErrands {
            Objects.requireNonNull(role, "role");
            pageSize(limit);
        }

        /** 接单广场等不经角色的读用例复用同一页大小口径（契约 {@code limit} 为 1~100）。 */
        static int pageSize(int limit) {
            if (limit < 1 || limit > MAX_PUBLIC_PAGE_SIZE) {
                throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PUBLIC_PAGE_SIZE + "，收到 " + limit);
            }
            return limit;
        }
    }

    // ------------------------------------------------------------------ 超时扫描

    public CursorPage<TimeoutTask> dueTimeouts(TimeoutKind kind, ScanQuery query) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(query, "query");
        OrderTimeoutPolicy timeouts = policy.timeouts();
        Instant now = time.now();
        return switch (kind) {
            case PAYMENT_TIMEOUT -> toTasks(orders.findAwaitingPaymentBefore(now.minus(timeouts.paymentWindow()),
                    query.cursor(), query.limit()), kind, order -> timeouts.paymentDeadline(order.createdAt()));
            case ACCEPTANCE_TIMEOUT -> toTasks(orders.findPaidUnacceptedBefore(
                    now.minus(timeouts.riderAcceptanceWindow()), query.cursor(), query.limit()), kind,
                    order -> order.acceptanceDeadline(timeouts));
            case PICKUP_TIMEOUT -> toTasks(orders.findAcceptedBefore(
                    now.minus(timeouts.riderPickupWindow()), query.cursor(), query.limit()), kind,
                    order -> order.pickupDeadline(timeouts));
            case DELIVERY_TIMEOUT -> toTasks(orders.findPickedUpBefore(
                    now.minus(timeouts.riderDeliveryWindow()), query.cursor(), query.limit()), kind,
                    order -> order.deliveryDeadline(timeouts));
            case CONFIRMATION_TIMEOUT -> toTasks(orders.findAwaitingConfirmationBefore(now, query.cursor(),
                    query.limit()), kind, ErrandOrder::autoCompleteDeadlineAt);
            case SETTLEMENT_SUBMIT -> toTasks(orders.findAwaitingSettlementBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> settlementReplayDeadline(order, policy.settlementRetryDelay()));
        };
    }

    /**
     * 资金命令重投的任务截止（P1-5）：完成单看完成时刻，中止单看取消时刻——两条路各自的事实基准。
     * 返回 {@code null} 的任务被 {@link #toTasks} 丢弃，所以这里"哪条路都不是"就老实返回 null，
     * 不能让某一侧的 null 基准冒成 NPE 把整轮扫描打断。
     */
    private static Instant settlementReplayDeadline(ErrandOrder order, Duration retryDelay) {
        Instant base = order.completedAt() != null ? order.completedAt() : order.cancelledAt();
        return base == null ? null : base.plus(retryDelay);
    }

    public Optional<ErrandOrder> applyTimeout(TimeoutTask task, String traceId) {
        Objects.requireNonNull(task, "task");
        return switch (task.kind()) {
            case PAYMENT_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                OrderTimeoutPolicy timeouts = policy.timeouts();
                if (order.orderState() != ErrandOrderState.UNPAID
                        || !timeouts.paymentExpired(order.createdAt(), time)) {
                    return Optional.empty();
                }
                Supervision system = systemSupervision(task);
                ErrandOrder expired = order.expire(ErrandCloseKind.EXPIRED_NO_PAYMENT,
                        order.abortsIntoRefund() ? identifiers.nextPublicId() : null, system,
                        order.orderState(), order.version());
                commit(order, expired, ACTION_EXPIRE, system, traceId);
                submitRemainingRefund(expired, system, traceId);
                notifyBroadcast(expired, "errand.order.expired");
                return Optional.of(expired);
            });
            case ACCEPTANCE_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                OrderTimeoutPolicy timeouts = policy.timeouts();
                if (order.orderState() != ErrandOrderState.PAID || order.riderId() != null
                        || !timeouts.acceptanceExpired(order.paidAt(), time)) {
                    return Optional.empty();
                }
                Supervision system = systemSupervision(task);
                ErrandOrder expired = order.expire(ErrandCloseKind.EXPIRED_NO_RIDER,
                        order.abortsIntoRefund() ? identifiers.nextPublicId() : null, system,
                        order.orderState(), order.version());
                commit(order, expired, ACTION_EXPIRE, system, traceId);
                submitRemainingRefund(expired, system, traceId);
                notifyBroadcast(expired, "errand.order.expired");
                return Optional.of(expired);
            });
            case PICKUP_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                OrderTimeoutPolicy timeouts = policy.timeouts();
                if (order.orderState() != ErrandOrderState.ACCEPTED || order.riderId() == null
                        || !timeouts.pickupOverdue(order.acceptedAt(), time)) {
                    return Optional.empty();
                }
                // 货从未离开发布者 ⇒ 自动全额退款无歧义；同时把 P2-30 的违约回退链接上
                // "自动触发"这半边（此前只有管理员手动入口）。
                return Optional.of(applyRiderDefault(task.tenantId(), task.orderId(), systemSupervision(task),
                        traceId));
            });
            case DELIVERY_TIMEOUT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                OrderTimeoutPolicy timeouts = policy.timeouts();
                if (order.orderState() != ErrandOrderState.PICKED_UP || order.riderId() == null
                        || !timeouts.deliveryOverdue(order.pickedUpAt(), time)) {
                    return Optional.empty();
                }
                // 不做任何资金动作：货可能已经在骑手手上送过一遍，"自动退款"会与"其实已送到"冲突。
                // 该做的只有一件事——把单从"没人知道的卡死"变成"救援队列里最高优先级的一条"。
                openDeliveryOverdueRescue(order, task);
                return Optional.of(order);
            });
            case CONFIRMATION_TIMEOUT -> attemptAutoCompletion(task, traceId);
            case SETTLEMENT_SUBMIT -> unitOfWork.inTransaction(() -> {
                ErrandOrder order = load(task.tenantId(), task.orderId());
                if (order.orderState().completed()) {
                    if (order.settlementState() == SettlementState.SETTLED) {
                        return Optional.empty();
                    }
                    return Optional.of(replaySettlement(order, systemSupervision(task), traceId));
                }
                // 中止单的在途退款与完成单的收益放款共用这一条扫描（P1-5）：命令都造好了、都在等资金
                // 上下文回执，重投语义也完全一样——按同一幂等键再投一次。这里必须严格复述谓词：
                // 任何"看起来像但要退不出去"的单（无工单号/已退完）都干净跳过，不把异常抛给调度器。
                if (order.paymentState() == PaymentState.REFUND_REQUESTED
                        && order.pendingRefundTicket() != null && order.refundable().isPositive()) {
                    return Optional.of(replayRefund(order, systemSupervision(task), traceId));
                }
                return Optional.empty();
            });
        };
    }

    // ------------------------------------------------------------------ 私有

    private Supervision systemSupervision(TimeoutTask task) {
        return Supervision.bySystem(policy.systemOperatorId(),
                "timeout:" + task.kind().name(), task.kind().name() + ":" + orderKey(task), time.now());
    }

    private static String orderKey(TimeoutTask task) {
        return task.orderId().value();
    }

    /**
     * 送达超时的人工救援（P1-15）：把订单升成 CRITICAL 层 SLA 任务交给管理员裁决。
     *
     * <p>三个刻意的取舍：
     * <ul>
     *   <li><b>一次给到 CRITICAL</b>：升级轴只能由人工推进，本告警没有升级者。若先落在 BREACH，
     *       "可以升级"就只是纸面能力，这条单会一直躺在中优先级里；</li>
     *   <li><b>同单同类型唯一（{@code uk_sla_task_dedupe}）</b>：每轮扫描都会重复命中同一条卡死订单，
     *       去重让"重复告警不重复建任务"，也让本方法天然幂等——重复命中只是读一次既有行；</li>
     *   <li><b>重复扫描是刻意的</b>：这些单本来就该持续出现在救援面上，直到有人处置。
     *       谓词是状态 + 时刻，处置结果（取消/违约回退/人工完结）会改状态，谓词随之不再命中。</li>
     * </ul>
     */
    private void openDeliveryOverdueRescue(ErrandOrder order, TimeoutTask task) {
        ErrandSlaTaskService service = slaTasks;
        if (service == null) {
            throw ErrorCode.INTERNAL_ERROR.of("送达超时告警无处可去：SLA 救援任务服务未注入订单 "
                    + order.orderId() + "（P1-15 的 DELIVERY_TIMEOUT 依赖装配根后置注入）");
        }
        Instant deadline = order.deliveryDeadline(policy.timeouts());
        service.openTask(order.tenantId(), order.orderId(), ErrandSlaTaskKind.DELIVERY_OVERDUE,
                ErrandSlaLayer.CRITICAL, deadline, null, policy.systemOperatorId());
    }

    /**
     * 为聚合已登记的在途退款投递命令。没有登记工单就不投：那笔钱要么还没被审核通过，
     * 要么本来就已经有一条命令在路上。
     */
    private void submitRemainingRefund(ErrandOrder order, Supervision supervision, String traceId) {
        PublicId ticketId = order.pendingRefundTicket();
        Money remaining = order.refundable();
        if (ticketId == null || !remaining.isPositive()) {
            return;
        }
        submit(order.refundCommand(ticketId, remaining, time.now(), traceId), supervision, order, traceId);
    }

    /**
     * 退款 / 违约扣回的投递（P1-5 方向 1 + 方向 3 收口）。
     *
     * <p><b>为什么被拒必须逐类留痕</b>：此前只有 {@code RIDER_DEBIT} 写了审计，
     * {@code ESCROW_REFUND} 被拒是"一个字都不留"——订单停在 {@code REFUND_REQUESTED}，
     * SETTLEMENT_SUBMIT 扫描按节拍无限重投，而 {@code REJECTED} 是**正常返回**（不抛异常），
     * 于是 P1-4 那条"失败账 → 退避 → 死信 → 告警"的观测面**永远看不到它**
     * （那条面只收异常，不收业务拒绝）。结果是一笔被永久拒绝的退款：既没有订单级痕迹，
     * 也不会进任何读数，全过程只有扫描日志。这正是报告点名的那一处资损盲区。
     *
     * <p><b>窗口（{@code settlementRetryWindow}）在这里被接上，且刻意"只改记码、不改行为"</b>：
     * 以订单自身的事实基准起算（完成单 {@code completedAt}、中止单 {@code cancelledAt}，
     * 与 {@link #settlementReplayDeadline} 同一个源，避免"扫描一条钟、告警另一条钟"），
     * 超窗的重投被拒改用 {@link #ACTION_REFUND_REJECTED_OVER_WINDOW}。
     * 重投**不停**——账户冻结解冻后必须能自行生效，停掉会把一次可自愈的故障变成一张人工工单；
     * 可见性由记码 + 审计计数提供，而不是由"把单子挪出扫描谓词"提供。
     *
     * <p>这与收益侧 {@code submitEarning} 的形状不同并非疏漏：收益有 {@code SETTLEMENT_FAILED}
     * 这个真实终态可落，退款侧 {@code PaymentState} 没有失败态
     * （{@code canMoveTo(REFUND_REQUESTED)} 只允许 PAID / REFUNDED_*），
     * 硬造一个会与自动重投的终局判据分叉。
     */
    private SettlementSubmission submit(SettlementCommand command, Supervision supervision, ErrandOrder order,
                                        String traceId) {
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(),
                    command.amount().minor()));
        } else if (outcome == SettlementCommandPort.Outcome.REJECTED) {
            // 违约扣回被拒不影响用户退款：退款命令已独立投递，这里只留下审计事实供人工跟进。
            // 退款被拒同样要留痕——两者共用这一条出口，只有记码不同。
            String action = command.kind() == SettlementCommand.SettlementKind.RIDER_DEBIT
                    ? ACTION_DEBIT
                    : overRetryWindow(order) ? ACTION_REFUND_REJECTED_OVER_WINDOW : ACTION_REFUND_REJECTED;
            audit.record(StateMove.of(action, order, order, supervision, traceId));
        }
        return new SettlementSubmission(command, outcome);
    }

    /**
     * 重投是否已超出 {@code settlementRetryWindow}（P1-5 方向 3）。
     *
     * <p>基准取订单自身的完成/中止时刻，与 SETTLEMENT_SUBMIT 扫描的
     * {@link #settlementReplayDeadline} 同源；两条事实都没有（既非完成也非中止）时返回
     * {@code false}——判不出来就不给"超窗"这个判词，宁可少报也不虚报。
     */
    private boolean overRetryWindow(ErrandOrder order) {
        Instant base = order.completedAt() != null ? order.completedAt() : order.cancelledAt();
        return base != null && !time.now().isBefore(base.plus(policy.settlementRetryWindow()));
    }

    /**
     * 入账前再次核验骑手资质：被封禁的骑手不能靠历史消息补偿把收益刷进去。
     * 拒绝后订单保持 {@code SETTLEMENT_REQUESTED}，由超时任务持续重投，等待人工复核。
     */
    private void revalidateRiderBeforeSettlement(ErrandOrder order) {
        Instant serviceAt = order.completedAt() == null ? time.now() : order.completedAt();
        RiderEligibility revalidated = riderEligibility.evaluate(new RiderEligibilityPort.Request(
                order.riderId(), order.orderId(), order.campusId(), order.tenantId(), order.requiredRiderTier(),
                order.distanceMeters(), order.serviceWindowStart(), order.serviceWindowEnd(), serviceAt, 0));
        Invariant.check(!revalidated.blocksEarningSettlement(), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "骑手结算资质复核不通过：" + revalidated.describe());
    }

    private ErrandOrder load(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
    }

    private ErrandOrder commit(ErrandOrder before, ErrandOrder next, String action, Supervision actor,
                               String traceId) {
        if (!orders.compareAndSet(next, before.orderState(), before.version())) {
            ErrandOrder current = load(next.tenantId(), next.orderId());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(action + " 条件更新失败，订单已被并发修改: "
                    + current.orderState() + "/v" + current.version());
        }
        audit.record(StateMove.of(action, before, next, actor, traceId));
        return next;
    }

    private void publish(EventKind kind, ErrandOrder order, String traceId, Object payload) {
        events.publish(DomainEventEnvelope.of(kind, identifiers.nextPublicId().value(), order.orderId().value(),
                order.tenantId(), time.now(), traceId, payload));
    }

    private void notify(PublicId recipient, ErrandOrder order, String templateKey) {
        notifications.notify(new NotificationPort.Notice(order.tenantId(), recipient, templateKey, order.orderId(),
                Map.of("orderNo", order.orderNo()), time.now()));
    }

    private void notifyBroadcast(ErrandOrder order, String templateKey) {
        notify(order.publisherId(), order, templateKey);
        if (order.riderId() != null) {
            notify(order.riderId(), order, templateKey);
        }
    }

    private Supervision supervisionFor(ActiveTenant actor, String reason, String approvalRef) {
        Instant now = time.now();
        return actor.role().administrative()
                ? new Supervision(actor.actorId(), actor.role(), reason, requireApproval(approvalRef), now)
                : Supervision.byParty(actor.actorId(), actor.role(), reason, now);
    }

    /** 结算重放：先重试被拒绝的结算态，再按订单事实重建同一条命令投递。 */
    private ErrandOrder replaySettlement(ErrandOrder order, Supervision system, String traceId) {
        ErrandOrder requested = order.settlementState() == SettlementState.SETTLEMENT_FAILED
                ? retrySettlement(order, system, traceId) : order;
        submitEarning(requested, system, traceId);
        return requested;
    }

    private ErrandOrder retrySettlement(ErrandOrder order, Supervision system, String traceId) {
        ErrandOrder retried = order.retrySettlement(system, order.orderState(), order.version());
        commit(order, retried, ACTION_SETTLEMENT_SUBMIT, system, traceId);
        return retried;
    }

    /**
     * 在途退款重投（P1-5）：订单状态一个字节都不动，只是把聚合里登记的那张工单按同一幂等键
     * 再投一次。不 commit、不写审计——重放不改任何事实，"投递"本身也不是状态迁移；
     * 真正的落地由资金上下文的回执经 {@link #confirmRefund} 完成（回执一到，工单号释放、
     * 付款态落 REFUNDED_*，这条扫描就不再命中）。队列判 DUPLICATE 是正常路径而非异常。
     *
     * <p>复用 {@link #submitRemainingRefund} 而不是另起一条投递路径：金额、币种、工单归属三道
     * 校验（含"没有工单就不投"）都在那里，重投与首次投递必须是同一条咽喉。
     */
    private ErrandOrder replayRefund(ErrandOrder order, Supervision system, String traceId) {
        submitRemainingRefund(order, system, traceId);
        return order;
    }

    private CursorPage<TimeoutTask> toTasks(CursorPage<ErrandOrder> page, TimeoutKind kind,
                                            Function<ErrandOrder, Instant> deadline) {
        List<TimeoutTask> tasks = page.items().stream()
                .map(order -> new TimeoutTask(order.orderId(), order.tenantId(), kind, deadline.apply(order)))
                .filter(task -> task.deadline() != null)
                .toList();
        return new CursorPage<>(tasks, page.nextCursor(), page.hasMore());
    }

    private static String reason(String provided, String fallback) {
        return provided == null || provided.isBlank() ? fallback : provided;
    }

    private static String requireApproval(String approvalRef) {
        return Invariant.requireText(approvalRef, ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                "管理员强制操作必须携带审批引用");
    }
}
