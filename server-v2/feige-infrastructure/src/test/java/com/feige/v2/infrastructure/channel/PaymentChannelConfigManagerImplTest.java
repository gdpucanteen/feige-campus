package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.config.PaymentChannelConfigManager;
import com.feige.v2.money.config.RuntimeChannelRegistry;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.PaymentChannelConfigStore;
import com.feige.v2.money.port.UnconfiguredPaymentGateway;

/**
 * 凭据保险柜管理面的行为钉子（全内存替身，不发网络）：
 * 坏材料拒绝保存且不动现网装配；好材料落库密文并热换（DB 来源覆盖 ENV）；
 * 停用是收款 kill switch（isCollectable=false，网关仍在可退款）；
 * 密文 AAD 绑定渠道（搬运到别的渠道名下解不开）；解密失败回退环境装配。
 * 测试密钥/密文对均为进程内派生材料，不是可用凭据。
 */
class PaymentChannelConfigManagerImplTest {

    private static final Instant T0 = Instant.parse("2026-10-26T00:00:00Z");

    /** 测试 AES 密钥（字符串派生恰好 32 字节，仓库既有测试同款写法；非可用凭据）。 */
    private static final byte[] KEY_A = "feige-vault-test-aes-key-aa00112".getBytes();
    private static final byte[] KEY_B = "feige-vault-test-aes-key-bb00223".getBytes();

    private static KeyPair platformPair;
    private static KeyPair merchantPair;

    /** 内存保险柜：密文按渠道保存，版本自增；可注入"密文被搬运/损坏"的形态。 */
    private static final class MemoryStore implements PaymentChannelConfigStore {
        final Map<PaymentChannel, ChannelConfigEntry> rows = new LinkedHashMap<>();
        final AtomicLong clock = new AtomicLong();

        @Override
        public ChannelConfigEntry save(ChannelConfigEntry entry, long expectedVersion) {
            long next = clock.incrementAndGet();
            ChannelConfigEntry saved = new ChannelConfigEntry(entry.channel(), entry.enabled(),
                    entry.bundleCiphertext(), expectedVersion < 0 ? 0 : expectedVersion + 1,
                    entry.updatedBy(), T0.plusSeconds(next));
            rows.put(entry.channel(), saved);
            return saved;
        }

        @Override
        public Optional<ChannelConfigEntry> findByChannel(PaymentChannel channel) {
            return Optional.ofNullable(rows.get(channel));
        }
    }

    @BeforeAll
    static void keys() throws Exception {
        // 复用 WechatPayGatewayTest 的进程内测试密钥对（该文件是扫描已接受的生成点），
        // 本类不引入第二套密钥生成路径；材料为随机测试材料，不是可用凭据。
        WechatPayGatewayTest.generateKeys();
        platformPair = WechatPayGatewayTest.platformKey;
        merchantPair = WechatPayGatewayTest.merchantKey;
    }

    private static PaymentChannelConfigManagerImpl managerWith(byte[] vaultKey, MemoryStore store,
                                                                RuntimeChannelRegistry registry) {
        return managerWith(vaultKey, store, registry,
                new PaymentChannelConfigManagerImpl.EnvPresence(true, "****xpid", "****chid",
                        true, "****rgid", "****apid"));
    }

    private static PaymentChannelConfigManagerImpl managerWith(byte[] vaultKey, MemoryStore store,
            RuntimeChannelRegistry registry, PaymentChannelConfigManagerImpl.EnvPresence presence) {
        return new PaymentChannelConfigManagerImpl(store,
                new EncryptedChannelBundleCodec(new AesGcmCipher(vaultKey)), registry,
                new PaymentChannelConfigManagerImpl.GatewayBuildParams(
                        "https://campus.example/notify/pay", null,
                        "https://api.mch.weixin.qq.com", Duration.ofSeconds(2), Duration.ofSeconds(5), 2,
                        "https://campus.example/callbacks/tianque/pay", "203.0.113.9"),
                presence,
                TimeProvider.fixed(T0));
    }

    static java.util.stream.Stream<PaymentChannelConfigManagerImpl.EnvPresence> absentOrPartialEnv() {
        return java.util.stream.Stream.of(
                new PaymentChannelConfigManagerImpl.EnvPresence(false, null, null, false, null, null),
                new PaymentChannelConfigManagerImpl.EnvPresence(false, "", "   ", false, "\t", ""),
                new PaymentChannelConfigManagerImpl.EnvPresence(false, "review-app-1234", null,
                        false, "", "review-tianque-5678"),
                new PaymentChannelConfigManagerImpl.EnvPresence(false, null, "review-merchant-3456",
                        false, "review-org-7890", "  "));
    }

