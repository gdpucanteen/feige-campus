package com.feige.common.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 支付状态枚举 — 替代PaymentServiceImpl中的魔法数字
 * 0=待支付, 1=已支付, 3=退款中, 4=已退款, 5=已提现
 */
@Getter
@AllArgsConstructor
public enum PayState {
    PENDING(0, "待支付"),
    PAID(1, "已支付"),
    REFUNDING(3, "退款中"),
    REFUNDED(4, "已退款"),
    TRANSFERRED(5, "已提现");

    private final int code;
    private final String desc;

    public static PayState fromCode(int code) {
        for (PayState state : values()) {
            if (state.code == code) return state;
        }
        return PENDING;
    }
}
