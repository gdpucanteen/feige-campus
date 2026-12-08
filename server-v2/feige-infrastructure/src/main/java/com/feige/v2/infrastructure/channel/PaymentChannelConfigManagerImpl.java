package com.feige.v2.infrastructure.channel;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.config.PaymentChannelConfigManager;
import com.feige.v2.money.config.RuntimeChannelRegistry;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentChannelConfigStore;
import com.feige.v2.money.port.PaymentGatewayPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 凭据保险柜管理面的实现：保存即"验证材料 → 构造网关/验签器 → 加密落库 → 原子热换"。
 *
 * <p>安全语义（接口契约的兑现处）：
 * <ul>
 *   <li>材料验证复用网关/验签器构造器——PEM/密钥解析失败在保存时抛 {@code VALIDATION_FAILED}，
 *       现网装配与库中密文都保持原状，坏材料永远进不了保险柜；</li>
 *   <li>「仅开关行」：环境已装配的渠道只翻开关时，落一行空束密文（{} 的密文）——开关状态
 *       重启不丢，凭据仍只在部署环境；</li>
 *   <li>解密失败（密钥轮换/AAD 不符）fail-closed 到环境装配并在状态视图点名，绝不带着
 *       空网关假装可用；</li>
 *   <li>状态只回尾缀掩码（非机密标识）与"是否已配置"（机密字段恒 null）。</li>
 * </ul>
 */
public final class PaymentChannelConfigManagerImpl implements PaymentChannelConfigManager {

    private static final Logger log = LoggerFactory.getLogger(PaymentChannelConfigManagerImpl.class);

    /** 网关构造所需的非机密参数（来自部署环境；回调地址/超时与拓扑耦合，不属于保险柜）。 */
    public record GatewayBuildParams(
            String wechatNotifyUrl, String wechatRefundNotifyUrl,
            String wechatBaseUrl, Duration connectTimeout, Duration readTimeout, int maxRetries,
            String tianqueNotifyUrl, String tianqueTrmIp) {
    }

    /** 环境装配的脱敏状态（仅非机密标识的尾缀；机密字段恒 null）。 */
    public record EnvPresence(boolean wechatConfigured, String wechatAppIdTail, String wechatMchIdTail,
                              boolean tianqueConfigured, String tianqueOrgIdTail, String tianqueAppidTail) {
    }

    private final PaymentChannelConfigStore store;
    private final EncryptedChannelBundleCodec codec;
    private final RuntimeChannelRegistry registry;
    private final GatewayBuildParams params;
    private final EnvPresence envPresence;
    private final TimeProvider time;
    /** 解密失败说明（按渠道）；空=当前无解密障碍。只在 reload/save 时写。 */
    private final Map<PaymentChannel, String> decryptFailures = new ConcurrentHashMap<>();

    public PaymentChannelConfigManagerImpl(PaymentChannelConfigStore store,
                                           EncryptedChannelBundleCodec codec,
                                           RuntimeChannelRegistry registry,
                                           GatewayBuildParams params,
                                           EnvPresence envPresence,
                                           TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.params = Objects.requireNonNull(params, "params");
        this.envPresence = Objects.requireNonNull(envPresence, "envPresence");
        this.time = Objects.requireNonNull(time, "time");
    }

    // ------------------------------------------------------------------ 保存

    @Override
    public ChannelConfigReceipt saveWechat(WechatCredentialBundle bundle, String updatedBy) {
        Objects.requireNonNull(bundle, "bundle");
        requireField(bundle.appId(), "appId");
        requireField(bundle.merchantId(), "merchantId");
        requireField(bundle.certificateSerial(), "certificateSerial");
        requireField(bundle.apiV3KeyBase64(), "apiV3Key");
        requireField(bundle.merchantPrivateKeyPem(), "merchantPrivateKeyPem");
        requireField(bundle.platformCertificatePem(), "platformCertificatePem");

        ChannelParts parts = buildWechatParts(bundle);
        Map<String, String> plaintext = new LinkedHashMap<>();
        plaintext.put("appId", bundle.appId().trim());
        plaintext.put("merchantId", bundle.merchantId().trim());
        plaintext.put("certificateSerial", bundle.certificateSerial().trim());
        plaintext.put("apiV3KeyBase64", bundle.apiV3KeyBase64().trim());
        plaintext.put("merchantPrivateKeyPem", bundle.merchantPrivateKeyPem().trim());
        plaintext.put("platformCertificatePem", bundle.platformCertificatePem().trim());
        return persistAndSwap(PaymentChannel.WECHAT, parts, plaintext, updatedBy);
    }