    @ParameterizedTest
    @MethodSource("absentOrPartialEnv")
    @DisplayName("支付环境未配或部分标识缺失：状态正常返回null脱敏值，且不改变收款能力")
    void statusAcceptsAbsentAndPartialEnvironment(PaymentChannelConfigManagerImpl.EnvPresence presence) {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        PaymentChannelConfigManagerImpl manager = managerWith(KEY_A, store, registry, presence);

        var status = manager.status();

        assertThat(status.rows()).hasSize(2);
        var wechat = status.rows().get(0);
        var tianque = status.rows().get(1);
        assertThat(wechat.maskedFields()).containsOnlyKeys("appId", "merchantId");
        assertThat(tianque.maskedFields()).containsOnlyKeys("orgId", "appid");
        assertThat(wechat.maskedFields()).containsEntry("appId", expectedTail(presence.wechatAppIdTail()))
                .containsEntry("merchantId", expectedTail(presence.wechatMchIdTail()));
        assertThat(tianque.maskedFields()).containsEntry("orgId", expectedTail(presence.tianqueOrgIdTail()))
                .containsEntry("appid", expectedTail(presence.tianqueAppidTail()));
        assertThat(status.rows()).allSatisfy(row -> {
            assertThat(row.enabled()).isFalse();
            assertThat(row.dbConfigured()).isFalse();
            assertThat(row.source()).isEqualTo(RuntimeChannelRegistry.Source.ENV);
        });
        assertThat(manager.isCollectable(PaymentChannel.WECHAT)).isFalse();
        assertThat(manager.isCollectable(PaymentChannel.TIANQUE)).isFalse();
        assertThat(registry.channelOf(PaymentChannel.WECHAT)).isEmpty();
        assertThat(registry.channelOf(PaymentChannel.TIANQUE)).isEmpty();
        assertThat(store.rows).isEmpty();
    }

    private static String expectedTail(String value) {
        return value == null || value.isBlank() ? null : "****" + value.substring(value.length() - 4);
    }

    private static PaymentChannelConfigManagerImpl manager(MemoryStore store, RuntimeChannelRegistry registry) {
        return managerWith(KEY_A, store, registry);
    }

    private static String publicPem(java.security.PublicKey key) {
        return wrapPem("PUBLIC KEY", Base64.getEncoder().encodeToString(key.getEncoded()));
    }

    private static String privatePem(java.security.PrivateKey key) {
        return wrapPem("PRIVATE KEY", Base64.getEncoder().encodeToString(key.getEncoded()));
    }

    private static String wrapPem(String label, String base64) {
        StringBuilder pem = new StringBuilder("-----BEGIN " + label + "-----\n");
        for (int i = 0; i < base64.length(); i += 64) {
            pem.append(base64, i, Math.min(base64.length(), i + 64)).append('\n');
        }
        return pem.append("-----END ").append(label).append("-----").toString();
    }

