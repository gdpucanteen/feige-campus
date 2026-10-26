package com.feige.v2.money.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 支付渠道的运行时注册表：当前每个渠道"用哪个网关/验签器、是否开放收款"的唯一活事实。
 *
 * <p>启动时由装配层从部署环境播种（{@link Source#ENV}）；后台保存凭据后由管理器
 * 原子换入新网关（{@link Source#DB}，覆盖环境装配）；启停开关只翻转 {@code enabled}
 * 并即时生效——停用不是"拆网关"，是"收款入口拒绝受理"（退款/查询链路不受开关影响）。
 *
 * <p>线程模型：swap/setEnabled 在同步块内整体替换不可变快照；读取走 volatile 引用，
 * 资金外呼路径上无锁。微信备用渠道（WECHAT_FALLBACK）共享微信网关——注册时自动带出。
 */
public final class RuntimeChannelRegistry {

    /** 当前渠道可用形态；{@code verifier} 可为 null（历史 MD5 渠道经独立端口，不路由）。 */
    public record RegisteredChannel(PaymentGatewayPort gateway, CallbackSignatureVerifier verifier,
                                    boolean enabled, Source source) {

        public RegisteredChannel {
            Objects.requireNonNull(gateway, "gateway");
            Objects.requireNonNull(source, "source");
        }
    }

    public enum Source {
        /** 部署环境装配（.env / application.yml）。 */
        ENV,
        /** 后台保险柜覆盖（payment_channel_config 解密构造）。 */
        DB
    }

    private volatile Map<PaymentChannel, RegisteredChannel> channels = Map.of();

    /** 播种/覆盖某渠道（整体原子替换快照副本）。 */
    public synchronized void register(PaymentChannel channel, PaymentGatewayPort gateway,
                                      CallbackSignatureVerifier verifier, boolean enabled, Source source) {
        Objects.requireNonNull(channel, "channel");
        Map<PaymentChannel, RegisteredChannel> next = new LinkedHashMap<>(channels);
        next.put(channel, new RegisteredChannel(gateway, verifier, enabled, source));
        if (channel == PaymentChannel.WECHAT) {
            // 备用渠道与主渠道共用同一网关与证书（MerchantRouting 同一口径），仅路由位不同。
            // 必须用 put 镜像：热换（后台保存新凭据）时 putIfAbsent 会把旧网关残留在别名位。
            next.put(PaymentChannel.WECHAT_FALLBACK,
                    new RegisteredChannel(gateway, verifier, enabled, source));
        }
        channels = Map.copyOf(next);
    }

    /** 只翻启停位（保留网关）；渠道未注册时按缺配置拒绝。 */
    public synchronized void setEnabled(PaymentChannel channel, boolean enabled) {
        RegisteredChannel current = channels.get(channel);
        if (current == null) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "渠道 " + channel + " 未装配任何凭据，先保存凭据再启用");
        }
        Map<PaymentChannel, RegisteredChannel> next = new LinkedHashMap<>(channels);
        next.put(channel, new RegisteredChannel(current.gateway(), current.verifier(), enabled,
                current.source()));
        if (channel == PaymentChannel.WECHAT) {
            RegisteredChannel fallback = next.get(PaymentChannel.WECHAT_FALLBACK);
            if (fallback != null) {
                next.put(PaymentChannel.WECHAT_FALLBACK,
                        new RegisteredChannel(fallback.gateway(), fallback.verifier(), enabled,
                                fallback.source()));
            }
        }
        channels = Map.copyOf(next);
    }

    public Optional<RegisteredChannel> channelOf(PaymentChannel channel) {
        RegisteredChannel registered = channels.get(channel);
        return Optional.ofNullable(registered);
    }

    /** 收款入口的可用性判定：有网关且开关开着。退款/查询链路用 {@link #gatewayOf}（不看开关）。 */
    public boolean isCollectable(PaymentChannel channel) {
        RegisteredChannel registered = channel == null ? null : channels.get(channel);
        return registered != null && registered.enabled();
    }

    /** 网关解析（供出站端口委托；未注册/空渠道返回空，由调用方按缺配置语义拒绝）。 */
    public Optional<PaymentGatewayPort> gatewayOf(PaymentChannel channel) {
        if (channel == null) {
            return Optional.empty();
        }
        PaymentChannel primary = channel == PaymentChannel.WECHAT_FALLBACK ? PaymentChannel.WECHAT : channel;
        return Optional.ofNullable(channels.get(primary)).map(RegisteredChannel::gateway);
    }

    public Map<PaymentChannel, RegisteredChannel> snapshot() {
        return channels;
    }
}
