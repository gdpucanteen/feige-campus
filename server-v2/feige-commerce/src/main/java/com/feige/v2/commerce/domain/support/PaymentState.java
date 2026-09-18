package com.feige.v2.commerce.domain.support;

import java.util.EnumSet;
import java.util.Set;

/**
 * 资金事实之一：渠道侧付款/退款进度。与 {@code TradeOrderState}、{@code TradeShippingState} 严格分离，
 * 旧实现把"已发货已退款"塞进同一个枚举值，导致任何新组合都要加新常量、状态白名单随之失配。
 */
public enum PaymentState {

    /** 尚无资金义务完成（含 0 元订单的永久状态）。 */
    UNPAID,
    /** 担保预授权成功，资金尚未实际捕获。 */
    AUTHORIZED,
    /** 实付完成，资金进入平台担保持有。 */
    PAID,
    /** 退款已申请、等待审核或仲裁裁决。 */
    REFUND_REQUESTED,
    /** 已部分退款，剩余资金仍在担保持有。 */
    REFUNDED_PARTIAL,
    /** 已全额退款，终态。 */
    REFUNDED_FULL;

    private static final Set<PaymentState> REFUNDED = EnumSet.of(REFUNDED_PARTIAL, REFUNDED_FULL);

    public boolean refunded() {
        return REFUNDED.contains(this);
    }

    public boolean fullyRefunded() {
        return this == REFUNDED_FULL;
    }

    /** 只有已经真实持款、且仍有可退余额的态才允许继续退款（含退款在途）。 */
    public boolean refundable() {
        return this == PAID || this == REFUNDED_PARTIAL || this == REFUND_REQUESTED;
    }

    public boolean capturesFunds() {
        return this == PAID || this == REFUNDED_PARTIAL || this == REFUNDED_FULL;
    }

    public boolean canMoveTo(PaymentState target) {
        return switch (this) {
            case UNPAID -> target == AUTHORIZED || target == PAID;
            case AUTHORIZED -> target == PAID || target == UNPAID;
            case PAID -> target == REFUND_REQUESTED || target == REFUNDED_PARTIAL || target == REFUNDED_FULL;
            case REFUND_REQUESTED -> target == PAID || target == REFUNDED_PARTIAL || target == REFUNDED_FULL;
            case REFUNDED_PARTIAL -> target == REFUND_REQUESTED || target == REFUNDED_PARTIAL
                    || target == REFUNDED_FULL;
            case REFUNDED_FULL -> false;
        };
    }
}
