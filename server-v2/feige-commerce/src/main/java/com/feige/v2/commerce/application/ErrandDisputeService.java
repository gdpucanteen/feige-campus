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
 * 跑腿应用服务「dispute」簇（R-14 拆分，行为不变）。
 * <p>非 Spring Bean：由 {@link ErrandApplicationService} 构造器内部装配；
 * 事务/幂等/状态机/事件/异常码与拆分前逐字一致，公开方法由门面同名委托。
 */
final class ErrandDisputeService extends ErrandServiceSupport {

    private final ErrandApplicationService owner;

    ErrandDisputeService(ErrandApplicationService owner) {
        super(owner);
        this.owner = owner;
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
            // 争议事实写不进去就等于这次开单没有发生过：订单态已经推进，必须由本次事务一起失败，
            // 否则留下"订单在异议中、争议行却是上一轮的 RESOLVED"的分叉（uk_errand_dispute_order_kind
            // 让同一单同一类只有一行，insert 返回 false 即撞在这一行上）。
            Invariant.check(disputes.insert(disputed.dispute(), order.orderId(), order.tenantId(),
                            "AWAITING_CONFIRMATION"),
                    ErrorCode.CONFLICT, "该订单的异议事实已存在，不能重复开单");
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
            Invariant.check(disputes.insert(disputed.dispute(), order.orderId(), order.tenantId(), "POST_SALE"),
                    ErrorCode.CONFLICT, "该订单的售后争议事实已存在，不能重复开单");
            publish(EventKind.ERRAND_DISPUTE_OPENED, disputed, command.traceId(),
                    new DisputePayload(order.orderId(), actor.actorId(), command.category(), true));
            // 售后争议与履约期争议是两轮不同的对方待办；独立模板键避免按“模板键+订单”去重时
            // 吞掉此前履约期争议已发出的通知。
            notify(order.riderId(), disputed, "errand.dispute.post-sale.opened");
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
            notifyBroadcast(resolved, "errand.dispute.resolved");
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
            notifyBroadcast(restored, "errand.dispute.postsale.resolved");
            return restored;
        });
    }


    /**
     * 裁决/售后"支持用户"时的退款工单号：只有订单当前确实可退<b>且没有在途工单</b>才登记新号，
     * 否则返回 null（{@link #submitRemainingRefund} 会跳过）。可退判定含 {@code REFUND_REQUESTED}，
     * 所以"在途"也算可退——此刻 mint 新号会把 {@code pendingRefundTicket} 换掉，同一笔担保资金
     * 就有了两个出账身份（聚合侧同一口径的守卫在 {@code ErrandOrder#refundCommand}）。
     * 未付款/已退清的订单没有退款要派生，聚合侧"支持用户必须带工单"的约束只在可退时成立。
     */
    private PublicId refundTicketFor(boolean upholdUser, ErrandOrder order) {
        return upholdUser && order.paymentState().refundable() && order.pendingRefundTicket() == null
                ? identifiers.nextPublicId() : null;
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
}
