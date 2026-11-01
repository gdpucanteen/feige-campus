package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.TradeApplicationService.ApproveRefund;
import com.feige.v2.commerce.application.TradeApplicationService.CancelOrder;
import com.feige.v2.commerce.application.TradeApplicationService.CloseOrder;
import com.feige.v2.commerce.application.TradeApplicationService.CompletedPayload;
import com.feige.v2.commerce.application.TradeApplicationService.ConfirmReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.RefundFinalPayload;
import com.feige.v2.commerce.application.TradeApplicationService.RefundReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.RejectRefund;
import com.feige.v2.commerce.application.TradeApplicationService.Reprice;
import com.feige.v2.commerce.application.TradeApplicationService.RepriceResult;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ReturnGoods;
import com.feige.v2.commerce.application.TradeApplicationService.SettlementReceipt;
import com.feige.v2.commerce.application.TradeApplicationService.SettlementRequestedPayload;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ShippedPayload;
import com.feige.v2.commerce.application.TradeApplicationService.TimeoutTask;
import com.feige.v2.commerce.application.TradeApplicationService.WithdrawRefund;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.domain.trade.PriceChange;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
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
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手订单生命周期写路径（R-14 第二刀：从 {@link TradeApplicationService} 抽出）。
 *
 * <p><b>边界</b>：本类只承载"已经在工作单元里"的方法体（{@code *InTx}）与其私有辅助；**事务边界仍在
 * 门面** {@link TradeApplicationService} 的 public 方法上（{@code unitOfWork.inTransaction(...)}），
 * 本类不引用 {@code UnitOfWork}，因此不会出现"新类自己开事务"的语义漂移。
 *
 * <p><b>共享辅助</b>：{@link #load}/{@link #commit}/{@link #notify}/{@link #notifyBoth}/
 * {@link #publish}/{@link #submit}/{@link #supervisionFor}/{@link #reason}/{@link #requireApproval}
 * 为包内共享（仲裁服务 {@link SecondhandArbitrationService} 复用），可见性从 private 降为包内，
 * 方法体逐行未变。类本身是门面包内装配的非 Spring 协作者，避免代理语义变化。
 */
final class SecondhandOrderService {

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
    static final String ACTION_REFUND_REJECT = "secondhand.refund-reject";
    static final String ACTION_REFUND_WITHDRAW = "secondhand.refund-withdraw";
    static final String ACTION_REFUND_RECEIPT = "secondhand.refund-receipt";
    static final String ACTION_RELEASE = "secondhand.escrow-release";
    static final String ACTION_SETTLEMENT_RECEIPT = "secondhand.settlement-receipt";
    static final String ACTION_CANCEL = "secondhand.cancel";
    static final String ACTION_CLOSE = "secondhand.close";
    static final String ACTION_REPRICE = "secondhand.reprice";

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
    private final StudentVerificationSnapshotPort verifications;
    private final SecondhandGlobalSettingRepository secondhandSettings;
    private final SecondhandMembershipEntitlementRepository memberships;
    private final SecondhandFeeSnapshotRepository feeSnapshots;
    private final SecondhandListingRepository listings;

    /** 可选（退款申请结果埋点）：默认 noop，纯交易单测环境零感知；装配期由门面转发注入。 */
    private volatile V2Metrics metrics = V2Metrics.noop();

    // 成长体系积分/信用分接线（2026-10-25）：默认 noop，纯交易单测零感知；装配期由门面转发注入。
    volatile com.feige.v2.kernel.growth.GrowthEventPort growth =
            com.feige.v2.kernel.growth.GrowthEventPort.NOOP;

    SecondhandOrderService(SecondhandOrderRepository orders,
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
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.secondhandSettings = secondhandSettings;
        this.memberships = memberships;
        this.feeSnapshots = feeSnapshots;
        this.listings = listings;
    }

    void setMetrics(V2Metrics metrics) {
        this.metrics = metrics == null ? V2Metrics.noop() : metrics;
    }

    // ------------------------------------------------------------------ 下单与支付

    void requireCertifiedBuyer(ActiveTenant actor) {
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

    /** 下单整链（幂等占有 + 订单 + 库存预占 + 两次 CAS + 审计）一个工作单元。 */
    SecondhandOrder placeOrderInTx(PlaceSecondhandOrder command, ActiveTenant actor,
                                   IdempotencyKey idempotencyKey) {
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_PLACE);
        // 只取客户端提交的字段：卖家/标题/价格是服务端按商品事实派生的快照，
        // 卖家改标题不应让同一把幂等键的弱网重试变成 409。
        String fingerprint = RequestFingerprint.of(command.tenantId(), command.listingId(),
                command.buyerId(), command.price(), command.quantity(),
                command.pickupAddress(), command.remark());
        Instant now = time.now();
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的下单仍在执行中，请稍后以同一键重试");
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            return load(existing.get().tenantId(), existing.get().resultId());
        }
        PublicId orderId = identifiers.nextPublicId();
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                        command.tenantId(), ACTION_PLACE, orderId, now, null, fingerprint)),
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
     * 只登记事实、不迁移任何状态：同一 {@code messageId} 重投不会刷出第二条审计（按 messageId 占键）。
     * 不在此处自动退款——退款金额与工单口径由运营裁决，回调私自发起退款会绕过退款闸与仲裁态约束。
     */
    SecondhandOrder recordOrphanedPayment(PaymentSucceededNotice notice, SecondhandOrder order) {
        String scopedKey = ACTION_PAYMENT + ":" + notice.messageId();
        String fingerprint = RequestFingerprint.of(notice.messageId(), notice.tenantId(), notice.orderId(),
                notice.paymentId(), notice.paidAmount());
        Optional<IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            return order;
        }
        if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, notice.paymentId(),
                order.tenantId(), ACTION_PAYMENT_ORPHAN, order.orderId(), time.now(), null, fingerprint))) {
            return order;
        }
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "payment.succeeded:" + notice.messageId(), notice.messageId(), time.now());
        audit.record(StateMove.of(ACTION_PAYMENT_ORPHAN, order, order, channel, notice.traceId()));
        idempotency.complete(scopedKey, order.orderId(), time.now());
        return order;
    }

    /** 支付事件消费整链（幂等占有 + 事实复核 + 状态 CAS + 预占消耗 + 审计）一个工作单元。 */
    SecondhandOrder consumePaymentSucceededInTx(PaymentSucceededNotice notice) {
        SecondhandOrder order = load(notice.tenantId(), notice.orderId());
        String scopedKey = ACTION_PAYMENT + ":" + notice.messageId();
        String fingerprint = RequestFingerprint.of(notice.messageId(), notice.tenantId(), notice.orderId(),
                notice.paymentId(), notice.paidAmount());
        Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.EVENT_ALREADY_CONSUMED,
                    "同一支付事件正在被其他消费者处理");
            RequestFingerprint.requireSame(existing.get(), fingerprint);
            return load(order.tenantId(), order.orderId());
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, notice.paymentId(),
                        order.tenantId(), ACTION_PAYMENT, order.orderId(), time.now(), null, fingerprint)),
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

    /** 发货整链（CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    SecondhandOrder shipInTx(ShipOrder command, ActiveTenant actor) {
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

    /** 确认收货整链（CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    SecondhandOrder confirmReceiptInTx(ConfirmReceipt command, ActiveTenant actor) {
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
        onSecondhandCompleted(received);
        return received;
    }

    /**
     * 二手成交成长体系接线：确认收货（人工或自动）→ 卖家 +10 积分。
     *
     * <p>状态机 CAS 保证订单只会从 SHIPPED 迁到 COMPLETED 一次；重放/重复确认由领域层拒绝，
     * 不在这里做额外幂等键。放款（release）是资金动作不是成交事件，不重复加分。
     * 注：原"二手成交 +1 信用分"随 user_credit（V115）整体下线，这里只保留积分接线。
     */
    private void onSecondhandCompleted(SecondhandOrder order) {
        growth.awardPoints(order.sellerId(), "SECONDHAND_DEAL", "secondhand:" + order.orderId().value());
    }

    /** 退货登记整链（CAS + 审计）一个工作单元。 */
    SecondhandOrder returnGoodsInTx(ReturnGoods command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "卖家确认收到退货", command.approvalRef());
        SecondhandOrder returned = order.markReturned(supervision, order.orderState(), order.version());
        commit(order, returned, ACTION_RETURN, supervision, command.traceId());
        return returned;
    }

    /** 用户订单视图的费用快照（只读；历史无快照返回 empty，不按当前费率补算）。 */
    java.util.Optional<com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot> feeSnapshot(
            long tenantId, com.feige.v2.kernel.id.PublicId orderId) {
        if (feeSnapshots == null) return java.util.Optional.empty();
        return feeSnapshots.find(tenantId, orderId);
    }

    // ------------------------------------------------------------------ 退款

    /** 退款申请整链（CAS + 审计 + 通知）一个工作单元。 */
    SecondhandOrder requestRefundInTx(RequestRefund command, ActiveTenant actor) {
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

    /** 退款审核整链（CAS + 审计 + 命令投递 + Outbox 事件 + 通知）一个工作单元。 */
    SettlementSubmission approveRefundInTx(ApproveRefund command, ActiveTenant actor) {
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

    /**
     * 卖家拒绝退款申请（CAS + 审计 + 通知买家）一个工作单元。
     *
     * <p>拒绝后订单回到"已付款待发货"：钱从未离开担保户，因此不产生任何退款命令；
     * 超时自动审批按付款态扫描，落库后再也看不到这条申请。买家可改金额重提或发起仲裁。
     */
    SecondhandOrder rejectRefundInTx(RejectRefund command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "卖家拒绝退款申请"), null);
        SecondhandOrder rejected = order.rejectRefund(command.reason(), supervision, order.orderState(),
                order.version());
        commit(order, rejected, ACTION_REFUND_REJECT, supervision, command.traceId());
        notify(rejected.buyerId(), rejected, "secondhand.refund.rejected");
        return rejected;
    }

    /** 买家撤销退款申请（CAS + 审计 + 通知卖家）一个工作单元；已投出的退款命令不可撤销。 */
    SecondhandOrder withdrawRefundInTx(WithdrawRefund command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, "买家撤销退款申请", null);
        SecondhandOrder withdrawn = order.withdrawRefund(null, supervision, order.orderState(), order.version());
        commit(order, withdrawn, ACTION_REFUND_WITHDRAW, supervision, command.traceId());
        notify(withdrawn.sellerId(), withdrawn, "secondhand.refund.withdrawn");
        return withdrawn;
    }

    /** 退款回执整链（幂等占有 + CAS + 审计 + Outbox 事件 + 通知）一个工作单元。 */
    SecondhandOrder confirmRefundInTx(RefundReceipt receipt) {
        SecondhandOrder order = load(receipt.tenantId(), receipt.orderId());
        if (order.paymentState() != PaymentState.REFUND_REQUESTED) {
            return order;
        }
        String scopedKey = ACTION_REFUND_RECEIPT + ":" + receipt.messageId();
        String fingerprint = RequestFingerprint.of(receipt.messageId(), receipt.tenantId(), receipt.orderId(),
                receipt.ticketId(), receipt.refundedAmount());
        Optional<IdempotentCommandRepository.Claim> seen = idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            return order;
        }
        Invariant.check(idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey,
                        policy.systemOperatorId(), order.tenantId(), ACTION_REFUND_RECEIPT, order.orderId(),
                        time.now(), null, fingerprint)),
                ErrorCode.EVENT_ALREADY_CONSUMED, "退款回执正在被其他消费者处理");
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                "refund.succeeded:" + receipt.messageId(), receipt.messageId(), time.now());
        SecondhandOrder refunded = order.confirmRefund(new SecondhandOrder.RefundTicket(receipt.ticketId(),
                receipt.refundedAmount(), "退款到账回执"), channel, order.orderState(), order.version());
        commit(order, refunded, ACTION_REFUND_RECEIPT, channel, receipt.traceId());
        idempotency.complete(scopedKey, refunded.orderId(), time.now());
        // 全额退款意味着交易不再履行：把商品从 LOCKED 放回在售并释放预占。
        // 取消/关闭路径早已这么做；退款路径此前漏了，卖家会永久失去这件商品。
        // 与取消/关闭同一出口，保证三态（取消/关闭/全额退款）行为一致。
        if (refunded.orderState() == TradeOrderState.CANCELLED
                && refunded.paymentState() == PaymentState.REFUNDED_FULL) {
            returnReservation(order, "退款完成");
            releaseListingToOnSale(refunded);
        }
        publish(EventKind.SECONDHAND_REFUND_FINAL, refunded, receipt.traceId(),
                new RefundFinalPayload(refunded.orderId(), refunded.buyerId(), refunded.paymentState().name(),
                        refunded.refundedAmount().minor()));
        notify(refunded.buyerId(), refunded, "secondhand.refund.final");
        return refunded;
    }

    // ------------------------------------------------------------------ 放款与结算回执

    /** 放款（先申请担保放款，必要时追加平台佣金收入腿）；供门面 releaseEscrow 与超时任务复用。 */
    Release release(SecondhandOrder order, Supervision supervision, String traceId) {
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

    /** 结算回执（CAS 推进 + 审计）一个工作单元：失败退回可重试态必须与回执同提交。 */
    SecondhandOrder recordSettlementResultInTx(SettlementReceipt receipt) {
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

    /** 取消整链（CAS + 审计 + 库存归还 + 在途退款命令投递）一个工作单元。 */
    SecondhandOrder cancelInTx(CancelOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "取消订单"), command.approvalRef());
        SecondhandOrder cancelled = order.cancel(order.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                supervision, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, supervision, command.traceId());
        returnReservation(order, "订单取消");
        releaseListingToOnSale(cancelled);
        submitRefundOfRegisteredTicket(cancelled, command.traceId());
        return cancelled;
    }

    /** 关闭整链（CAS + 审计 + 库存归还）一个工作单元。 */
    SecondhandOrder closeInTx(CloseOrder command, ActiveTenant actor) {
        SecondhandOrder order = load(command.tenantId(), command.orderId());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "关闭未成交订单"),
                command.approvalRef());
        SecondhandOrder closed = order.close(supervision, order.orderState(), order.version());
        commit(order, closed, ACTION_CLOSE, supervision, command.traceId());
        returnReservation(order, "订单关闭");
        releaseListingToOnSale(closed);
        return closed;
    }

    /** 改价整链（CAS + 审计 + 费用快照重算 + 降价通知）一个工作单元。 */
    RepriceResult repriceInTx(Reprice command, ActiveTenant actor) {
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

    // ------------------------------------------------------------------ 超时处理

    /**
     * 超时处理整链（条件复核 + CAS + 审计 + 库存/退款/放款侧写）一个工作单元：
     * 人工推进过则干净跳过，绝不把调度器的迟到处理覆盖到新状态上。
     */
    Optional<SecondhandOrder> applyTimeoutInTx(TimeoutTask task, String traceId) {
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
            case AUTO_RELEASE -> order.orderState() == TradeOrderState.COMPLETED
                    && order.escrowState() == TradeEscrowState.RELEASE_READY
                    && order.settlementState() == SettlementState.NOT_SETTLED
                    && order.receivedAt() != null
                    && !time.now().isBefore(order.receivedAt().plus(java.time.Duration.ofDays(7)))
                    && !order.refundInFlight()
                    ? Optional.of(release(order, system, traceId).order()) : Optional.empty();
        };
    }

    // ------------------------------------------------------------------ 私有辅助

    /** 放款结果：推进后的订单与投递结果，供超时任务与 HTTP 适配器分别使用。 */
    record Release(SecondhandOrder order, SettlementSubmission submission) {
    }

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

    /**
     * 订单终止时的库存归还：未付款/未消费走 {@code release}；付款后预约已 CONSUMED，
     * 走 {@code restoreConsumed}。两者都是状态 CAS，重复调用不会重复加库存。
     *
     * <p>只归还库存还不够：{@link #releaseListingToOnSale} 负责把 LOCKED 商品放回在售，
     * 两者必须同一出口调用，否则会出现"在售但库存 0"或"库存 1 但商品不可见"的半修状态。
     */
    private void returnReservation(SecondhandOrder order, String reason) {
        if (!reservations.release(order.listingId(), order.orderId(), reason)) {
            reservations.restoreConsumed(order.listingId(), order.orderId(), reason);
        }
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

    private SecondhandOrder closeTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder closed = order.close(system, order.orderState(), order.version());
        commit(order, closed, ACTION_CLOSE, system, traceId);
        returnReservation(order, "未付款超时关闭");
        releaseListingToOnSale(closed);
        notify(closed.sellerId(), closed, "secondhand.order.closed");
        return closed;
    }

    private SecondhandOrder cancelTimeout(SecondhandOrder order, Supervision system, String traceId) {
        SecondhandOrder cancelled = order.cancel(order.cancelsIntoRefund() ? identifiers.nextPublicId() : null,
                system, order.orderState(), order.version());
        commit(order, cancelled, ACTION_CANCEL, system, traceId);
        returnReservation(order, "卖家发货超时取消");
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
        onSecondhandCompleted(received);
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
    SettlementSubmission submit(SettlementCommand command, String traceId, SecondhandOrder order) {
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(), command.amount().minor()));
        }
        return new SettlementSubmission(command, outcome);
    }

    SecondhandOrder load(long tenantId, PublicId orderId) {
        return orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + orderId));
    }

    /**
     * 条件更新 + version CAS + 审计的唯一出口：期望态与期望版本取自调用方读到的那份快照，
     * 影响行数为 0 即并发失败，绝不退化成读—改—写。
     */
    SecondhandOrder commit(SecondhandOrder before, SecondhandOrder next, String action, Supervision actor,
                           String traceId) {
        if (!orders.compareAndSet(next, before.orderState(), before.version())) {
            SecondhandOrder current = load(next.tenantId(), next.orderId());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(action + " 条件更新失败，订单已被并发修改: "
                    + current.orderState() + "/v" + current.version());
        }
        audit.record(StateMove.of(action, before, next, actor, traceId));
        return next;
    }

    void publish(EventKind kind, SecondhandOrder order, String traceId, Object payload) {
        events.publish(DomainEventEnvelope.of(kind, identifiers.nextPublicId().value(), order.orderId().value(),
                order.tenantId(), time.now(), traceId, payload));
    }

    void notify(PublicId recipient, SecondhandOrder order, String templateKey) {
        notifications.notify(new NotificationPort.Notice(order.tenantId(), recipient, templateKey, order.orderId(),
                Map.of("orderNo", order.orderNo()), time.now()));
    }

    void notifyBoth(SecondhandOrder order, String templateKey) {
        notify(order.buyerId(), order, templateKey);
        notify(order.sellerId(), order, templateKey);
    }

    Supervision supervisionFor(ActiveTenant actor, String reason, String approvalRef) {
        Instant now = time.now();
        return actor.role().administrative()
                ? new Supervision(actor.actorId(), actor.role(), reason, requireApproval(approvalRef), now)
                : Supervision.byParty(actor.actorId(), actor.role(), reason, now);
    }

    static String reason(String provided, String fallback) {
        return provided == null || provided.isBlank() ? fallback : provided;
    }

    static String requireApproval(String approvalRef) {
        return Invariant.requireText(approvalRef, ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                "管理员强制操作必须携带审批引用");
    }
}
