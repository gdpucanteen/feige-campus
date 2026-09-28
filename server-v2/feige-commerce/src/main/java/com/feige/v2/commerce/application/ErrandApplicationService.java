package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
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
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.SettlementCommandPort;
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
 * 跑腿应用服务：骑手履约 + 结算命令投递。
 *
 * <p>骑手收益的资金出口只有一个——{@link SettlementCommandPort}。本类不出现任何"给骑手加钱"的语义：
 * 完成动作只固化收益金额并投递命令，是否入账由资金上下文的账本事实回答，回执再驱动
 * {@code settlementState}。因此重复完成、补偿重放、管理员重复操作最多产生同一条命令。
 *
 * <p>接单是并发最密集的动作：先复核骑手资质凭证，再由条件更新（{@code order_state = PAID AND version = ?}）
 * 决出唯一胜出者；落败方重新读到的订单已带骑手，翻译为 {@link ErrorCode#ERRAND_ALREADY_TAKEN}。
 */
public class ErrandApplicationService {

    static final String ACTION_PLACE = "errand.place";
    static final String ACTION_PAYMENT = "errand.payment-consumed";
    static final String ACTION_ACCEPT = "errand.accept";
    static final String ACTION_PICKED_UP = "errand.picked-up";
    static final String ACTION_DELIVERED = "errand.delivered";
    static final String ACTION_COMPLETE = "errand.complete";
    static final String ACTION_SETTLEMENT_SUBMIT = "errand.settlement-submit";
    static final String ACTION_SETTLEMENT_RECEIPT = "errand.settlement-receipt";
    static final String ACTION_DEBIT = "errand.rider-debit";
    static final String ACTION_CANCEL = "errand.cancel";
    static final String ACTION_EXPIRE = "errand.expire";
    static final String ACTION_REFUND_APPROVE = "errand.refund-approve";
    static final String ACTION_REFUND_RECEIPT = "errand.refund-receipt";
    static final String ACTION_ESCROW_RELEASE = "errand.escrow-release";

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
                                    UnitOfWork unitOfWork) {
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
            Money fee,
            String traceId) {
    }

    public record PaymentSucceededNotice(long tenantId, PublicId orderId, PublicId paymentId, Money paidAmount,
                                         String messageId, String traceId) {
    }

    /**
     * @param acceptedCountToday 由读模型提供，进入资质核验参与配额判断，不接受客户端自称"我才接了三单"
     */
    public record AcceptErrand(long tenantId, PublicId orderId, int acceptedCountToday, String traceId) {
    }

    public record RecordPickup(long tenantId, PublicId orderId, String evidenceReference, String note,
                               String traceId) {
    }

    public record RecordDelivery(long tenantId, PublicId orderId, String evidenceReference, String note,
                                 String traceId) {
    }

    public record CompleteErrand(long tenantId, PublicId orderId, String approvalRef, String reason, String traceId) {
    }

    public record CancelErrand(long tenantId, PublicId orderId, String approvalRef, String reason, String traceId) {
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
        /** 送达后用户未确认：到期强制完成并结算。 */
        DELIVERED_AUTO_COMPLETE,
        /** 结算命令已生成但未收到回执：按同一幂等键重投。 */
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

    // ------------------------------------------------------------------ 下单与支付

    public ErrandOrder placeOrder(PlaceErrandOrder command, ActiveTenant actor, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        actor.requireSameTenant(command.tenantId());
        Invariant.check(command.fee() != null && command.fee().isPositive(), ErrorCode.VALIDATION_FAILED,
                "跑腿费必须为正");

        return unitOfWork.inTransaction(() -> placeOrderInTx(command, actor, idempotencyKey));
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
                command.deliverToPoint(), command.fee(), now));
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

    /** 骑手抢单：资质复核 + 条件更新，只有一名骑手能成功。 */
    public ErrandOrder accept(AcceptErrand command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> acceptInTx(command, actor));
    }

    /** 接单整链（资质复核 + 条件更新 + 审计 + 事件 + 通知）一个工作单元。 */
    private ErrandOrder acceptInTx(AcceptErrand command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        ErrandOrder order = load(command.tenantId(), command.orderId());
        if (order.riderId() != null) {
            throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已有骑手接单: " + order.orderId());
        }
        Instant now = time.now();
        Invariant.check(!order.serviceWindowEnd().isBefore(now), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE,
                "服务时段已结束，不能再接单");
        RiderEligibility eligibility = riderEligibility.evaluate(new RiderEligibilityPort.Request(
                actor.actorId(), order.orderId(), order.campusId(), order.tenantId(), order.requiredRiderTier(),
                order.distanceMeters(), order.serviceWindowStart(), order.serviceWindowEnd(), now,
                command.acceptedCountToday()));
        // 接单时刻必须在资质凭证评估之后取证：凭证窗断言 paidAt ≤ evaluatedAt ≤ at——
        // 若先取 now 再评估，evaluatedAt 必然晚于 at，真实时钟下接单 100% 被拒（VC-157 实证；
        // 单测的冻结时钟让两者恒等，掩盖了此序）。
        Instant at = time.now();
        Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手接单", at);
        ErrandOrder accepted = order.accept(new ErrandOrder.RiderAcceptance(actor.actorId(), at), eligibility,
                rider, order.orderState(), order.version());
        if (!orders.compareAndSet(accepted, ErrandOrderState.PAID, order.version())) {
            // CAS 失败：重新读取，若已被他人抢走就给出准确语义，否则按并发冲突让调用方重试。
            ErrandOrder current = load(order.tenantId(), order.orderId());
            if (current.riderId() != null) {
                throw ErrorCode.ERRAND_ALREADY_TAKEN.of("订单已被其他骑手抢先接单");
            }
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("接单条件更新失败，请重试: " + current.orderState()
                    + "/v" + current.version());
        }
        audit.record(StateMove.of(ACTION_ACCEPT, order, accepted, rider, command.traceId()));
        publish(EventKind.ERRAND_ACCEPTED, accepted, command.traceId(),
                new AcceptedPayload(accepted.orderId(), accepted.riderId(), accepted.publisherId(),
                        accepted.tenantId()));
        notify(accepted.publisherId(), accepted, "errand.order.accepted");
        return accepted;
    }

    public ErrandOrder markPickedUp(RecordPickup command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        ErrandOrder order = load(command.tenantId(), command.orderId());
        Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手取货", time.now());
        ErrandOrder pickedUp = order.markPickedUp(new ErrandOrder.DeliveryProof(command.evidenceReference(),
                command.note(), time.now()), rider, order.orderState(), order.version());
        commit(order, pickedUp, ACTION_PICKED_UP, rider, command.traceId());
        notify(order.publisherId(), pickedUp, "errand.order.picked-up");
        return pickedUp;
    }

    public ErrandOrder markDelivered(RecordDelivery command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        ErrandOrder order = load(command.tenantId(), command.orderId());
        Supervision rider = Supervision.byParty(actor.actorId(), actor.role(), "骑手送达", time.now());
        ErrandOrder delivered = order.markDelivered(new ErrandOrder.DeliveryProof(command.evidenceReference(),
                command.note(), time.now()), rider, order.orderState(), order.version());
        commit(order, delivered, ACTION_DELIVERED, rider, command.traceId());
        publish(EventKind.ERRAND_DELIVERED, delivered, command.traceId(),
                new DeliveredPayload(delivered.orderId(), delivered.riderId(), command.evidenceReference()));
        notify(order.publisherId(), delivered, "errand.order.delivered");
        return delivered;
    }

    /**
     * 完成订单并投递骑手收益结算命令。
     *
     * <p>已完成订单的重复调用不推进状态，只按订单上固化的收益金额与幂等键重建同一条命令，
     * 由资金上下文唯一索引判重；因此进程在"状态已改、命令未投递"处崩溃也可安全恢复。
     */
    public CompletionResult complete(CompleteErrand command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> {
            Objects.requireNonNull(command, "command");
            ErrandOrder order = load(command.tenantId(), command.orderId());
            Supervision supervision = supervisionFor(actor, reason(command.reason(), "用户确认完成"),
                    command.approvalRef());
            return completeInternal(order, supervision, command.traceId());
        });
    }

    /**
     * 完成 + 结算的内部入口：状态迁移与命令投递分两步，中间崩溃由
     * {@link TimeoutKind#SETTLEMENT_SUBMIT} 按同一幂等键重投。
     */
    private CompletionResult completeInternal(ErrandOrder order, Supervision supervision, String traceId) {
        if (order.orderState() == ErrandOrderState.COMPLETED) {
            return new CompletionResult(order, submitEarning(order, supervision, traceId));
        }
        ErrandOrder completed = order.complete(policy.riderEarning(order.fee()), supervision, order.orderState(),
                order.version());
        commit(order, completed, ACTION_COMPLETE, supervision, traceId);
        publish(EventKind.ERRAND_SETTLEMENT_DUE, completed, traceId,
                new SettlementDuePayload(completed.orderId(), completed.riderId(), completed.riderEarning().minor()));
        return new CompletionResult(completed, submitEarning(completed, supervision, traceId));
    }

    /** 结算命令投递（幂等键 {@code <orderId>:RIDER_EARNING}）。资金上下文拒绝时立刻退回可重试态。 */
    private SettlementSubmission submitEarning(ErrandOrder order, Supervision supervision, String traceId) {
        revalidateRiderBeforeSettlement(order);
        PublicId riderAccount = payments.settlementAccountOf(order.tenantId(), order.riderId());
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
        ErrandOrder cancelled = order.cancel(order.abortsIntoRefund() ? identifiers.nextPublicId() : null,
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
        ErrandOrder order = load(command.tenantId(), command.orderId());
        Money penalty = policy.riderBreachPenalty(order.fee());
        Supervision supervision = supervisionFor(actor, reason(command.reason(), "骑手违约回退"),
                requireApproval(command.approvalRef()));
        ErrandOrder expired = order.declareRiderDefault(penalty,
                order.abortsIntoRefund() ? identifiers.nextPublicId() : null, supervision, order.orderState(),
                order.version());
        commit(order, expired, ACTION_EXPIRE, supervision, command.traceId());
        submitRemainingRefund(expired, supervision, command.traceId());
        if (penalty.isPositive()) {
            submit(expired.debitCommand(payments.settlementAccountOf(expired.tenantId(), expired.riderId()),
                    time.now(), command.traceId()), supervision, expired, command.traceId());
        }
        notify(expired.publisherId(), expired, "errand.rider.defaulted");
        return expired;
    }

    public SettlementSubmission approveRefund(ApproveRefund command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> approveRefundInTx(command, actor));
    }

    /**
     * 管理员强制放款（跑腿侧 {@code FORCE_RELEASE_ESCROW}）：对已完成订单按聚合固化的收益金额
     * 重投骑手收益结算命令，幂等键与正常完成同一条（{@code <orderId>:RIDER_EARNING}）——
     * 资金侧唯一索引保证重复放款不产生第二条入账，重复调用回 DUPLICATE。
     *
     * <p>订单未完成时没有"担保可放"：骑手收入只随完成动作固化（{@code complete}），
     * 让管理员把未完成订单放出去的正确入口是 FORCE_COMPLETE，这里按状态迁移拒绝并点名，
     * 不做"顺手帮你完成"的越权代操作。
     */
    public SettlementSubmission releaseEarning(ReleaseEarning command, ActiveTenant actor) {
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            ErrandOrder order = load(command.tenantId(), command.orderId());
            if (order.orderState() != ErrandOrderState.COMPLETED) {
                throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("跑腿订单未完成，没有可放款的担保收益: "
                        + order.orderState() + "（强制完成请使用 FORCE_COMPLETE）");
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
        // 命令按聚合登记的工单取，而不是按调用方这次传进来的那个：审核入口的 ticketId 来自后台，
        // 直接用它等于让调用方自己决定"这是第几笔退款"（P0-F）。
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
     * 骑手以本人身份抢单：{@code AcceptErrand.acceptedCountToday} <b>由本方法从订单事实算出</b>。
     *
     * <p>{@link AcceptErrand} 的注释就写着"不接受客户端自称我才接了三单"，V1 正是靠请求体里的计数
     * 绕开配额。交付层要能少写一处判定就少一处能写错的地方，所以配额计数放在这里而不是 Controller：
     * 日窗口由 {@link RiderServiceDay} 给出（口径与其类注释一致），计数走
     * {@link ErrandOrderRepository#countAcceptedBetween}，租户与骑手两个条件都取自服务端签发的
     * {@link ActiveTenant}，客户端无法覆盖任何一个。
     *
     * <p>判定本身（资质、CAS、时段）仍然全部留在 {@link #accept} 与聚合里，本方法不复制任何规则。
     */
    public ErrandOrder acceptOwnOrder(PublicId orderId, ActiveTenant actor, String traceId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(actor, "actor");
        Instant now = time.now();
        RiderServiceDay day = RiderServiceDay.containing(now);
        int acceptedToday = orders.countAcceptedBetween(actor.tenantId(), actor.actorId(), day.from(), day.to());
        return accept(new AcceptErrand(actor.tenantId(), orderId, acceptedToday, traceId), actor);
    }

    // ------------------------------------------------------------------ 只读用例

    /**
     * {@code GET /errand/orders}：我发布的 / 我接的。
     *
     * <p>租户与当事人一律取自服务端签发的 {@link ActiveTenant}，请求参数里没有任何字段能指到别人名下；
     * 契约的 {@code state} 过滤在端口层就没有谓词位置（见 {@link ErrandOrderRepository#findPageByParty}），
     * 交付层遇到该参数只能显式失败，不能静默忽略。
     */
    public CursorPage<ErrandOrder> listMine(ActiveTenant actor, ListErrands query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        return orders.findPageByParty(query.role(), actor.tenantId(), actor.actorId(), query.cursor(), query.limit());
    }

    /**
     * 骑手接单广场（{@code GET /errand/orders/open}）：本校 {@code PAID 且无骑手} 的订单池。
     *
     * <p>任何登录用户可读：接单资格（骑手资质、时段、配额）只在 {@code accept} 时裁决，
     * 广场只负责"发现"，提前按资质过滤会让"还未建档的骑手"永远看不到自己能接的单。
     * 谓词三条件（租户 + PAID + 无骑手）在仓储层进 {@code WHERE}，本类不做事后过滤——
     * 事后过滤等于先把别人的订单读出来再丢掉。
     */
    public CursorPage<ErrandOrder> openPool(ActiveTenant actor, String cursor, int limit) {
        Objects.requireNonNull(actor, "actor");
        return orders.findOpenPool(actor.tenantId(), cursor, ListErrands.pageSize(limit));
    }

    /**
     * 跑腿订单列表查询：角色视角 + 游标 + 页大小（契约 {@code limit} 为 1~100）。
     *
     * <p>{@code GET /errand/riders/me/eligibility} 不在本类：那条读的是"我这个骑手"而不是"我的订单"，
     * 已由 {@code RiderApplicationService.myEligibility} 承担，两处口径（当日已接单量）同走
     * {@link RiderServiceDay} 与 {@link ErrandOrderRepository#countAcceptedBetween}。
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
            case DELIVERED_AUTO_COMPLETE -> toTasks(orders.findDeliveredBefore(
                    now.minus(timeouts.autoConfirmAfterShipment()), query.cursor(), query.limit()), kind,
                    order -> timeouts.autoConfirmDeadline(order.deliveredAt()));
            case SETTLEMENT_SUBMIT -> toTasks(orders.findAwaitingSettlementBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> order.completedAt() == null ? null
                            : order.completedAt().plus(policy.settlementRetryDelay()));
        };
    }

    public Optional<ErrandOrder> applyTimeout(TimeoutTask task, String traceId) {
        Objects.requireNonNull(task, "task");
        ErrandOrder order = load(task.tenantId(), task.orderId());
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "timeout:" + task.kind().name(), task.kind().name() + ":" + order.orderId().value(), time.now());
        OrderTimeoutPolicy timeouts = policy.timeouts();
        return switch (task.kind()) {
            case PAYMENT_TIMEOUT -> order.orderState() == ErrandOrderState.CREATED
                    && timeouts.paymentExpired(order.createdAt(), time)
                    ? Optional.of(expire(order, system, traceId)) : Optional.empty();
            case ACCEPTANCE_TIMEOUT -> order.orderState() == ErrandOrderState.PAID && order.riderId() == null
                    && timeouts.acceptanceExpired(order.paidAt(), time)
                    ? Optional.of(expire(order, system, traceId)) : Optional.empty();
            case DELIVERED_AUTO_COMPLETE -> order.orderState() == ErrandOrderState.DELIVERED
                    && timeouts.autoConfirmDue(order.deliveredAt(), time)
                    ? Optional.of(completeInternal(order, system, traceId).order()) : Optional.empty();
            case SETTLEMENT_SUBMIT -> order.orderState() == ErrandOrderState.COMPLETED
                    && order.settlementState() != SettlementState.SETTLED
                    ? Optional.of(replaySettlement(order, system, traceId)) : Optional.empty();
        };
    }

    // ------------------------------------------------------------------ 私有

    private ErrandOrder expire(ErrandOrder order, Supervision system, String traceId) {
        ErrandOrder expired = order.expire(order.abortsIntoRefund() ? identifiers.nextPublicId() : null, system,
                order.orderState(), order.version());
        commit(order, expired, ACTION_EXPIRE, system, traceId);
        submitRemainingRefund(expired, system, traceId);
        notifyBroadcast(expired, "errand.order.expired");
        return expired;
    }

    /**
     * 为聚合已登记的在途退款投递命令。原来这里每次现造一个新工单号（{@code identifiers.nextPublicId()}），
     * 幂等键跟着变 ⇒ 同一条超时重跑一次就多投一条退款（P0-F 的跑腿侧）。
     * 没有登记工单就不投：那笔钱要么还没被审核通过，要么本来就已经有一条命令在路上。
     */
    private void submitRemainingRefund(ErrandOrder order, Supervision supervision, String traceId) {
        PublicId ticketId = order.pendingRefundTicket();
        Money remaining = order.refundable();
        if (ticketId == null || !remaining.isPositive()) {
            return;
        }
        submit(order.refundCommand(ticketId, remaining, time.now(), traceId), supervision, order, traceId);
    }

    private SettlementSubmission submit(SettlementCommand command, Supervision supervision, ErrandOrder order,
                                        String traceId) {
        SettlementCommandPort.Outcome outcome = settlements.submit(command);
        if (outcome == SettlementCommandPort.Outcome.ACCEPTED) {
            publish(EventKind.SETTLEMENT_REQUESTED, order, traceId, new SettlementRequestedPayload(
                    command.businessEventId(), command.kind().name(), command.aggregateId(),
                    command.amount().minor()));
        } else if (outcome == SettlementCommandPort.Outcome.REJECTED && command.kind()
                == SettlementCommand.SettlementKind.RIDER_DEBIT) {
            // 违约扣回被拒不影响用户退款：退款命令已独立投递，这里只留下审计事实供人工跟进。
            audit.record(StateMove.of(ACTION_DEBIT, order, order, supervision, traceId));
        }
        return new SettlementSubmission(command, outcome);
    }

    /**
     * 入账前再次核验骑手资质：V1 只在接单时校验一次，被封禁的骑手可以靠历史消息补偿把收益刷进去。
     * 这里只拦"骑手身份已不成立"（停用/封禁/校园变更），拒绝后订单保持
     * {@code SETTLEMENT_REQUESTED}，由超时任务持续重投，等待人工复核，钱不会静默丢失。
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