    @Override
    public ChannelConfigReceipt saveTianque(TianqueCredentialBundle bundle, String updatedBy) {
        Objects.requireNonNull(bundle, "bundle");
        requireField(bundle.orgId(), "orgId");
        requireField(bundle.gatewayUrl(), "gatewayUrl");
        requireField(bundle.appid(), "appid");
        requireField(bundle.merchantPrivateKeyPem(), "merchantPrivateKeyPem");
        requireField(bundle.platformPublicKeyPem(), "platformPublicKeyPem");

        ChannelParts parts = buildTianqueParts(bundle);
        Map<String, String> plaintext = new LinkedHashMap<>();
        plaintext.put("orgId", bundle.orgId().trim());
        plaintext.put("gatewayUrl", bundle.gatewayUrl().trim());
        plaintext.put("appid", bundle.appid().trim());
        plaintext.put("merchantPrivateKeyPem", bundle.merchantPrivateKeyPem().trim());
        plaintext.put("platformPublicKeyPem", bundle.platformPublicKeyPem().trim());
        return persistAndSwap(PaymentChannel.TIANQUE, parts, plaintext, updatedBy);
    }

    private ChannelConfigReceipt persistAndSwap(PaymentChannel channel, ChannelParts parts,
                                                Map<String, String> plaintext, String updatedBy) {
        byte[] ciphertext = codec.encrypt(channel, plaintext);
        long expected = store.findByChannel(channel).map(PaymentChannelConfigStore.ChannelConfigEntry::version)
                .orElse(-1L);
        PaymentChannelConfigStore.ChannelConfigEntry saved = store.save(
                PaymentChannelConfigStore.ChannelConfigEntry.initial(channel, true, ciphertext, updatedBy,
                        time.now()),
                expected);
        registry.register(channel, parts.gateway(), parts.verifier(), true, RuntimeChannelRegistry.Source.DB);
        decryptFailures.remove(channel);
        log.info("支付渠道 {} 凭据已更新并热生效（v{}，操作者标识已落库）", channel, saved.version());
        return new ChannelConfigReceipt(channel, true, RuntimeChannelRegistry.Source.DB, saved.version());
    }

    // ------------------------------------------------------------------ 启停