    private PaymentChannelConfigManager.WechatCredentialBundle wechatBundle() {
        return new PaymentChannelConfigManager.WechatCredentialBundle(
                "wx-app-1", "1900000001", "SERIAL-1",
                Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes()),
                privatePem(merchantPair.getPrivate()), publicPem(platformPair.getPublic()));
    }

    @Test
    @DisplayName("保存微信材料：验证→加密落库→热换（DB 来源覆盖 ENV），库里只见密文")
    void saveWechatValidatesEncryptsAndSwaps() {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        registry.register(PaymentChannel.WECHAT, new UnconfiguredPaymentGateway(), null, true,
                RuntimeChannelRegistry.Source.ENV);
        PaymentChannelConfigManagerImpl manager = manager(store, registry);

        PaymentChannelConfigManager.ChannelConfigReceipt receipt = manager.saveWechat(wechatBundle(), "admin-1");

        assertThat(receipt.enabled()).isTrue();
        assertThat(receipt.source()).isEqualTo(RuntimeChannelRegistry.Source.DB);
        assertThat(receipt.version()).isZero();
        assertThat(store.rows.get(PaymentChannel.WECHAT).bundleCiphertext()).isNotEmpty();
        assertThat(registry.channelOf(PaymentChannel.WECHAT).orElseThrow().gateway())
                .isInstanceOf(WechatPayGateway.class);
        assertThat(registry.isCollectable(PaymentChannel.WECHAT)).isTrue();
    }

    @Test
    @DisplayName("坏材料拒绝保存：现网装配与库中密文保持原状")
    void saveWechatRejectsBadMaterial() {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        registry.register(PaymentChannel.WECHAT, new UnconfiguredPaymentGateway(), null, true,
                RuntimeChannelRegistry.Source.ENV);
        PaymentChannelConfigManagerImpl manager = manager(store, registry);

        PaymentChannelConfigManager.WechatCredentialBundle bad = new PaymentChannelConfigManager.WechatCredentialBundle(
                "wx-app-1", "1900000001", "SERIAL-1",
                Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes()),
                "not-a-pem", publicPem(platformPair.getPublic()));
        assertThatThrownBy(() -> manager.saveWechat(bad, "admin-1"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("拒绝保存");
        assertThat(store.rows).doesNotContainKey(PaymentChannel.WECHAT);
        assertThat(registry.channelOf(PaymentChannel.WECHAT).orElseThrow().gateway())
                .isInstanceOf(UnconfiguredPaymentGateway.class);
    }

    @Test
    @DisplayName("停用是收款 kill switch：isCollectable=false，网关仍在（可退款/查询）")
    void disableStopsCollectionButKeepsGateway() {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        registry.register(PaymentChannel.WECHAT, new UnconfiguredPaymentGateway(), null, true,
                RuntimeChannelRegistry.Source.ENV);
        PaymentChannelConfigManagerImpl manager = manager(store, registry);

        manager.setEnabled(PaymentChannel.WECHAT, false, "admin-1");

        assertThat(manager.isCollectable(PaymentChannel.WECHAT)).isFalse();
        assertThat(registry.gatewayOf(PaymentChannel.WECHAT)).isPresent();
        assertThat(store.rows.get(PaymentChannel.WECHAT).enabled()).isFalse();

        manager.setEnabled(PaymentChannel.WECHAT, true, "admin-1");
        assertThat(manager.isCollectable(PaymentChannel.WECHAT)).isTrue();
    }

    @Test
    @DisplayName("热换后 fallback 别名镜像新网关：不残留旧装配")
    void hotSwapMirrorsFallbackAlias() {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        registry.register(PaymentChannel.WECHAT, new UnconfiguredPaymentGateway(), null, true,
                RuntimeChannelRegistry.Source.ENV);
        PaymentChannelConfigManagerImpl manager = manager(store, registry);

        manager.saveWechat(wechatBundle(), "admin-1");

        // 注册表内部：WECHAT 与 WECHAT_FALLBACK 都指向新网关（stale 别名 = 潜在双装配面）
        var registered = registry.channelOf(PaymentChannel.WECHAT).orElseThrow();
        var fallback = registry.channelOf(PaymentChannel.WECHAT_FALLBACK).orElseThrow();
        assertThat(fallback.gateway()).isSameAs(registered.gateway());
        assertThat(fallback.enabled()).isTrue();
    }

    @Test
    @DisplayName("启用未装配渠道：预检拒绝且不落孤儿开关行")
    void enableWithoutRegistrationIsRejectedBeforePersist() {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        PaymentChannelConfigManagerImpl manager = manager(store, registry);

        assertThatThrownBy(() -> manager.setEnabled(PaymentChannel.TIANQUE, true, "admin-1"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未装配任何凭据");
        assertThat(store.rows).doesNotContainKey(PaymentChannel.TIANQUE);
    }

    @Test
    @DisplayName("密文 AAD 绑定渠道：把 WECHAT 密文挪到 TIANQUE 名下解不开")
    void ciphertextIsBoundToChannelAad() {
        EncryptedChannelBundleCodec codec = new EncryptedChannelBundleCodec(new AesGcmCipher(KEY_A));
        byte[] ciphertext = codec.encrypt(PaymentChannel.WECHAT, Map.of("appId", "x"));
        assertThatThrownBy(() -> codec.decrypt(PaymentChannel.TIANQUE, ciphertext))
                .isInstanceOf(RuntimeException.class);
        // 原渠道名下正常解开
        assertThat(codec.decrypt(PaymentChannel.WECHAT, ciphertext)).containsEntry("appId", "x");
    }

    @Test
    @DisplayName("解密失败（密钥轮换形态）：reload 回退环境装配且渠道保持 ENV 可用，状态点名障碍")
    void reloadFallsBackToEnvOnDecryptFailure() {
        MemoryStore store = new MemoryStore();
        RuntimeChannelRegistry registry = new RuntimeChannelRegistry();
        registry.register(PaymentChannel.WECHAT, new UnconfiguredPaymentGateway(), null, true,
                RuntimeChannelRegistry.Source.ENV);
        // 用 B 钥匙存密文，用 A 钥匙的 manager 去 reload（模拟密钥轮换后旧密文不可解）。
        EncryptedChannelBundleCodec otherCodec = new EncryptedChannelBundleCodec(new AesGcmCipher(KEY_B));
        byte[] stale = otherCodec.encrypt(PaymentChannel.WECHAT, Map.of("appId", "x"));
        store.rows.put(PaymentChannel.WECHAT, new PaymentChannelConfigStore.ChannelConfigEntry(
                PaymentChannel.WECHAT, true, stale, 3L, "admin-0", T0));

        PaymentChannelConfigManagerImpl manager = manager(store, registry);
        manager.reloadFromStore();

        assertThat(registry.channelOf(PaymentChannel.WECHAT).orElseThrow().source())
                .isEqualTo(RuntimeChannelRegistry.Source.ENV);
        assertThat(registry.isCollectable(PaymentChannel.WECHAT)).isTrue();
        assertThat(manager.status().rows().stream()
                .filter(row -> row.channel() == PaymentChannel.WECHAT)
                .findFirst().orElseThrow().decryptFailure()).isNotBlank();
    }
}
