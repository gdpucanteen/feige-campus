package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import javax.crypto.spec.SecretKeySpec;

import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.feige.v2.bootstrap.config.V2InfrastructureConfiguration;
import com.feige.v2.bootstrap.config.V2MoneyConfiguration;
import com.feige.v2.bootstrap.config.V2Secrets;
import com.feige.v2.infrastructure.channel.TianqueCallbackVerifier;
import com.feige.v2.infrastructure.channel.TianqueChannelGateway;
import com.feige.v2.infrastructure.channel.WechatPayV3CallbackVerifier;
import com.feige.v2.infrastructure.channel.WechatPayV3Crypto;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.ChannelRoutingCallbackVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.UnconfiguredPaymentGateway;
import com.feige.v2.web.rest.PaymentCallbackConfiguration;
import com.feige.v2.web.rest.PaymentCallbackController;

/**
 * 天阙渠道的装配（契约 {@code tianquePayCallback} 的生产接线钉子）：
 * <ul>
 *   <li>{@code tianque.enabled=true}：验签器 / 网关 / 回调端口适配三件齐备，渠道回调不再 503；</li>
 *   <li>启用了天阙但商户号没登记 merchant-tenants：装配期失败（回调归属无从谈起，fail-closed）；</li>
 *   <li>双渠道的装配决策（{@code assembleCallbackVerifier/assemblePaymentGateway}）：微信、天阙
 *       都在时路由组合器分发；只在一个时直接暴露该渠道实现（与单渠道装配同引用，行为不变）；
 *       都不在时拒绝式桩。路由分发本身在 money 的 {@code ChannelRoutingCompositionTest}
 *       用替身把守；这里钉的是"决策返回的是谁的实例"。</li>
 * </ul>
 * 装配期只构造适配器，不起真库、不发真渠道请求（MoneyContextWiringTest 同一口径）。
 */
