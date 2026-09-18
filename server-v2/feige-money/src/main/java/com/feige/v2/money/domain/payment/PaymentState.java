package com.feige.v2.money.domain.payment;

import java.util.Set;

/**
 * 支付订单状态机。迁移只在 {@link PaymentOrder} 的条件更新里发生，非法迁移一律
 * {@code PAYMENT_STATE_TRANSITION_DENIED}；CLOSED/FAILED 之后到达的"渠道已收款"事实
 * 不允许被静默改写为 PAID，必须走补偿工单。
 */
public enum PaymentState {

    /** 已创建，尚未向渠道下单。 */
    CREATED,
    /** 渠道已预授权/已下单，等待用户完成支付。 */
    AUTHORIZED,
    /** 已收到渠道确认收款，账本已落 capture 分录。 */
    PAID,
    /** 支付失败（用户取消、渠道拒绝）。 */
    FAILED,
    /** 超时或人工关闭，未产生资金事实。 */
    CLOSED,
    /** 部分退款，仍可继续退。 */
    REFUNDED_PARTIAL,
    /** 全额退款，终态。 */
    REFUNDED_FULL;

    public boolean isFinal() {
        return this == FAILED || this == CLOSED || this == REFUNDED_FULL;
    }

    /** 已经真实收到资金、可以退款的形态。 */
    public boolean holdsFunds() {
        return this == PAID || this == REFUNDED_PARTIAL;
    }

    /** 还可以向渠道下单/支付的形态。 */
    public boolean payable() {
        return this == CREATED || this == AUTHORIZED;
    }

    public Set<PaymentState> allowedTargets() {
        return switch (this) {
            case CREATED -> Set.of(AUTHORIZED, PAID, FAILED, CLOSED);
            case AUTHORIZED -> Set.of(PAID, FAILED, CLOSED);
            case PAID -> Set.of(REFUNDED_PARTIAL, REFUNDED_FULL);
            case REFUNDED_PARTIAL -> Set.of(REFUNDED_PARTIAL, REFUNDED_FULL);
            case FAILED, CLOSED, REFUNDED_FULL -> Set.of();
        };
    }

    public boolean canTransitionTo(PaymentState target) {
        return target != null && allowedTargets().contains(target);
    }
}
