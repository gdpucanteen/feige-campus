package com.feige.v2.commerce.domain.trade;

import java.util.EnumSet;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 交易主流程事实（担保交易骨架）。付款、发货、担保、结算各自独立成轴，
 * 本枚举只回答"这单走到哪一步"，不再承担"钱在哪、货到哪"的表达责任。
 */
public enum TradeOrderState {

    /** 已开单，尚未锁定库存。 */
    CREATED,
    /** 库存已锁定，等待买家付款。 */
    RESERVED,
    /** 已付款（0 元订单不经过此态），等待卖家发货。 */
    PAID,
    /** 已发货，等待确认收货。 */
    SHIPPED,
    /** 交易完成（含 0 元免费送完成）。 */
    COMPLETED,
    /** 订单取消：可能仍需退款，退款进度看 paymentState。 */
    CANCELLED,
    /** 未成交关闭：库存已释放。 */
    CLOSED;

    private static final Set<TradeOrderState> TERMINAL = EnumSet.of(COMPLETED, CANCELLED, CLOSED);
    private static final Set<TradeOrderState> AWAITING_PAYMENT = EnumSet.of(CREATED, RESERVED);

    public boolean terminal() {
        return TERMINAL.contains(this);
    }

    public boolean awaitingPayment() {
        return AWAITING_PAYMENT.contains(this);
    }

    /** 已进入履约阶段：此后任何资金动作都必须有裁决依据。 */
    public boolean inFulfilment() {
        return this == PAID || this == SHIPPED;
    }

    public boolean canMoveTo(TradeOrderState target) {
        return switch (this) {
            case CREATED -> target == RESERVED || target == CANCELLED || target == CLOSED;
            case RESERVED -> target == PAID || target == SHIPPED || target == CANCELLED || target == CLOSED;
            case PAID -> target == SHIPPED || target == CANCELLED;
            case SHIPPED -> target == COMPLETED || target == CANCELLED;
            // 退款被卖家拒绝或买家主动撤销：CANCELLED 是"退款申请挂起"的暂态，申请被否定后
            // 交易回到"已付款待发货"。除 SecondhandOrder#rejectRefund / #withdrawRefund 外，
            // 没有任何迁移会从终态复活——取消/关闭入口仍以 terminal() 拒绝第二次终止。
            case CANCELLED -> target == PAID;
            case COMPLETED, CLOSED -> false;
        };
    }

    public TradeOrderState requireCanMoveTo(TradeOrderState target, String action) {
        if (!canMoveTo(target)) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(
                    action + " 非法：" + this + " → " + target);
        }
        return target;
    }
}