class TianqueChannelWiringTest {

    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);
    private static final String TIANQUE_MCH = "TQ-MCH-001";
    private static final String TIANQUE_KEY = "tianque-merchant-key";

    @Configuration(proxyBeanMethods = false)
    static class SupportBeans {

        /** 成长事件端口（V112）：各竖切片服务的可选协作者；生产由身份配置装配，装配测试用 NOOP。 */
        @Bean
        com.feige.v2.kernel.growth.GrowthEventPort growthEventPort() {
            return com.feige.v2.kernel.growth.GrowthEventPort.NOOP;
        }

        @Bean
        com.feige.v2.contracts.access.ActionDecisionPort actionDecisionPort() {
            return org.mockito.Mockito.mock(com.feige.v2.contracts.access.ActionDecisionPort.class);
        }

        @Bean
        V2Secrets v2Secrets() {
            return new V2Secrets(
                    new V2Secrets.Jwt("0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210fed",
                            "feige-campus-v2", Duration.ofMinutes(15), Duration.ofDays(30)),
                    new V2Secrets.Crypto(AES_B64, HMAC_B64));
        }

        @Bean
        DSLContext dsl() {
            return org.mockito.Mockito.mock(DSLContext.class);
        }

        /** 论坛设置中心（B5）：空 store = 注册表默认（walletApplicationService 热读提现开关）。 */
        @Bean
        com.feige.v2.platform.operation.ForumSettingStore forumSettingStore() {
            return new com.feige.v2.platform.operation.ForumSettingStore() {
                @Override
                public java.util.Optional<com.feige.v2.platform.operation.ForumSettingStore.StoredSettings> load() {
                    return java.util.Optional.empty();
                }

                @Override
                public long casUpdate(java.util.Map<String, Object> values, long expectedVersion, String reason,
                                      String updatedBy, java.time.Instant at) {
                    throw new UnsupportedOperationException("wiring test");
                }
            };
        }

        @Bean
        com.feige.v2.platform.operation.ForumSettingsService forumSettingsService(
                com.feige.v2.platform.operation.ForumSettingStore store) {
            return new com.feige.v2.platform.operation.ForumSettingsService(store,
                    () -> java.time.Instant.parse("2026-10-02T08:00:00Z"));
        }
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class,
                        V2MoneyConfiguration.class, PaymentCallbackConfiguration.class);
    }

    @Test
    @DisplayName("仅天阙启用：验签器/网关/回调端口适配三件齐备，装配起得来")
    void tianqueOnlyWiresCallbackChannel() {
        runner().withPropertyValues(
                        "feige.v2.payment.tianque.enabled=true",
                        "feige.v2.payment.tianque.merchant-id=" + TIANQUE_MCH,
                        "feige.v2.payment.tianque.merchant-key=" + TIANQUE_KEY,
                        "feige.v2.payment.wechat.merchant-tenants." + TIANQUE_MCH + "=7")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    // V119 主端口是注册表背书：断言"当前换入的是谁"经由注册表内容。
                    assertThat(context.getBean(com.feige.v2.money.config.RuntimeChannelRegistry.class)
                            .channelOf(PaymentChannel.TIANQUE).orElseThrow().verifier())
                            .isInstanceOf(TianqueCallbackVerifier.class);
                    assertThat(context.getBean(PaymentGatewayPort.class)).isInstanceOf(
                            com.feige.v2.money.port.RegistryBackedPaymentGateway.class);
                    assertThat(context.getBean(com.feige.v2.money.config.RuntimeChannelRegistry.class)
                            .channelOf(PaymentChannel.TIANQUE).orElseThrow().gateway())
                            .isInstanceOf(TianqueChannelGateway.class);
                    assertThat(context).hasSingleBean(PaymentCallbackController.TianqueCallbackHandler.class);
                });
    }

    @Test
    @DisplayName("启用了天阙但商户号未登记 merchant-tenants：装配期失败（归属无从谈起）")
    void tianqueWithoutMerchantRegistrationFailsFast() {
        runner().withPropertyValues(
                        "feige.v2.payment.tianque.enabled=true",
                        "feige.v2.payment.tianque.merchant-id=" + TIANQUE_MCH,
                        "feige.v2.payment.tianque.merchant-key=" + TIANQUE_KEY)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("PaaS 模式缺密钥材料：fail-closed（org-id/私钥等缺一即装配失败）")
    void paasModeWithoutKeyMaterialFailsFast() {
        runner().withPropertyValues(
                        "feige.v2.payment.tianque.enabled=true",
                        "feige.v2.payment.tianque.protocol=paas",
                        "feige.v2.payment.tianque.org-id=60471956",
                        "feige.v2.payment.tianque.gateway-url=https://paas.example.invalid")
                .run(context -> assertThat(context)
                        .as("PaaS 六项必填缺 appid/notify-url/私钥/公钥，上下文必须起不来")
                        .hasFailed());
    }

    @Test
    @DisplayName("legacy-md5 却配了 PaaS 商户号映射：配置意图与协议矛盾，装配期拒绝")
    void legacyModeWithPaasMappingsFailsFast() {
        runner().withPropertyValues(
                        "feige.v2.payment.tianque.enabled=true",
                        "feige.v2.payment.tianque.merchant-id=" + TIANQUE_MCH,
                        "feige.v2.payment.tianque.merchant-key=" + TIANQUE_KEY,
                        "feige.v2.payment.wechat.merchant-tenants." + TIANQUE_MCH + "=7",
                        "feige.v2.payment.tianque.tenant-merchants.7=" + TIANQUE_MCH)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("装配决策：双渠道走路由组合器且按渠道路由；单渠道返回同引用；全无返回拒绝式桩")
    void assemblyDecisionCoversAllChannelCombinations() throws Exception {
        WechatPayV3CallbackVerifier wechatVerifier = wechatVerifier();
        TianqueCallbackVerifier tianqueVerifier = new TianqueCallbackVerifier(TIANQUE_MCH, TIANQUE_KEY);

        // 双渠道：路由组合器，且 TIANQUE 报文真的路由到天阙验签器（合法签名验签通过，
        // 微信验签器对 TIANQUE 渠道只会拒绝——通过即证明没串线）
        CallbackSignatureVerifier dual = V2MoneyConfiguration.assembleCallbackVerifier(
                wechatVerifier, tianqueVerifier);
        assertThat(dual).isInstanceOf(ChannelRoutingCallbackVerifier.class);
        assertThat(dual.verify(signedTianqueNotification()).verified()).isTrue();

        // 单渠道：与装配素材同引用（行为与单渠道装配完全一致，包一层纯属浪费）
        assertThat(V2MoneyConfiguration.assembleCallbackVerifier(wechatVerifier, null)).isSameAs(wechatVerifier);
        assertThat(V2MoneyConfiguration.assembleCallbackVerifier(null, tianqueVerifier)).isSameAs(tianqueVerifier);

        // 网关同口径：单渠道同引用，全无拒绝式桩（双网关路由分发由 money 模块替身测试把守）
        TianqueChannelGateway tianqueGateway = new TianqueChannelGateway();
        assertThat(V2MoneyConfiguration.assemblePaymentGateway(null, tianqueGateway)).isSameAs(tianqueGateway);
        assertThat(V2MoneyConfiguration.assemblePaymentGateway(null, null))
                .isInstanceOf(UnconfiguredPaymentGateway.class);
    }

    // ------------------------------------------------------------------ 事实构造

    /** 用天阙协议同一套规范化现算签名，组装带 sign 的合法 TIANQUE 通知。 */
    private static CallbackSignatureVerifier.RawCallback signedTianqueNotification() {
        java.util.TreeMap<String, String> fields = new java.util.TreeMap<>();
        fields.put("notifyId", "tq-1");
        fields.put("out_trade_no", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f");
        fields.put("totalFeeMinor", "1200");
        fields.put("currency", "CNY");
        fields.put("trade_status", "TRADE_SUCCESS");
        String sign = com.feige.v2.infrastructure.channel.TianqueCodec.sign(fields, TIANQUE_KEY);
        StringBuilder json = new StringBuilder("{");
        fields.forEach((key, value) -> json.append('"').append(key).append("\":\"").append(value).append("\","));
        json.append("\"sign\":\"").append(sign).append("\"}");
        return new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(), json.toString());
    }

    /** 真 RSA 材料的微信验签器（不解析 X.509，直接以公钥构造 crypto——infrastructure 测试同款）。 */
    private static WechatPayV3CallbackVerifier wechatVerifier() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair platform = generator.generateKeyPair();
        byte[] apiV3Key = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        WechatPayV3Crypto crypto = new WechatPayV3Crypto(platform.getPublic(), platform.getPrivate(),
                apiV3Key, "1900000109", "SERIAL-WECHAT-1");
        return new WechatPayV3CallbackVerifier(crypto, TimeProvider.fixed(Instant.ofEpochSecond(1_789_000_000L)),
                new tools.jackson.databind.json.JsonMapper(), 300);
    }
}
