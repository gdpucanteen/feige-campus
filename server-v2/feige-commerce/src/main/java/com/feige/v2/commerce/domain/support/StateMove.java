package com.feige.v2.commerce.domain.support;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 一次状态迁移的审计事实：五轴状态的前后值全部保留，使"发货后为什么会被退款""这笔放款谁批的"
 * 可以直接由 {@code trade_order_move} 表回答，而不需要从日志里反推。
 *
 * <p>适配器必须与聚合的 CAS 更新同事务写入，否则出现状态已变、审计缺失的窗口。
 */
public record StateMove(
        String aggregateType,
        PublicId aggregateId,
        long tenantId,
        String action,
        String orderStateFrom,
        String orderStateTo,
        String paymentStateFrom,
        String paymentStateTo,
        String shippingStateFrom,
        String shippingStateTo,
        String escrowStateFrom,
        String escrowStateTo,
        String settlementStateFrom,
        String settlementStateTo,
        PublicId operatorId,
        ActorRole operatorRole,
        String reason,
        String approvalRef,
        Instant at,
        long toVersion,
        String traceId) {

    public StateMove {
        aggregateType = Invariant.requireText(aggregateType, ErrorCode.VALIDATION_FAILED, "审计缺少聚合类型");
        aggregateId = Objects.requireNonNull(aggregateId, "aggregateId");
        action = Invariant.requireText(action, ErrorCode.VALIDATION_FAILED, "审计记录必须写明动作");
        reason = Invariant.requireText(reason, ErrorCode.VALIDATION_FAILED, "审计记录必须写明原因");
        operatorId = Objects.requireNonNull(operatorId, "operatorId");
        operatorRole = Objects.requireNonNull(operatorRole, "operatorRole");
        at = Objects.requireNonNull(at, "at");
        if (orderStateFrom == null || orderStateTo == null || paymentStateFrom == null || paymentStateTo == null
                || settlementStateFrom == null || settlementStateTo == null) {
            throw ErrorCode.VALIDATION_FAILED.of("审计必须覆盖 order/payment/settlement 三轴前后值");
        }
        if (toVersion < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("审计记录的迁移后版本非法: " + toVersion);
        }
    }

    /** 由迁移前后的聚合快照构造，保证审计值直接取自状态机而不是调用方的口头描述。 */
    public static StateMove of(String action, StateAxes before, StateAxes after, Supervision supervision,
                               String traceId) {
        return new StateMove(after.aggregateType(), after.aggregateId(), after.tenantId(), action,
                axis(before, StateAxes.AXIS_ORDER), axis(after, StateAxes.AXIS_ORDER),
                axis(before, StateAxes.AXIS_PAYMENT), axis(after, StateAxes.AXIS_PAYMENT),
                axis(before, StateAxes.AXIS_SHIPPING), axis(after, StateAxes.AXIS_SHIPPING),
                axis(before, StateAxes.AXIS_ESCROW), axis(after, StateAxes.AXIS_ESCROW),
                axis(before, StateAxes.AXIS_SETTLEMENT), axis(after, StateAxes.AXIS_SETTLEMENT),
                supervision.operatorId(), supervision.role(), supervision.reason(), supervision.approvalRef(),
                supervision.at(), after.version(), traceId);
    }

    /** 该次迁移是否改变了任一状态轴；未改变的重放只记幂等痕迹，不伪装成状态变化。 */
    public boolean changedAnything() {
        return !orderStateFrom.equals(orderStateTo) || !paymentStateFrom.equals(paymentStateTo)
                || !settlementStateFrom.equals(settlementStateTo)
                || !Objects.equals(shippingStateFrom, shippingStateTo)
                || !Objects.equals(escrowStateFrom, escrowStateTo);
    }

    private static String axis(StateAxes axes, String axis) {
        return axes.axes().get(axis);
    }
}
