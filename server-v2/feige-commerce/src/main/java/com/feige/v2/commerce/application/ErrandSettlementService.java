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

import static com.feige.v2.commerce.application.ErrandApplicationService.*;

/**
 * 跑腿应用服务「settlement」簇（R-14 拆分，行为不变）。
 * <p>非 Spring Bean：由 {@link ErrandApplicationService} 构造器内部装配；
 * 事务/幂等/状态机/事件/异常码与拆分前逐字一致，公开方法由门面同名委托。
 */
final class ErrandSettlementService extends ErrandServiceSupport {

    private final ErrandApplicationService owner;

    ErrandSettlementService(ErrandApplicationService owner) {
        super(owner);
        this.owner = owner;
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


    public SettlementSubmission approveRefund(ApproveRefund command, ActiveTenant actor) {
        return unitOfWork.inTransaction(() -> approveRefundInTx(command, actor));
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
        ErrandOrder refunded = order.confirmRefund(new ErrandOrder.RefundTicket(receipt.ticketId(),
                receipt.refundedAmount(), "退款到账回执"), channel, order.orderState(), order.version());
        commit(order, refunded, ACTION_REFUND_RECEIPT, channel, receipt.traceId());
        idempotency.complete(scopedKey, refunded.orderId(), time.now());
        notify(refunded.publisherId(), refunded, "errand.refund.final");
        return refunded;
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
}
