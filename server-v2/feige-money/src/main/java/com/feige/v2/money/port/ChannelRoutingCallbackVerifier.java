package com.feige.v2.money.port;

import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 多渠道回调验签的路由组合器：按 {@link RawCallback} 的渠道把报文交给该渠道自己的验签器。
 *
 * <p>为什么路由在这里而不是在各个验签器里：每个渠道验签器只懂自己的协议
 * （微信 V3 的 RSA/AES-GCM、天阙的 MD5 排序签名），渠道内自查"渠道不匹配"只是防呆；
 * 真正的"这条报文归谁验"是装配期事实（哪个渠道配置了密钥），只有组合根知道。
 * 装配处按具体类型注入各渠道验签器后以 Map 交进来，本类不做任何协议判断。
 *
 * <p>未登记渠道的报文按 {@code CAPABILITY_NOT_CONFIGURED}（503）拒绝而不是
 * {@code Translation.reject}（400）：能力未装配与"报文签名非法"必须报不同的错，
 * 供应商按非 2xx 自动重试，配置补齐后重试自然恢复。
 */
public final class ChannelRoutingCallbackVerifier implements CallbackSignatureVerifier {

    private final Map<PaymentChannel, CallbackSignatureVerifier> routes;

    /** @param routes 渠道 → 该渠道的验签器；渠道键不得重复，至少一条路由 */
    public ChannelRoutingCallbackVerifier(Map<PaymentChannel, CallbackSignatureVerifier> routes) {
        Map<PaymentChannel, CallbackSignatureVerifier> copy = Map.copyOf(Objects.requireNonNull(routes, "routes"));
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("回调验签路由至少要有一条渠道");
        }
        copy.forEach((channel, verifier) -> {
            Objects.requireNonNull(channel, "渠道键");
            Objects.requireNonNull(verifier, "渠道验签器");
        });
        this.routes = copy;
    }

    @Override
    public Translation verify(RawCallback callback) {
        Objects.requireNonNull(callback, "callback");
        CallbackSignatureVerifier verifier = routes.get(callback.channel());
        if (verifier == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED
                    .of("渠道 " + callback.channel() + " 未装配回调验签，报文不进收件箱也不产生任何资金事实");
        }
        return verifier.verify(callback);
    }
}
