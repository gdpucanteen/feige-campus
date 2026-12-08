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


    /** 资金 worker 的异步拒绝回执：订单保持 REFUND_REQUESTED，只落订单级审计事实。 */
    public ErrandOrder refundRejected(RefundRejection rejection) {
        Objects.requireNonNull(rejection, "rejection");
        Invariant.requireNonNull(rejection.ticketId(), ErrorCode.VALIDATION_FAILED, "退款被拒回执缺少工单号");
        Invariant.requireText(rejection.businessEventId(), ErrorCode.VALIDATION_FAILED,
                "退款被拒回执缺少 businessEventId");
        return unitOfWork.inTransaction(() -> refundRejectedInTx(rejection));
    }


    private ErrandOrder refundRejectedInTx(RefundRejection rejection) {
        ErrandOrder order = load(rejection.tenantId(), rejection.orderId());
        if (order.paymentState() != PaymentState.REFUND_REQUESTED) {
            return order;
        }
        Invariant.check(rejection.ticketId().equals(order.pendingRefundTicket()),
                ErrorCode.VALIDATION_FAILED, "退款被拒回执工单与在途工单不一致");
        Invariant.check(order.refundEventId(rejection.ticketId()).equals(rejection.businessEventId()),
                ErrorCode.VALIDATION_FAILED, "退款被拒回执幂等键与在途工单不一致");
        Supervision channel = Supervision.bySystem(policy.systemOperatorId(),
                reason(rejection.reason(), "跑腿退款被拒"), rejection.businessEventId(), time.now());
        String action = overRetryWindow(order)
                ? ACTION_REFUND_REJECTED_OVER_WINDOW : ACTION_REFUND_REJECTED;
        audit.record(StateMove.of(action, order, order, channel, rejection.traceId()));
        // 拒绝回执不代表退款终态：订单仍是 REFUND_REQUESTED，资金任务会按原幂等键重试。
        // 告知发单人“处理中/平台介入”，但不能把渠道拒绝伪装成退款完成或最终失败。
        notify(order.publisherId(), order, "errand.refund.failed");
        return order;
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
        compensateRiderIfPickedUp(order, cancelled, supervision, command.traceId());
        if (command.closeKind() == ErrandCloseKind.ADMIN_CANCEL) {
            // 管理端人工终止会改变双方履约/资金预期；用户本人主动取消则不制造冗余自通知。
            notifyBroadcast(cancelled, "errand.order.admin-cancelled");
        }
        return cancelled;
    }


    /**
     * 来源失效联动（V155）：来源二手交易已全额退款时，收口它叫出来的跑腿单。
     *
     * <p>政策边界（刻意保守，理由见审查报告 §6.3）：
     * <ul>
     *   <li><b>未支付 / 已付但没人接单</b>：直接关单（{@link ErrandCloseKind#SOURCE_INVALIDATED}），
     *       钱按既有 {@link #submitRemainingRefund} 同一顺手退回——这两档"货一次都没动过"，
     *       自动退款不存在争议；</li>
     *   <li><b>已接单但还没取货（{@code ACCEPTED}）</b>：关单并退款，骑手这一趟不结算一分钱——
     *       货还在卖家手上，买家反悔取消这笔交易，这一趟本来就没发生（owner 2026-11-10 口径：
     *       "配送员是没有钱拿的"）。</li>
     *   <li><b>已取货及之后（合票代收 / 平台垫付）</b>：允许关单，但必须同时给骑手补偿——
     *       钱本来就不在本单收，终止不会重复退款；补偿按 50%/2 元下限/全单上限入账
     *       （owner 2026-11-14，替换 2026-11-10 的"只提醒不关单"）。</li>
     *   <li><b>已取货及之后（普通自付）</b>：仍<b>不</b>关单，只广播提醒。这类单没有可扣的
     *       运费口径，强关等于把成本静默转嫁给骑手，必须人工处置。</li>
     * </ul>
     *
     * <p>幂等靠两件事：同一来源最多一张在途（发起时的同源去重闸），关单后的单是终态、
     * 再被通知时直接返回 0；因此重复回执不会重复投退款。
     */
    public int invalidateSource(long tenantId, PublicId sourceOrderId, String traceId) {
        Objects.requireNonNull(sourceOrderId, "sourceOrderId");
        return unitOfWork.inTransaction(() -> invalidateSourceInTx(tenantId, sourceOrderId, traceId));
    }


    private int invalidateSourceInTx(long tenantId, PublicId sourceOrderId, String traceId) {
        Optional<ErrandOrder> latest = orders.findLatestBySource(tenantId,
                ErrandOrder.ErrandSource.SECONDHAND_ORDER, sourceOrderId);
        if (latest.isEmpty()) {
            return 0;
        }
        ErrandOrder order = latest.get();
        if (order.orderState().terminal()) {
            return 0;
        }
        ErrandOrderState state = order.orderState();
        boolean neverStarted = state == ErrandOrderState.UNPAID
                || (state == ErrandOrderState.PAID && order.riderId() == null)
                // 已接单、还没取货：货没离开卖家，这一趟没有发生（owner 2026-11-10）
                || state == ErrandOrderState.ACCEPTED;
        if (!neverStarted && !order.coveredBySource() && !order.sellerAdvance()) {
            // 普通自付单、骑手已在履约：没有可扣的运费口径，留下事实等人工处置（报告 §6.3）。
            notifyBroadcast(order, "errand.source-refunded-pending");
            return 0;
        }
        // owner 2026-11-14：合票代收 / 平台垫付的单已取货也自动终止——钱不是本单收的，
        // 终止不会出现"同一笔钱退两次"，骑手那一趟改用补偿入账（见 compensateRiderIfPickedUp）。
        Supervision system = Supervision.bySystem(policy.systemOperatorId(),
                "source-invalidated:" + sourceOrderId.value(),
                "SECONDHAND_REFUNDED:" + sourceOrderId.value(), time.now());
        try {
            ErrandOrder closed = order.cancel(ErrandCloseKind.SOURCE_INVALIDATED,
                    order.abortsIntoRefund() ? identifiers.nextPublicId() : null,
                    system, state, order.version());
            commit(order, closed, ACTION_CANCEL, system, traceId);
            submitRemainingRefund(closed, system, traceId);
            compensateRiderIfPickedUp(order, closed, system, traceId);
            notifyBroadcast(closed, "errand.source-invalidated");
            return 1;
        } catch (V2Exception race) {
            if (race.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                throw race;
            }
            // 骑手在同一瞬间抢到了这张单：让"人已经在跑"的事实赢，绝不用一次关单失败
            // 连坐买家的退款回执（退款是钱的事，比停一张单更要紧）。
            notifyBroadcast(load(tenantId, order.orderId()), "errand.source-refunded-pending");
            return 0;
        }
    }


    /**
     * 已取货后终止给骑手补偿（owner 2026-11-14）：只有"钱不是骑手这一单自己收"的
     * 代收 / 垫付单才补；未取货或普通自付单一分不补。
     *
     * <p>补的是"这一趟已经跑了一半"的劳动力，所以按 50% 应得收入、最低 2 元、上限本单全款，
     * 走与正常结算同一账本（{@code RIDER_EARNING} + {@code :RIDER_COMPENSATION} 幂等键），
     * 不给现金、不手工转账。买家取消（退款端扣）与平台/卖家原因（垫付池出）在资金上
     * 都表现为担保/垫付账户出账；本链路不对卖家发起任何追款。
     */
    private void compensateRiderIfPickedUp(ErrandOrder before, ErrandOrder closed, Supervision supervision,
                                           String traceId) {
        if (!before.compensatesRiderOnCancel()) {
            return;
        }
        Money compensation = riderCompensationOf(before);
        if (!compensation.isPositive()) {
            return;
        }
        submitRiderCompensation(closed, compensation, traceId);
        audit.record(StateMove.of(ACTION_RIDER_COMPENSATION, before, closed, supervision, traceId));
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
