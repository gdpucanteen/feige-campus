package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.PriceChange;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 二手交易应用服务：状态机唯一的落库通道。
 *
 * <p>职责边界（附录 A §3.3）：
 * <ul>
 *   <li>租户与操作者只认服务端签发的 {@link ActiveTenant}，请求体里的 schoolId 不参与判定；</li>
 *   <li>写命令以 {@code 操作者 + 动作 + 幂等键} 抢占执行权，事件消费以 {@code messageId} 抢占 Inbox，
 *       重放返回首次结果而不是二次执行；</li>
 *   <li>资金只通过 {@link SettlementCommandPort} 投递命令、只通过 {@link PaymentQueryPort} 复核事实，
 *       本类不存在任何"改余额"的代码路径；</li>
 *   <li>每次迁移都产出 {@link StateMove} 审计并与 CAS 更新、事件 Outbox 同事务——全部写用例的
 *       方法体整体包在 {@link UnitOfWork} 里（{@code *InTx} 私有方法），只有入参校验留在边界外；</li>
 *   <li>超时不起线程：只按游标返回待处理任务，由 platform 调度器逐条回调 {@link #applyTimeout}。</li>
 * </ul>
 */
public class TradeApplicationService {

    static final String ACTION_PLACE = "secondhand.place";
    static final String ACTION_RESERVE = "secondhand.reserve";
    static final String ACTION_PAYMENT = "secondhand.payment-consumed";
    /** 支付成功但订单已终态（孤儿到账）：动作名单独一条，运营据此从 {@code trade_order_move} 捞单退款。 */
    static final String ACTION_PAYMENT_ORPHAN = "secondhand.payment-orphan";
    static final String ACTION_SHIP = "secondhand.ship";
    static final String ACTION_RETURN = "secondhand.return";
    static final String ACTION_RECEIPT = "secondhand.confirm-receipt";
    static final String ACTION_REFUND_REQUEST = "secondhand.refund-request";
    static final String ACTION_REFUND_APPROVE = "secondhand.refund-approve";
    static final String ACTION_REFUND_RECEIPT = "secondhand.refund-receipt";
    static final String ACTION_ARBITRATION_FILE = "secondhand.arbitration-file";
    static final String ACTION_ARBITRATION_EVIDENCE = "secondhand.arbitration-evidence";
    static final String ACTION_ARBITRATION_RULE = "secondhand.arbitration-rule";
    static final String ACTION_ARBITRATION_EXECUTE = "secondhand.arbitration-execute";
    static final String ACTION_RELEASE = "secondhand.escrow-release";
    static final String ACTION_SETTLEMENT_RECEIPT = "secondhand.settlement-receipt";
    static final String ACTION_CANCEL = "secondhand.cancel";
    static final String ACTION_CLOSE = "secondhand.close";
    static final String ACTION_REPRICE = "secondhand.reprice";

    private static final int MAX_SCAN_LIMIT = 200;

    private final SecondhandOrderRepository orders;
    private final ReservationRepository reservations;
    private final SettlementCommandPort settlements;
    private final PaymentQueryPort payments;
    private final NotificationPort notifications;
    private final IdempotentCommandRepository idempotency;
    private final DomainEventPublisher events;
    private final AuditTrailPort audit;
    private final OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final CommercePolicy policy;
    private final UnitOfWork unitOfWork;
    private final StudentVerificationSnapshotPort verifications;
    private final SecondhandGlobalSettingRepository secondhandSettings;
    private final SecondhandMembershipEntitlementRepository memberships;
    private final SecondhandFeeSnapshotRepository feeSnapshots;
    /**
     * 商品状态被动迁移端口（下单→LOCKED、成交→SOLD、取消→回 ON_SALE）。可空：单元测试不接线时
     * 跳过商品状态迁移（订单状态机本身仍是权威事实），生产装配在 CommerceConfiguration 注入。
     */
    private final SecondhandListingRepository listings;

    // 可选（退款申请结果埋点）：默认 noop，纯交易单测环境零感知；生产装配期由 CommerceConfiguration 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配期由 CommerceConfiguration.compose 在构造后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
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
        this.orders = Objects.requireNonNull(orders, "orders");
        this.reservations = Objects.requireNonNull(reservations, "reservations");
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        if ((secondhandSettings == null) != (memberships == null)
                || (memberships == null) != (feeSnapshots == null)) {
            throw new IllegalArgumentException("二手设置、会员与费率快照三项必须同时提供或同时缺省");
        }
        this.secondhandSettings = secondhandSettings;
        this.memberships = memberships;
        this.feeSnapshots = feeSnapshots;
        this.listings = listings;
    }

    // ------------------------------------------------------------------ 命令与查询入参

    public record PlaceSecondhandOrder(long tenantId, PublicId listingId, PublicId sellerId, PublicId buyerId,
                                       String itemTitle, Money price, int quantity, String traceId,
                                       String pickupAddress, String remark) {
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

    public record RefundReceipt(long tenantId, PublicId orderId, PublicId ticketId, Money refundedAmount,
                                String messageId, String traceId) {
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
        SETTLEMENT_SUBMIT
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

    // ------------------------------------------------------------------ 下单与支付

    /** 下单：生成订单 → 预占库存 → 条件迁移到 RESERVED，全程受幂等键保护。 */
    private void requireCertifiedBuyer(ActiveTenant actor) {
        StudentVerificationSnapshotPort.Snapshot snapshot = verifications.snapshot(actor.actorId(), actor.tenantId());
        if (snapshot.certifiedAt(actor.tenantId())) {
            return;
        }
        ErrorCode code = switch (snapshot.status()) {
            case PENDING -> ErrorCode.STUDENT_VERIFICATION_PENDING;
            case REJECTED -> ErrorCode.STUDENT_VERIFICATION_REJECTED;
            case EXPIRED -> ErrorCode.STUDENT_VERIFICATION_EXPIRED;
            case REVOKED -> ErrorCode.STUDENT_VERIFICATION_REVOKED;
            default -> ErrorCode.STUDENT_VERIFICATION_REQUIRED;
        };
        throw code.of("student verification required before buying secondhand item: " + snapshot.status());
    }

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
        requireCertifiedBuyer(actor);

        return unitOfWork.inTransaction(() -> placeOrderInTx(command, actor, idempotencyKey));
    }

    /** 下单整链（幂等占有 + 订单 + 库存预占 + 两次 CAS + 审计）一个工作单元。 */
    private SecondhandOrder placeOrderInTx(PlaceSecondhandOrder command, ActiveTenant actor,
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

        SecondhandFeeBreakdown fees = calculateFees(command, now);
        SecondhandOrder created = SecondhandOrder.open(new SecondhandOrder.NewOrder(orderId, command.tenantId(),
                identifiers.nextOrderNo(command.tenantId(), OrderNumberGenerator.Channel.SECONDHAND, now),
                command.listingId(), command.sellerId(), command.buyerId(), command.itemTitle(),
                fees.buyerTotal(), now, command.pickupAddress(), command.remark()));
        Supervision buyer = Supervision.byParty(actor.actorId(), actor.role(), "买家下单", now);
        if (!orders.insert(created)) {
            // 唯一键冲突说明同一订单已被其他实例落库，直接返回既有事实而不是重复执行。
            SecondhandOrder concurrent = load(command.tenantId(), orderId);
            idempotency.complete(scopedKey, concurrent.orderId(), time.now());
            return concurrent;
        }
        audit.record(StateMove.of(ACTION_PLACE, created, created, buyer, command.traceId()));
        freezeFees(command.tenantId(), created.orderId(), fees, now);

        Optional<ReservationRepository.Reservation> held = reservations.hold(new ReservationRepository.Ticket(
                command.listingId(), orderId, command.tenantId(), command.quantity(), scopedKey));
        if (held.isEmpty()) {
            SecondhandOrder closed = created.close(buyer, TradeOrderState.CREATED, created.version());
            commit(created, closed, ACTION_CLOSE, buyer, command.traceId());
            reservations.release(command.listingId(), orderId, "库存预占失败");
            idempotency.abandon(scopedKey);
            throw ErrorCode.QUOTA_EXCEEDED.of("商品库存已被抢完，请稍后重试");
        }
        SecondhandOrder reserved = created.reserve(TradeOrderState.CREATED, created.version(), now);
        commit(created, reserved, ACTION_RESERVE, buyer, command.traceId());
        idempotency.complete(scopedKey, reserved.orderId(), time.now());
        lockListingOnReservation(reserved);
        notify(reserved.sellerId(), reserved, "secondhand.order.created");
        return reserved;
    }

    /**
     * 消费支付到账事件（{@link EventKind#PAYMENT_SUCCEEDED} 语义，由调用方投递）。
     * 先以 {@code messageId} 抢 Inbox，再回查支付上下文核对金额与账户，两者一致才推进状态机。
     */
    public SecondhandOrder consumePaymentSucceeded(PaymentSucceededNotice notice) {
        Objects.requireNonNull(notice, "notice");
        Invariant.requireText(notice.messageId(), ErrorCode.VALIDATION_FAILED, "支付事件缺少 messageId");
        SecondhandOrder order = load(notice.tenantId(), notice.orderId());
        // fundsArrived 而不是 capturesFunds：退款在途的订单钱已经记过一次账，
        // 重投的通知必须按重放返回，否则它会把在履约的订单当成"未付款首投"处理。
        if (order.paymentState().fundsArrived()) {
            return order;
        }
        if (order.terminal()) {
            // 订单已终态而钱到账（超时关闭后旧支付页又付了一次）：这笔钱此刻挂在担保持有账户里，
            // 而没有任何订单状态指向它。按"无事发生"返回就等于让它在对账里凭空消失——
            // 至少落一条可查询的事实，退款要走工单，不由消费回调私自发起。
            return unitOfWork.inTransaction(() -> recordOrphanedPayment(notice, order));
        }
        return unitOfWork.inTransaction(() -> consumePaymentSucceededInTx(notice));
    }

    /**
     * 只登记事实、不迁移任何状态：同一 {@code messageId} 重投不会刷出第二条审计（按 messageId 占键）。
     * 不在此处自动退款——退款金额与工单口径由运营裁决，回调私自发起退款会绕过退款闸与仲裁态约束。
     */
    private SecondhandOrder recordOrphanedPayment(PaymentSucceededNotice notice, SecondhandOrder order) {
        String scopedKey = ACTION_PAYMENT + ":" + notice.messageId();
        if (idempotency.lookup(scopedKey).isPresent()) {
            return order;
        }
        if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, notice.paymentId(),
                order.tenantId(), ACTION_PAYMENT_ORPHAN, order.orderId(), time.now(), null))) {
            return order;
        }
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "payment.succeeded:" + notice.messageId(), notice.messageId(), time.now());
        audit.record(StateMove.of(ACTION_PAYMENT_ORPHAN, order, order, channel, notice.traceId()));
        idempotency.complete(scopedKey, order.orderId(), time.now());
        return order;
    }

    /** 支付事件消费整链（幂等占有 + 事实复核 + 状态 CAS + 预占消耗 + 审计）一个工作单元。 */
    private SecondhandOrder consumePaymentSucceededInTx(PaymentSucceededNotice notice) {
        SecondhandOrder order = load(notice.tenantId(), notice.orderId());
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
        SecondhandOrder paid = order.confirmPayment(new SecondhandOrder.PaymentConfirmation(facts.paymentId(),
                facts.paidAmount(), facts.payerAccountId(), facts.holdingAccountId(), facts.succeededAt()),
                channel, order.orderState(), order.version());
        commit(order, paid, ACTION_PAYMENT, channel, notice.traceId());
        if (!reservations.consume(order.listingId(), order.orderId())) {
            // 预约已失效：钱到账但不能履约，立刻转入待退款，资金不得悬空。
            // 登记工单并投命令——此前这里只翻标记、没有生成退款命令，钱就此卡在担保户（P0-F 顺带修）。
            SecondhandOrder cancelled = paid.cancel(paid.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                    channel, TradeOrderState.PAID, paid.version());
            commit(paid, cancelled, ACTION_CANCEL, channel, notice.traceId());
            reservations.release(order.listingId(), order.orderId(), "预约失效转退款");
            submitRefundOfRegisteredTicket(cancelled, notice.traceId());
            idempotency.complete(scopedKey, cancelled.orderId(), time.now());
            return cancelled;
        }
        idempotency.complete(scopedKey, paid.orderId(), time.now());
        notify(paid.sellerId(), paid, "secondhand.order.paid");
        return paid;
    }

    // ------------------------------------------------------------------ 履约

    public SecondhandOrder ship(ShipOrder command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> shipInTx(command, actor));
    }

    /** 发货整链（CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    private SecondhandOrder shipInTx(ShipOrder command, ActiveTenant actor) {
        // 模式判据（EXPRESS 必须有运单号；当面交付/校内自取允许无单号）是交易域的交付口径，
        // 留在应用服务：领域 ShipmentProof 只认"方式必有、单号可选"，不认识模式词表。
        if ("EXPRESS".equals(command.carrierCode())
                && (command.trackingNo() == null || command.trackingNo().isBlank())) {
            throw ErrorCode.VALIDATION_FAILED.of("EXPRESS 发货必须提供运单号（快递单号）");
        }
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "卖家发货", command.approvalRef());
        SecondhandOrder shipped = order.markShipped(new SecondhandOrder.ShipmentProof(command.carrierCode(),
                command.trackingNo(), command.note(), time.now()), supervision, order.orderState(), order.version());
        commit(order, shipped, ACTION_SHIP, supervision, command.traceId());
        publish(EventKind.SECONDHAND_SHIPPED, shipped, command.traceId(),
                new ShippedPayload(shipped.orderId(), shipped.buyerId(), shipped.sellerId(), shipped.trackingNo()));
        notify(shipped.buyerId(), shipped, "secondhand.order.shipped");
        return shipped;
    }

    /** 买家确认收货；管理员强制确认走同一入口，但必须带审批引用。 */
    public SecondhandOrder confirmReceipt(ConfirmReceipt command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> confirmReceiptInTx(command, actor));
    }

    /** 确认收货整链（CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    private SecondhandOrder confirmReceiptInTx(ConfirmReceipt command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "买家确认收货"),
                command.approvalRef());
        SecondhandOrder received = order.confirmReceipt(supervision, order.orderState(), order.version());
        commit(order, received, ACTION_RECEIPT, supervision, command.traceId());
        markListingSold(received);
        publish(EventKind.SECONDHAND_COMPLETED, received, command.traceId(),
                new CompletedPayload(received.orderId(), received.buyerId(), received.sellerId(),
                        received.heldBalance().minor()));
        notify(received.sellerId(), received, "secondhand.order.completed");
        return received;
    }

    public SecondhandOrder returnGoods(ReturnGoods command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> returnGoodsInTx(command, actor));
    }

    /** 退货登记整链（CAS + 审计）一个工作单元。 */
    private SecondhandOrder returnGoodsInTx(ReturnGoods command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "卖家确认收到退货", command.approvalRef());
        SecondhandOrder returned = order.markReturned(supervision, order.orderState(), order.version());
        commit(order, returned, ACTION_RETURN, supervision, command.traceId());
        return returned;
    }

    // ------------------------------------------------------------------ 退款

    public SecondhandOrder requestRefund(RequestRefund command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> requestRefundInTx(command, actor));
    }

    /** 退款申请整链（CAS + 审计 + 通知）一个工作单元。 */
    private SecondhandOrder requestRefundInTx(RequestRefund command, ActiveTenant actor) {
        try {
            SecondhandOrder order = load(command.tenantId(), command.orderId());
            Supervision supervision = supervisionFor(actor, reason(command.reason(), "买家申请退款"),
                    command.approvalRef());
            SecondhandOrder requested = order.requestRefund(new SecondhandOrder.RefundTicket(command.ticketId(),
                    command.amount(), reason(command.reason(), "买家申请退款")), supervision, order.orderState(),
                    order.version());
            commit(order, requested, ACTION_REFUND_REQUEST, supervision, command.traceId());
            notify(requested.sellerId(), requested, "secondhand.refund.requested");
            metrics.refundRequest("success");
            return requested;
        } catch (RuntimeException ex) {
            // 订单不存在/状态机拒绝/乐观锁冲突等一律 failure，与发帖/评论埋点同口径。
            metrics.refundRequest("failure");
            throw ex;
        }
    }

    /**
     * 退款审核通过后立刻投递退款命令。资金上下文以 {@code <orderId>:ESCROW_REFUND:<ticketId>}
     * 唯一键去重，因此重复审核最多产生同一条命令，不会退两次钱。
     */
    public SettlementSubmission approveRefund(ApproveRefund command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> approveRefundInTx(command, actor));
    }

    /** 退款审核整链（CAS + 审计 + 命令投递 + Outbox 事件 + 通知）一个工作单元。 */
    private SettlementSubmission approveRefundInTx(ApproveRefund command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "退款审核通过"),
                command.approvalRef());
        SecondhandOrder approved = order.approveRefund(new SecondhandOrder.RefundTicket(command.ticketId(),
                command.amount(), reason(command.reason(), "退款审核通过")), supervision, order.orderState(),
                order.version());
        commit(order, approved, ACTION_REFUND_APPROVE, supervision, command.traceId());
        SettlementSubmission submission = submit(approved.escrowRefundCommand(command.ticketId(), command.amount(),
                now, command.traceId()), command.traceId(), approved);
        notify(approved.buyerId(), approved, "secondhand.refund.approved");
        return submission;
    }

    /** 退款到账回执：此刻才把订单落到部分/全额退款，并广播终态。 */
    public SecondhandOrder confirmRefund(RefundReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        Invariant.requireText(receipt.messageId(), ErrorCode.VALIDATION_FAILED, "退款回执缺少 messageId");
        return unitOfWork.inTransaction(() -> confirmRefundInTx(receipt));
    }

    /** 退款回执整链（幂等占有 + CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    private SecondhandOrder confirmRefundInTx(RefundReceipt receipt) {
        SecondhandOrder order = load(receipt.tenantId(), receipt.orderId());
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
        SecondhandOrder refunded = order.confirmRefund(new SecondhandOrder.RefundTicket(receipt.ticketId(),
                receipt.refundedAmount(), "退款到账回执"), channel, order.orderState(), order.version());
        commit(order, refunded, ACTION_REFUND_RECEIPT, channel, receipt.traceId());
        idempotency.complete(scopedKey, refunded.orderId(), time.now());
        publish(EventKind.SECONDHAND_REFUND_FINAL, refunded, receipt.traceId(),
                new RefundFinalPayload(refunded.orderId(), refunded.buyerId(), refunded.paymentState().name(),
                        refunded.refundedAmount().minor()));
        notify(refunded.buyerId(), refunded, "secondhand.refund.final");
        return refunded;
    }

    // ------------------------------------------------------------------ 仲裁

    public SecondhandOrder fileArbitration(FileArbitration command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> fileArbitrationInTx(command, actor));
    }

    /** 立案整链（仲裁案密文 upsert + CAS + 审计 + 通知）一个工作单元。 */
    private SecondhandOrder fileArbitrationInTx(FileArbitration command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, "发起仲裁", null);
        SecondhandOrder filed = order.openArbitration(new SecondhandOrder.ArbitrationFiling(
                        identifiers.nextPublicId(), actor.actorId(), command.respondentId(), command.claim(), now),
                supervision, policy.timeouts(), order.orderState(), order.version());
        commit(order, filed, ACTION_ARBITRATION_FILE, supervision, command.traceId());
        notify(command.respondentId(), filed, "secondhand.arbitration.filed");
        return filed;
    }

    public SecondhandOrder submitArbitrationEvidence(SubmitArbitrationEvidence command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> submitArbitrationEvidenceInTx(command, actor));
    }

    /** 举证整链（仲裁案密文 upsert + CAS + 审计）一个工作单元。 */
    private SecondhandOrder submitArbitrationEvidenceInTx(SubmitArbitrationEvidence command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        ArbitrationCase target = requireCase(order, command.caseId());
        Instant now = time.now();
        ArbitrationCase.Evidence evidence = new ArbitrationCase.Evidence(identifiers.nextPublicId(), actor.actorId(),
                command.fileReference(), command.description(), now, target.evidenceClosed(now));
        Supervision supervision = supervisionFor(actor, "提交仲裁证据", null);
        SecondhandOrder updated = order.submitArbitrationEvidence(command.caseId(), evidence, supervision,
                order.orderState(), order.version());
        commit(order, updated, ACTION_ARBITRATION_EVIDENCE, supervision, command.traceId());
        return updated;
    }

    public SecondhandOrder ruleArbitration(RuleArbitration command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "仲裁裁决需要管理员身份");
        return unitOfWork.inTransaction(() -> ruleArbitrationInTx(command, actor));
    }

    /** 裁决整链（仲裁案密文 upsert + CAS + 审计 + 双方通知）一个工作单元。 */
    private SecondhandOrder ruleArbitrationInTx(RuleArbitration command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision arbitrator = new Supervision(actor.actorId(), actor.role(),
                reason(command.reason(), "仲裁裁决"), requireApproval(command.approvalRef()), time.now());
        SecondhandOrder ruled = order.ruleArbitration(command.caseId(), command.ruling(), command.refundAmount(),
                arbitrator, order.orderState(), order.version());
        commit(order, ruled, ACTION_ARBITRATION_RULE, arbitrator, command.traceId());
        notifyBoth(ruled, "secondhand.arbitration.ruled");
        return ruled;
    }

    /** 执行裁决：退款类裁决同时投递退款命令；继续履行/放款/驳回类裁决不产生退款命令。 */
    public Optional<SettlementSubmission> executeArbitration(ExecuteArbitration command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        Invariant.check(actor.role().administrative(), ErrorCode.ACCESS_DENIED, "执行仲裁裁决需要管理员身份");
        return unitOfWork.inTransaction(() -> executeArbitrationInTx(command, actor));
    }

    /** 执行裁决整链（CAS + 审计 + 双方通知 + 退款命令投递）一个工作单元。 */
    private Optional<SettlementSubmission> executeArbitrationInTx(ExecuteArbitration command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        ArbitrationCase target = requireCase(order, command.caseId());
        Money ruledAmount = target.refundAmount() == null ? Money.ZERO_CNY : target.refundAmount();
        Instant now = time.now();
        Supervision executor = new Supervision(actor.actorId(), actor.role(),
                reason(command.reason(), "执行仲裁裁决"), target.caseId().value(), now);
        SecondhandOrder executed = order.executeArbitration(command.caseId(),
                new SecondhandOrder.RefundTicket(target.caseId(), ruledAmount, "仲裁裁决"), executor,
                order.orderState(), order.version());
        commit(order, executed, ACTION_ARBITRATION_EXECUTE, executor, command.traceId());
        notifyBoth(executed, "secondhand.arbitration.executed");
        if (ruledAmount.isZero()) {
            return Optional.empty();
        }
        return Optional.of(submit(executed.escrowRefundCommand(target.caseId(), ruledAmount, now, command.traceId()),
                command.traceId(), executed));
    }

    // ------------------------------------------------------------------ 放款与结算回执

    /**
     * 申请担保放款并生成 {@link SettlementCommand}。已放款成功时抛
     * {@link ErrorCode#SETTLEMENT_ALREADY_DONE}，重复调用只会重投同一幂等键。
     */
    public SettlementSubmission releaseEscrow(ReleaseEscrow command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        return unitOfWork.inTransaction(() ->
                release(order, supervisionFor(actor, "申请担保放款", command.approvalRef()), command.traceId())
                        .submission());
    }

    /** 资金上下文的结算回执；失败会把订单退回可重试态，不留"申请中"僵尸记录。 */
    public SecondhandOrder recordSettlementResult(SettlementReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        return unitOfWork.inTransaction(() -> recordSettlementResultInTx(receipt));
    }

    /** 结算回执（CAS 推进 + 审计）一个工作单元：失败退回可重试态必须与回执同提交。 */
    private SecondhandOrder recordSettlementResultInTx(SettlementReceipt receipt) {
        SecondhandOrder order = load(receipt.tenantId(), receipt.orderId());
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                reason(receipt.reason(), "结算回执"), receipt.businessEventId(), time.now());
        SecondhandOrder next = receipt.success()
                ? order.confirmSettlement(receipt.businessEventId(), channel, order.orderState(), order.version())
                : order.failSettlement(receipt.businessEventId(), channel, order.orderState(), order.version());
        commit(order, next, ACTION_SETTLEMENT_RECEIPT, channel, receipt.traceId());
        if (receipt.success()) {
            markListingSold(next);
            publish(EventKind.SECONDHAND_COMPLETED, next, receipt.traceId(),
                    new CompletedPayload(next.orderId(), next.buyerId(), next.sellerId(), next.heldBalance().minor()));
        }
        notify(next.sellerId(), next, receipt.success() ? "secondhand.escrow.released" : "secondhand.escrow.failed");
        return next;
    }

    // ------------------------------------------------------------------ 取消 / 关闭 / 改价

    public SecondhandOrder cancel(CancelOrder command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> cancelInTx(command, actor));
    }

    /** 取消整链（CAS + 审计 + 库存归还 + 在途退款命令投递）一个工作单元。 */
    private SecondhandOrder cancelInTx(CancelOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "取消订单"), command.approvalRef());
        SecondhandOrder cancelled = order.cancel(order.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                supervision, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, supervision, command.traceId());
        reservations.release(order.listingId(), order.orderId(), "订单取消");
        releaseListingToOnSale(cancelled);
        submitRefundOfRegisteredTicket(cancelled, command.traceId());
        return cancelled;
    }

    public SecondhandOrder close(CloseOrder command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> closeInTx(command, actor));
    }

    /** 关闭整链（CAS + 审计 + 库存归还）一个工作单元。 */
    private SecondhandOrder closeInTx(CloseOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "关闭未成交订单"),
                command.approvalRef());
        SecondhandOrder closed = order.close(supervision, order.orderState(), order.version());
        commit(order, closed, ACTION_CLOSE, supervision, command.traceId());
        reservations.release(order.listingId(), order.orderId(), "订单关闭");
        releaseListingToOnSale(closed);
        return closed;
    }

    /** 卖家降价：改价事实单独产出，供降价提醒与后续争议追溯。 */
    public RepriceResult reprice(Reprice command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> repriceInTx(command, actor));
    }

    /** 改价整链（CAS + 审计 + 费用快照重算 + 降价通知）一个工作单元。 */
    private RepriceResult repriceInTx(Reprice command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Instant now = time.now();
        Supervision supervision = supervisionFor(actor, "卖家降价", null);
        SecondhandOrder reprised = order.reprice(command.newPrice(), supervision, order.orderState(),
                order.version());
        commit(order, reprised, ACTION_REPRICE, supervision, command.traceId());
        // 降价只允许在付款前发生：同事务按新价重算费用快照，否则放款按旧快照比例切款，卖家少收。
        if (feeSnapshots != null) {
            SecondhandFeeBreakdown fees = calculateFees(reprised.price(), reprised.tenantId(),
                    reprised.buyerId(), now);
            SecondhandFeeSnapshot refreshed = SecondhandFeeSnapshot.of(reprised.tenantId(), reprised.orderId(),
                    fees, now);
            Invariant.check(feeSnapshots.update(refreshed), ErrorCode.CONFLICT,
                    "降价重算费用快照失败：快照不存在或已被并发改写: " + reprised.orderId());
        }
        PriceChange change = new PriceChange(identifiers.nextPublicId(), order.orderId(), order.tenantId(),
                order.price(), reprised.price(), actor.actorId(), now);
        notify(reprised.buyerId(), reprised, "secondhand.price.dropped");
        return new RepriceResult(reprised, change);
    }

    // ------------------------------------------------------------------ 超时扫描

    /** 只返回待处理游标，不自己起线程；调度器逐条回调 {@link #applyTimeout}。 */
    public CursorPage<TimeoutTask> dueTimeouts(TimeoutKind kind, ScanQuery query) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(query, "query");
        OrderTimeoutPolicy timeouts = policy.timeouts();
        Instant now = time.now();
        return switch (kind) {
            case PAYMENT_TIMEOUT -> toTasks(orders.findAwaitingPaymentBefore(now.minus(timeouts.paymentWindow()),
                    query.cursor(), query.limit()), kind, order -> order.paymentDeadline(timeouts));
            case SHIPMENT_OVERDUE -> toTasks(orders.findPaidNotShippedBefore(now.minus(timeouts.shipmentWindow()),
                    query.cursor(), query.limit()), kind, order -> timeouts.shipmentDeadline(order.paidAt()));
            case AUTO_CONFIRM -> toTasks(orders.findShippedBefore(now.minus(timeouts.autoConfirmAfterShipment()),
                    query.cursor(), query.limit()), kind, order -> order.autoConfirmDeadline(timeouts));
            case REFUND_AUTO_APPROVAL -> toTasks(orders.findPendingRefundBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> order.cancelledAt() == null ? null
                            : order.cancelledAt().plus(policy.settlementRetryDelay()));
            case SETTLEMENT_SUBMIT -> toTasks(orders.findAwaitingSettlementBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> order.completedAt() == null ? null
                            : order.completedAt().plus(policy.settlementRetryDelay()));
        };
    }

    /** 单个超时任务的处理入口；条件已不满足（被人工推进）时返回空，调度器据此跳过。 */
    public Optional<SecondhandOrder> applyTimeout(TimeoutTask task, String traceId) {
        Objects.requireNonNull(task, "task");
        return unitOfWork.inTransaction(() -> applyTimeoutInTx(task, traceId));
    }

    /**
     * 超时处理整链（条件复核 + CAS + 审计 + 库存/退款/放款侧写）一个工作单元：
     * 人工推进过则干净跳过，绝不把调度器的迟到处理覆盖到新状态上。
     */
    private Optional<SecondhandOrder> applyTimeoutInTx(TimeoutTask task, String traceId) {
        SecondhandOrder order = load(task.tenantId(), task.orderId());
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "timeout:" + task.kind().name(), task.kind().name() + ":" + order.orderId().value(), time.now());
        OrderTimeoutPolicy timeouts = policy.timeouts();
        return switch (task.kind()) {
            case PAYMENT_TIMEOUT -> order.orderState().awaitingPayment() && timeouts.paymentExpired(order.createdAt(), time)
                    ? Optional.of(closeTimeout(order, system, traceId)) : Optional.empty();
            case SHIPMENT_OVERDUE -> order.orderState() == TradeOrderState.PAID
                    && timeouts.shipmentOverdue(order.paidAt(), time)
                    ? Optional.of(cancelTimeout(order, system, traceId)) : Optional.empty();
            case AUTO_CONFIRM -> order.orderState() == TradeOrderState.SHIPPED
                    && timeouts.autoConfirmDue(order.shippedAt(), time)
                    ? Optional.of(confirmReceiptTimeout(order, system, traceId)) : Optional.empty();
            case REFUND_AUTO_APPROVAL -> !order.shippingState().shippedOrLater() && order.refundApprovable()
                    ? Optional.of(approveRefundTimeout(order, system, traceId)) : Optional.empty();
            // 退款在途时放款命令必然被领域层拒绝（毛额会两头出账）：这里必须跳过而不是抛出去，
            // 否则调度器每个周期对同一条单记一次异常——与 REFUND_AUTO_APPROVAL 那条是同一件事的两半。
            case SETTLEMENT_SUBMIT -> (order.settlementState() == SettlementState.SETTLEMENT_REQUESTED
                    || order.settlementState() == SettlementState.SETTLEMENT_FAILED)
                    && !order.refundInFlight()
                    ? Optional.of(release(order, system, traceId).order()) : Optional.empty();
        };
    }

    // ------------------------------------------------------------------ 只读用例

    /**
     * {@code GET /secondhand/orders}：我买到的 / 我卖出的。
     *
     * <p>租户取自服务端签发的 {@link ActiveTenant}，当事人取自 {@link ActiveTenant#actorId()}——
     * 两个条件都不可由请求体覆盖；请求体式的 {@code sellerId} 一律不参与判定。
     */
    public CursorPage<SecondhandOrder> listMine(ActiveTenant actor, ListOrders query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        return orders.findPageByParty(query.role(), actor.tenantId(), actor.actorId(), query.cursor(),
                query.limit(), query.state());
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
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        SecondhandOrder order = orders.findById(orderId)
                .filter(loaded -> loaded.tenantId() == actor.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + orderId));
        Invariant.check(actor.role().administrative() || order.buyerId().equals(actor.actorId())
                || order.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED, "只能读取自己参与的订单");
        return order;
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

    // ------------------------------------------------------------------ 私有

    private Release release(SecondhandOrder order, Supervision supervision, String traceId) {
        Invariant.check(!order.settlementState().alreadyDone(), ErrorCode.SETTLEMENT_ALREADY_DONE,
                "担保资金已放款成功，重复放款被拒绝");
        SecondhandOrder requested = order;
        if (order.settlementState() == SettlementState.NOT_SETTLED
                || order.settlementState() == SettlementState.SETTLEMENT_FAILED) {
            SecondhandOrder moved = order.settlementState() == SettlementState.SETTLEMENT_FAILED
                    ? order.retrySettlement(supervision, order.orderState(), order.version())
                    : order.requestEscrowRelease(supervision, order.orderState(), order.version());
            commit(order, moved, ACTION_RELEASE, supervision, traceId);
            requested = moved;
        }
        Money payout;
        if (feeSnapshots == null) {
            payout = policy.sellerPayout(requested.heldBalance());
        } else {
            Optional<SecondhandFeeSnapshot> feeSnapshot = feeSnapshots.find(requested.tenantId(), requested.orderId());
            Invariant.check(feeSnapshot.isPresent(), ErrorCode.VALIDATION_FAILED,
                    "fee snapshot missing for settlement: " + requested.orderId());
            // V50 语义：费率冻结于创建时，放款按未退款比例切冻结的卖家净额（买家服务费不进卖家账户）
            payout = feeSnapshot.get().sellerNetOn(requested.heldBalance());
        }
        // 平台佣金确认收入：担保持有 = 买家实付（货款+买家服务费），卖家应得 = sellerNet，
        // 差额（买家服务费 + 卖家佣金）必须从担保负债转成平台收入，否则永久挂在担保户里：
        // 收入少计、负债虚高，四方对账也发现不了。与放款拆成两条幂等命令——佣金腿失败时
        // 订单进入可重试的 SETTLEMENT_FAILED，下一轮 release() 会按同一幂等键重投两条命令。
        // 只有费快照路径才有"平台佣金"这一事实；旧的 policy.sellerPayout 口径（无快照）保持原行为。
        Money platformFee = requested.heldBalance().subtract(payout);
        if (feeSnapshots != null && platformFee.isPositive()) {
            SettlementSubmission feeSubmission = submit(
                    requested.secondhandPlatformFeeCommand(platformFee, time.now(), traceId), traceId, requested);
            if (feeSubmission.outcome() == SettlementCommandPort.Outcome.REJECTED) {
                SecondhandOrder failed = requested.failSettlement(feeSubmission.command().businessEventId(),
                        supervision, requested.orderState(), requested.version());
                commit(requested, failed, ACTION_RELEASE, supervision, traceId);
                return new Release(failed, feeSubmission);
            }
        }
        // 卖家收款账户"缺才开"（P0-3 同根）：全仓开户调用只在付款方路径，首次卖家的第一笔
        // 放款在旧口径下必然 RESOURCE_NOT_FOUND → 整个放款事务回滚、担保资金卡死。
        PublicId sellerAccount = payments.ensureSettlementAccount(requested.tenantId(), requested.sellerId(),
                PaymentQueryPort.SettlementPurpose.WALLET, payout.currency());
        SettlementCommand command = requested.escrowReleaseCommand(sellerAccount, payout, time.now(), traceId);
        SettlementSubmission submission = submit(command, traceId, requested);
        if (submission.outcome() == SettlementCommandPort.Outcome.REJECTED) {
            // 资金上下文拒绝：立刻退回可重试态，否则订单会永远停在"申请中"，钱既不放也不退。
            SecondhandOrder failed = requested.failSettlement(command.businessEventId(), supervision,
                    requested.orderState(), requested.version());
            commit(requested, failed, ACTION_RELEASE, supervision, traceId);
            return new Release(failed, submission);
        }
        return new Release(requested, submission);
    }

    /** 放款结果：推进后的订单与投递结果，供超时任务与 HTTP 适配器分别使用。 */
    private SecondhandFeeBreakdown calculateFees(PlaceSecondhandOrder command, Instant now) {
        return calculateFees(command.price(), command.tenantId(), command.buyerId(), now);
    }

    /**
     * 按给定货款价重算费用快照。下单与降价共用同一口径（费率政策 + 买家会员身份）——
     * 降价只允许发生在付款前，此时还没有资金按旧快照流出，必须同事务把快照刷新到新价，
     * 否则后续放款按旧价比例切款，卖家少收、平台多截留。
     */
    private SecondhandFeeBreakdown calculateFees(Money price, long tenantId, PublicId buyerId, Instant now) {
        if (feeSnapshots == null) {
            return new SecondhandFeeBreakdown(price, Money.ZERO_CNY, Money.ZERO_CNY,
                    price, price, Money.ZERO_CNY);
        }
        SecondhandGlobalSettings settings = secondhandSettings.find(tenantId)
                .map(SecondhandGlobalSettingRepository.Saved::settings)
                .orElseGet(SecondhandGlobalSettings::defaults);
        boolean member = memberships.findActive(tenantId, buyerId, now).isPresent();
        return SecondhandFeeCalculator.calculate(price, member, settings.feePolicy());
    }

    private void freezeFees(long tenantId, PublicId orderId, SecondhandFeeBreakdown fees, Instant now) {
        if (feeSnapshots == null) {
            return;
        }
        boolean inserted = feeSnapshots.insert(SecondhandFeeSnapshot.of(tenantId, orderId, fees, now));
        if (!inserted) {
            SecondhandFeeSnapshot existing = feeSnapshots.find(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("费用快照写入冲突但读取不到既有行: " + orderId));
            Invariant.check(existing.buyerTotal().equals(fees.buyerTotal())
                    && existing.sellerNet().equals(fees.sellerNet()), ErrorCode.CONFLICT,
                    "费用快照与既有记录不一致: " + orderId);
        }
    }

    // ------------------------------------------------------------------ 商品状态被动迁移
    //
    // 商品 state 是展示口径（ON_SALE/LOCKED/SOLD），订单状态机是权威事实。这些迁移在订单事务内
    // 同提交，CAS 失败（并发被卖家下架/另一单抢先）不抛错：订单已经成立/完成，商品展示态的一次
    // 并发漂移不应让资金状态机回滚。幂等——目标态已是终态或非期望态时直接跳过。

    /** 下单预占成功：ON_SALE → LOCKED，把商品从校内浏览收起直到付款/取消。 */
    private void lockListingOnReservation(SecondhandOrder order) {
        if (listings == null) {
            return;
        }
        listings.findByIdInTenant(order.listingId(), order.tenantId()).ifPresent(listing -> {
            if (listing.state() != SecondhandListing.State.ON_SALE) {
                return;
            }
            SecondhandListing locked = listing.lock(listing.state(), listing.version());
            listings.compareAndSet(locked, listing.state(), listing.version());
        });
    }

    /** 订单取消/关闭/未付款超时：LOCKED → ON_SALE，商品重新放回在售列表。 */
    private void releaseListingToOnSale(SecondhandOrder order) {
        if (listings == null) {
            return;
        }
        listings.findByIdInTenant(order.listingId(), order.tenantId()).ifPresent(listing -> {
            if (listing.state() != SecondhandListing.State.LOCKED) {
                return;
            }
            SecondhandListing released = listing.releaseToOnSale(listing.state(), listing.version());
            listings.compareAndSet(released, listing.state(), listing.version());
        });
    }

    /** 订单成交（确认收货或结算成功）：ON_SALE/LOCKED → SOLD，商品不再出现在在售列表。 */
    private void markListingSold(SecondhandOrder order) {
        if (listings == null) {
            return;
        }
        listings.findByIdInTenant(order.listingId(), order.tenantId()).ifPresent(listing -> {
            if (listing.state() != SecondhandListing.State.ON_SALE
                    && listing.state() != SecondhandListing.State.LOCKED) {
                return;
            }
            SecondhandListing sold = listing.markSold(listing.state(), listing.version());
            listings.compareAndSet(sold, listing.state(), listing.version());
        });
    }

    private record Release(SecondhandOrder order, SettlementSubmission submission) {
    }

    private SecondhandOrder closeTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder closed = order.close(system, order.orderState(), order.version());
        commit(order, closed, ACTION_CLOSE, system, traceId);
        reservations.release(order.listingId(), order.orderId(), "未付款超时关闭");
        releaseListingToOnSale(closed);
        notify(closed.sellerId(), closed, "secondhand.order.closed");
        return closed;
    }

    private SecondhandOrder cancelTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder cancelled = order.cancel(order.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                system, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, system, traceId);
        reservations.release(order.listingId(), order.orderId(), "卖家发货超时取消");
        releaseListingToOnSale(cancelled);
        submitRefundOfRegisteredTicket(cancelled, traceId);
        return cancelled;
    }

    private SecondhandOrder confirmReceiptTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder received = order.confirmReceipt(system, order.orderState(), order.version());
        commit(order, received, ACTION_RECEIPT, system, traceId);
        markListingSold(received);
        publish(EventKind.SECONDHAND_COMPLETED, received, traceId,
                new CompletedPayload(received.orderId(), received.buyerId(), received.sellerId(),
                        received.heldBalance().minor()));
        return received;
    }

    private SecondhandOrder approveRefundTimeout(SecondhandOrder order, Supervision system, String traceId) {
        // 按买家申请额退，而不是毛额：requestRefund 已把主张额冻结进 pendingRefundAmount。
        // 历史行/仲裁派生单该列为 NULL 时兜底退毛额（与旧行为一致），绝不超过可退余额。
        Money requested = order.pendingRefundAmount() != null
                ? order.pendingRefundAmount()
                : order.refundable();
        Money remaining = order.refundable();
        Money approvedAmount = requested.isGreaterThan(remaining) ? remaining : requested;
        if (!approvedAmount.isPositive()) {
            return order;
        }
        PublicId ticketId = identifiers.nextPublicId();
        SecondhandOrder approved = order.approveRefund(new SecondhandOrder.RefundTicket(ticketId, approvedAmount,
                "卖家未响应退款申请，系统自动通过"), system, order.orderState(), order.version());
        commit(order, approved, ACTION_REFUND_APPROVE, system, traceId);
        submit(approved.escrowRefundCommand(ticketId, approvedAmount, time.now(), traceId), traceId, approved);
        return approved;
    }

    /**
     * 为聚合已登记的在途退款投递命令：取消派生的退款没有"人工审核"那一步，工单号在 {@code cancel}
     * 迁移时就写进聚合了，命令只按登记的那张工单取——没有登记就不投，避免凭空多出一条退款。
     */
    private void submitRefundOfRegisteredTicket(SecondhandOrder order, String traceId) {
        PublicId ticketId = order.pendingRefundTicket();
        Money remaining = order.refundable();
        if (ticketId == null || !remaining.isPositive()) {
            return;
        }
        submit(order.escrowRefundCommand(ticketId, remaining, time.now(), traceId), traceId, order);
    }

    /** 投递结算命令：只有首次受理才广播 {@code settlement.requested}，重放不得产生第二条事件。 */
    private SettlementSubmission submit(SettlementCommand command, String traceId, SecondhandOrder order) {
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(), command.amount().minor()));
        }
        return new SettlementSubmission(command, outcome);
    }

    private SecondhandOrder load(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + orderId));
    }

    private ArbitrationCase requireCase(SecondhandOrder order, PublicId caseId) {
        return order.arbitration(caseId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("仲裁案不存在: " + caseId));
    }

    /**
     * 条件更新 + version CAS + 审计的唯一出口：期望态与期望版本取自调用方读到的那份快照，
     * 影响行数为 0 即并发失败，绝不退化成读—改—写。
     */
    private SecondhandOrder commit(SecondhandOrder before, SecondhandOrder next, String action, Supervision actor,
                                   String traceId) {
        if (!orders.compareAndSet(next, before.orderState(), before.version())) {
            SecondhandOrder current = load(next.tenantId(), next.orderId());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(action + " 条件更新失败，订单已被并发修改: "
                    + current.orderState() + "/v" + current.version());
        }
        audit.record(StateMove.of(action, before, next, actor, traceId));
        return next;
    }

    private void publish(EventKind kind, SecondhandOrder order, String traceId, Object payload) {
        events.publish(DomainEventEnvelope.of(kind, identifiers.nextPublicId().value(), order.orderId().value(),
                order.tenantId(), time.now(), traceId, payload));
    }

    private void notify(PublicId recipient, SecondhandOrder order, String templateKey) {
        notifications.notify(new NotificationPort.Notice(order.tenantId(), recipient, templateKey, order.orderId(),
                Map.of("orderNo", order.orderNo()), time.now()));
    }

    private void notifyBoth(SecondhandOrder order, String templateKey) {
        notify(order.buyerId(), order, templateKey);
        notify(order.sellerId(), order, templateKey);
    }

    private Supervision supervisionFor(ActiveTenant actor, String reason, String approvalRef) {
        Instant now = time.now();
        return actor.role().administrative()
                ? new Supervision(actor.actorId(), actor.role(), reason, requireApproval(approvalRef), now)
                : Supervision.byParty(actor.actorId(), actor.role(), reason, now);
    }

    private CursorPage<TimeoutTask> toTasks(CursorPage<SecondhandOrder> page, TimeoutKind kind,
                                            Function<SecondhandOrder, Instant> deadline) {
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
