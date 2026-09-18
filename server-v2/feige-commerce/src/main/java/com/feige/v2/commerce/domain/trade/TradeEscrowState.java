package com.feige.v2.commerce.domain.trade;

/**
 * 担保资金所处位置：钱在平台手里、可以放款了、还是已经出去了。
 * 独立成轴是为了让"绕过担保直接退款"在数据层就无从表达。
 */
public enum TradeEscrowState {

    /** 无担保资金（0 元订单的永久状态）。 */
    NONE,
    /** 平台持有买家实付资金。 */
    HELD,
    /** 买家已收货或系统到期自动确认，具备放款条件。 */
    RELEASE_READY,
    /** 已放款给卖家，终态。 */
    RELEASED,
    /** 已全额退款给买家，终态。 */
    REFUNDED;

    public boolean holdsFunds() {
        return this == HELD || this == RELEASE_READY;
    }

    public boolean settled() {
        return this == RELEASED || this == REFUNDED;
    }

    /** 资金一旦离开平台（放款或全额退款）不得回流到本订单的担保态。 */
    public boolean canMoveTo(TradeEscrowState target) {
        return switch (this) {
            case NONE -> target == HELD;
            case HELD -> target == RELEASE_READY || target == REFUNDED;
            case RELEASE_READY -> target == RELEASED || target == REFUNDED;
            case RELEASED, REFUNDED -> false;
        };
    }
}
