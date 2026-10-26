package com.feige.v2.money.port;

import java.util.Objects;

import com.feige.v2.money.config.RuntimeChannelRegistry;

/**
 * 注册表背书的回调验签端口：按报文渠道解析"当前"验签器（环境播种或后台保险柜换入）。
 * 未注册渠道返回未验证结论（交付层按 400/503 拒收，供应商自动重试）——绝不因为
 * "注册表暂时没有这一渠道"而放宽验签。
 */
public final class RegistryBackedCallbackVerifier implements CallbackSignatureVerifier {

    private final RuntimeChannelRegistry registry;

    public RegistryBackedCallbackVerifier(RuntimeChannelRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public Translation verify(RawCallback callback) {
        // 空报文/未装配渠道与旧拒绝式桩同语义：抛 CAPABILITY_NOT_CONFIGURED（交付层按
        // 契约映射 400/503，供应商自动重试），绝不以"未验证结论"软化拒绝。
        if (callback == null) {
            throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of("空回调报文");
        }
        RuntimeChannelRegistry.RegisteredChannel registered =
                registry.snapshot().get(callback.channel());
        if (registered == null || registered.verifier() == null) {
            throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "渠道 " + callback.channel() + " 未装配验签器（凭据缺失或已停用）");
        }
        return registered.verifier().verify(callback);
    }
}
