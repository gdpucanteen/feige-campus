package com.feige.common.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 支付状态枚举 — 替代PaymentServiceImpl中的魔法数字
 * 0=待支付, 1=已支付, 3=退款中, 4=已退款, 5=已提现, 6=已关单
 */
@Getter
@AllArgsConstructor
public enum PayState {
    PENDING(0, "待支付"),
    PAID(1, "已支付"),
    REFUNDING(3, "退款中"),
    REFUNDED(4, "已退款"),
    TRANSFERRED(5, "已提现"),
    /**
     * 已关单（超时未支付本地关单终态）— D3-12/P2-12:
     * 过期 PENDING 支付单经商户侧关单后置为此态，防止无限期锁死二手预订/跑腿认领。
     * 关单前已调用微信 closeOrder 确认渠道侧不可能再支付；
     * handlePaySuccess 仅允许 PENDING→PAID 的 CAS 跃迁，迟到回调不会命中 CLOSED。
     */
    CLOSED(6, "已关单");

    private final int code;
    private final String desc;

    public static PayState fromCode(int code) {
        for (PayState state : values()) {
            if (state.code == code) return state;
        }
        return PENDING;
    }
}
