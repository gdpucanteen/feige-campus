package com.feige.v2.money.domain.payment;

/**
 * 支付渠道枚举。渠道 SDK/HTTP 细节留在 infrastructure 的 adapter 里，
 * 领域只关心"哪条通道、哪份商户号、账单口径"。
 */
public enum PaymentChannel {

    /** 微信主渠道。 */
    WECHAT("wechat"),
    /** 备用渠道：主渠道故障时由 DurableJob 重放切换。 */
    WECHAT_FALLBACK("wechat_fallback"),
    /**
     * 天阙校园（历史聚合渠道）：出站走天阙统一下单（MD5 排序签名，{@code TianqueCodec}），
     * 回调是独立的历史协议入口（契约 {@code tianquePayCallback}，{@code x-provider-verification:
     * tianque-md5-signature}）。渠道出站网关接入前，本渠道只有回调半区
     * （{@code TianqueChannelGateway} 的出站方法显式拒绝）。
     */
    TIANQUE("tianque");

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
