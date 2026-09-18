package com.feige.v2.commerce.domain.errand;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 跑腿主流程事实轴。付款/结算各自独立成轴（复用 {@code PaymentState}、{@code SettlementState}），
 * 因此"已送达但骑手收益未入账""已取消且已扣回"这类组合不再需要造复合常量。
 */
public enum ErrandOrderState {

    /** 已下单，等待支付。 */
    CREATED,
    /** 已支付，等待骑手接单。 */
    PAID,
    /** 已被接单（CAS 保证只有一个骑手）。 */
    ACCEPTED,
    /** 已取货。 */
    PICKED_UP,
    /** 已送达，等待用户确认完成。 */
    DELIVERED,
    /** 已完成并进入结算。 */
    COMPLETED,
    /** 已取消（含骑手违约回退）。 */
    CANCELLED,
    /** 已过期：无人接单或骑手爽约，资金必须退回。 */
    EXPIRED;

    public boolean terminal() {
        return this == COMPLETED || this == CANCELLED || this == EXPIRED;
    }

    public boolean accepted() {
        return this == ACCEPTED || this == PICKED_UP || this == DELIVERED || this == COMPLETED;
    }

    public boolean inFulfilment() {
        return this == ACCEPTED || this == PICKED_UP || this == DELIVERED;
    }

    public boolean canMoveTo(ErrandOrderState target) {
        return switch (this) {
            case CREATED -> target == PAID || target == CANCELLED || target == EXPIRED;
            case PAID -> target == ACCEPTED || target == CANCELLED || target == EXPIRED;
            case ACCEPTED -> target == PICKED_UP || target == CANCELLED || target == EXPIRED;
            case PICKED_UP -> target == DELIVERED || target == CANCELLED;
            case DELIVERED -> target == COMPLETED || target == CANCELLED;
            case COMPLETED, CANCELLED, EXPIRED -> false;
        };
    }

    public ErrandOrderState requireCanMoveTo(ErrandOrderState target, String action) {
        if (!canMoveTo(target)) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(action + " 非法：" + this + " → " + target);
        }
        return target;
    }
}
