package com.feige.v2.money.domain.payment;

/**
 * 支付渠道枚举。渠道 SDK/HTTP 细节留在 infrastructure 的 adapter 里，
 * 领域只关心"哪条通道、哪份商户号、账单口径"。
 */
public enum PaymentChannel {

    /** 微信主渠道。 */
    WECHAT("wechat"),
    /** 备用渠道：主渠道故障时由 DurableJob 重放切换。 */
    WECHAT_FALLBACK("wechat_fallback");

    private final String code;

    PaymentChannel(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static PaymentChannel fromCode(String code) {
        for (PaymentChannel channel : values()) {
            if (channel.code.equalsIgnoreCase(code) || channel.name().equalsIgnoreCase(code)) {
                return channel;
            }
        }
        throw new IllegalArgumentException("未知支付渠道: " + code);
    }
}
