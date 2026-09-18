package com.feige.v2.commerce.domain.trade;

/**
 * 物流事实轴。与付款/结算互不覆盖，因此"已发货未付款""已收货已退款"这类组合可被精确表达。
 */
public enum TradeShippingState {

    NOT_SHIPPED,
    SHIPPED,
    RECEIVED,
    /** 货已退回卖家：这是全额退款的物理前提。 */
    RETURNED;

    public boolean shippedOrLater() {
        return this != NOT_SHIPPED;
    }

    public boolean received() {
        return this == RECEIVED;
    }

    /** 退货：买家未签收直接拒收退回，或签收后退回，都必须在物流轴上留下事实。 */
    public boolean canMoveTo(TradeShippingState target) {
        return switch (this) {
            case NOT_SHIPPED -> target == SHIPPED;
            case SHIPPED -> target == RECEIVED || target == RETURNED;
            case RECEIVED -> target == RETURNED;
            case RETURNED -> false;
        };
    }
}