    @Override
    public ChannelConfigReceipt setEnabled(PaymentChannel channel, boolean enabled, String updatedBy) {
        Objects.requireNonNull(channel, "channel");
        if (channel == PaymentChannel.WECHAT_FALLBACK) {
            channel = PaymentChannel.WECHAT;
        }
        // 启用要求已有可用装配（环境或保险柜）：先预检注册表再落库，避免留下
        // "开关行已写、运行时却拒绝"的孤儿状态（契约口径：enable 需要可用装配）。
        if (enabled && registry.channelOf(channel).isEmpty()) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("渠道 " + channel
                    + " 未装配任何凭据（部署环境与保险柜均无）：请先保存凭据再启用");
        }
        // 先落库（开关行），再翻注册表——库里状态重启不丢，内存立即生效。
        var existing = store.findByChannel(channel);
        byte[] ciphertext;
        long expected;
        if (existing.isPresent()) {
            ciphertext = existing.get().bundleCiphertext();
            expected = existing.get().version();
        } else {
            // 环境装配渠道的首次开关：落一行空束密文（凭据仍在部署环境）。
            ciphertext = codec.encrypt(channel, Map.of());
            expected = -1L;
        }
        PaymentChannelConfigStore.ChannelConfigEntry saved = store.save(
                PaymentChannelConfigStore.ChannelConfigEntry.initial(channel, enabled, ciphertext, updatedBy,
                        time.now()),
                expected);
        registry.setEnabled(channel, enabled);
        RuntimeChannelRegistry.RegisteredChannel registered = registry.channelOf(channel).orElseThrow();
        return new ChannelConfigReceipt(channel, registered.enabled(), registered.source(), saved.version());
    }

    @Override
    public boolean isCollectable(PaymentChannel channel) {
        return registry.isCollectable(channel == null ? null
                : channel == PaymentChannel.WECHAT_FALLBACK ? PaymentChannel.WECHAT : channel);
    }

    @Override
    public RuntimeChannelRegistry.RegisteredChannel runtimeChannelOf(PaymentChannel channel) {
        if (channel == null) {
            return null;
        }
        return registry.channelOf(channel == PaymentChannel.WECHAT_FALLBACK
                ? PaymentChannel.WECHAT : channel).orElse(null);
    }

    // ------------------------------------------------------------------ 状态

    @Override
    public RuntimeChannelStatus status() {
        Map<String, String> wechatTails = new LinkedHashMap<>();
        wechatTails.put("appId", tailOrNull(envPresence.wechatAppIdTail()));
        wechatTails.put("merchantId", tailOrNull(envPresence.wechatMchIdTail()));
        Map<String, String> tianqueTails = new LinkedHashMap<>();
        tianqueTails.put("orgId", tailOrNull(envPresence.tianqueOrgIdTail()));
        tianqueTails.put("appid", tailOrNull(envPresence.tianqueAppidTail()));
        List<RuntimeChannelStatus.StatusRow> rows = List.of(
                statusRowOf(PaymentChannel.WECHAT,
                        envPresence.wechatConfigured(), wechatTails),
                statusRowOf(PaymentChannel.TIANQUE,
                        envPresence.tianqueConfigured(), tianqueTails));
        return new RuntimeChannelStatus(rows);
    }

    private RuntimeChannelStatus.StatusRow statusRowOf(PaymentChannel channel, boolean envConfigured,
                                                       Map<String, String> envTails) {
        var dbRow = store.findByChannel(channel);
        boolean dbConfigured = false;
        Map<String, String> masked = new LinkedHashMap<>(envTails);
        RuntimeChannelRegistry.Source source = RuntimeChannelRegistry.Source.ENV;
        boolean enabled = false;
        var registered = registry.channelOf(channel);
        if (registered.isPresent()) {
            enabled = registered.get().enabled();
            source = registered.get().source();
        }
        if (dbRow.isPresent()) {
            dbConfigured = true;
            try {
                Map<String, String> bundle = codec.decrypt(channel, dbRow.get().bundleCiphertext());
                if (!bundle.isEmpty()) {
                    masked.clear();
                    bundle.forEach((key, value) -> masked.put(key,
                            isSecretField(key) ? null : tailOrNull(value)));
                }
            } catch (RuntimeException ex) {
                decryptFailures.put(channel, "保险柜密文解密失败（密钥已轮换或数据损坏）："
                        + ex.getMessage());
            }
        }
        String failure = decryptFailures.get(channel);
        if (failure == null && dbRow.isPresent() && !dbRow.get().enabled() && registered.isPresent()) {
            // 库里关着但内存还开着（理论上只在保存失败窗口）：如实展示内存活态。
            enabled = registered.get().enabled();
        }
        // 机密字段恒 null（Map.copyOf 拒绝 null，这里要保留"已配置但不展示"的 null 语义）。
        return new RuntimeChannelStatus.StatusRow(channel, enabled, source, dbConfigured, failure,
                java.util.Collections.unmodifiableMap(new LinkedHashMap<>(masked)));
    }

    // ------------------------------------------------------------------ 启动装载

    /**
     * 启动装载（bootstrap 在环境播种后调用）：DB 行覆盖环境装配；空束行只恢复开关位；
     * 解密失败回退环境并在状态点名。
     */
    public void reloadFromStore() {
        for (PaymentChannel channel : List.of(PaymentChannel.WECHAT, PaymentChannel.TIANQUE)) {
            var row = store.findByChannel(channel);
            if (row.isEmpty()) {
                continue;
            }
            try {
                Map<String, String> bundle = codec.decrypt(channel, row.get().bundleCiphertext());
                if (bundle.isEmpty()) {
                    if (registry.channelOf(channel).isPresent()) {
                        registry.setEnabled(channel, row.get().enabled());
                    } else if (row.get().enabled()) {
                        log.warn("渠道 {} 的开关行显示启用，但环境未装配该渠道：保持不可用", channel);
                    }
                    continue;
                }
                ChannelParts parts = switch (channel) {
                    case WECHAT -> buildWechatParts(new WechatCredentialBundle(
                            bundle.get("appId"), bundle.get("merchantId"), bundle.get("certificateSerial"),
                            bundle.get("apiV3KeyBase64"), bundle.get("merchantPrivateKeyPem"),
                            bundle.get("platformCertificatePem")));
                    case TIANQUE -> buildTianqueParts(new TianqueCredentialBundle(
                            bundle.get("orgId"), bundle.get("gatewayUrl"), bundle.get("appid"),
                            bundle.get("merchantPrivateKeyPem"), bundle.get("platformPublicKeyPem")));
                    default -> throw new IllegalStateException("不受支持的渠道 " + channel);
                };
                registry.register(channel, parts.gateway(), parts.verifier(), row.get().enabled(),
                        RuntimeChannelRegistry.Source.DB);
                log.info("渠道 {} 已从凭据保险柜装配（enabled={}，v{}）", channel, row.get().enabled(),
                        row.get().version());
            } catch (RuntimeException ex) {
                decryptFailures.put(channel, "保险柜密文解密失败，回退部署环境装配：" + ex.getMessage());
                log.error("渠道 {} 保险柜装载失败，按无 DB 配置回退环境装配", channel, ex);
            }
        }
    }

    // ------------------------------------------------------------------ 网关构造（复用构造器即校验）

    private ChannelParts buildWechatParts(WechatCredentialBundle bundle) {
        try {
            WechatPayV3Crypto crypto = WechatV3MaterialParser.cryptoOf(bundle);
            PaymentGatewayPort gateway = new WechatPayGateway(crypto,
                    WechatPayGateway.jdkTransport(params.connectTimeout()), time,
                    bundle.appId().trim(), params.wechatNotifyUrl().trim(),
                    blankToNull(params.wechatRefundNotifyUrl()), params.wechatBaseUrl(),
                    params.connectTimeout(), params.readTimeout(), params.maxRetries());
            CallbackSignatureVerifier verifier = new WechatPayV3CallbackVerifier(crypto, time,
                    new tools.jackson.databind.json.JsonMapper(), 300);
            return new ChannelParts(gateway, verifier);
        } catch (com.feige.v2.kernel.error.V2Exception ex) {
            throw ErrorCode.VALIDATION_FAILED.of("微信渠道材料无法解析，拒绝保存：" + ex.detail());
        }
    }

    private ChannelParts buildTianqueParts(TianqueCredentialBundle bundle) {
        try {
            PaymentGatewayPort gateway = new TianquePaaSGateway(
                    WechatPayGateway.jdkTransport(params.connectTimeout()), time,
                    bundle.orgId().trim(), bundle.gatewayUrl().trim(), bundle.appid().trim(),
                    params.tianqueNotifyUrl().trim(), params.tianqueTrmIp().trim(),
                    bundle.merchantPrivateKeyPem().trim(), bundle.platformPublicKeyPem().trim(),
                    params.connectTimeout(), params.readTimeout(), params.maxRetries());
            CallbackSignatureVerifier verifier = new TianquePaaSCallbackVerifier(
                    bundle.platformPublicKeyPem().trim());
            return new ChannelParts(gateway, verifier);
        } catch (com.feige.v2.kernel.error.V2Exception ex) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙渠道材料无法解析，拒绝保存：" + ex.detail());
        }
    }

    private record ChannelParts(PaymentGatewayPort gateway, CallbackSignatureVerifier verifier) {
    }

    // ------------------------------------------------------------------ 工具

    private static void requireField(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("凭据字段 " + field + " 不得为空");
        }
    }

    private static boolean isSecretField(String key) {
        return key != null && (key.contains("Pem") || key.contains("Key"));
    }

    private static String tailOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= 4 ? "****" : "****" + trimmed.substring(trimmed.length() - 4);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
