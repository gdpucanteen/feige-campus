package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Base64;

import com.feige.v2.bootstrap.config.V2InfrastructureConfiguration;
import com.feige.v2.bootstrap.config.V2MoneyConfiguration;
import com.feige.v2.bootstrap.config.V2Secrets;
import com.feige.v2.infrastructure.channel.TianqueCallbackVerifier;
import com.feige.v2.infrastructure.channel.TianqueChannelGateway;
import com.feige.v2.infrastructure.channel.WechatPayV3CallbackVerifier;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.ChannelRoutingCallbackVerifier;
import com.feige.v2.money.port.ChannelRoutingPaymentGateway;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.web.rest.PaymentCallbackConfiguration;
import com.feige.v2.web.rest.PaymentCallbackController;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 天阙渠道的装配（契约 {@code tianquePayCallback} 的生产接线的钉子）：
 * <ul>
 *   <li>{@code tianque.enabled=true}：验签器/网关/回调用端口适配（{@code TianqueCallbackHandler}）
 *       三件齐备，渠道回调不再 fail-closed 503；</li>
 *   <li>微信 + 天阙双渠道：路由组合器按渠道路由，微信行为不变；</li>
 *   <li>启用了天阙但商户号没登记 merchant-tenants：装配期失败（回调归属无从谈起，fail-closed）。</li>
 * </ul>
 * 装配期只构造适配器，不起真库、不发真渠道请求（MoneyContextWiringTest 同一口径）。
 */
class TianqueChannelWiringTest {

    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);
    private static final String TIANQUE_MCH = "TQ-MCH-001";

    @Configuration(proxyBeanMethods = false)
    static class SupportBeans {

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
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class,
                        V2MoneyConfiguration.class, PaymentCallbackConfiguration.class);
    }

    private ApplicationContextRunner tianqueRunner() {
        return runner().withPropertyValues(
                "feige.v2.payment.tianque.enabled=true",
                "feige.v2.payment.tianque.merchant-id=" + TIANQUE_MCH,
                "feige.v2.payment.tianque.merchant-key=tianque-merchant-key",
                "feige.v2.payment.wechat.merchant-tenants." + TIANQUE_MCH + "=7");
    }

    @Test
    @DisplayName("仅天阙启用：验签器/网关/回调 handler 三件齐备，路由不再 503")
    void tianqueOnlyWiresCallbackChannel() {
        tianqueRunner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(CallbackSignatureVerifier.class))
                    .isInstanceOf(TianqueCallbackVerifier.class);
            assertThat(context.getBean(PaymentGatewayPort.class)).isInstanceOf(TianqueChannelGateway.class);
            assertThat(context).hasSingleBean(PaymentCallbackController.TianqueCallbackHandler.class);
        });
    }

    @Test
    @DisplayName("微信 + 天阙双渠道：路由组合器按渠道路由，互不串线")
    void bothChannelsRouteByChannel() {
        tianqueRunner()
                .withPropertyValues(
                        "feige.v2.payment.wechat.enabled=true",
                        "feige.v2.payment.wechat.app-id=wx-app",
                        "feige.v2.payment.wechat.notify-url=https://pay.example.com/api/v2/callbacks/wechat/pay",
                        "feige.v2.payment.wechat.platform-certificate=" + pem("CERTIFICATE"),
                        "feige.v2.payment.wechat.merchant-private-key=" + pem("PRIVATE KEY"),
                        "feige.v2.payment.wechat.api-v3-key=" + Base64.getEncoder().encodeToString(new byte[32]),
                        "feige.v2.payment.wechat.merchant-id=1900000109",
                        "feige.v2.payment.wechat.certificate-serial=SERIAL-WECHAT-1",
                        "feige.v2.payment.wechat.merchant-tenants.1900000109=7")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CallbackSignatureVerifier.class))
                            .isInstanceOf(ChannelRoutingCallbackVerifier.class);
                    assertThat(context.getBean(PaymentGatewayPort.class))
                            .isInstanceOf(ChannelRoutingPaymentGateway.class);
                    // 具体类型的渠道 Bean 仍可按类型取到（路由素材），且各自只认自己的渠道
                    WechatPayV3CallbackVerifier wechat = context.getBean(WechatPayV3CallbackVerifier.class);
                    assertThat(wechat.verify(callbackOf(com.feige.v2.money.domain.payment.PaymentChannel.TIANQUE))
                            .verified()).isFalse();
                });
    }

    @Test
    @DisplayName("启用了天阙但商户号未登记 merchant-tenants：装配期失败（归属无从谈起）")
    void tianqueWithoutMerchantRegistrationFailsFast() {
        runner().withPropertyValues(
                        "feige.v2.payment.tianque.enabled=true",
                        "feige.v2.payment.tianque.merchant-id=" + TIANQUE_MCH,
                        "feige.v2.payment.tianque.merchant-key=tianque-merchant-key")
                .run(context -> assertThat(context).hasFailed());
    }

    private static PaymentGatewayPort.ChannelCallback callbackOf(
            com.feige.v2.money.domain.payment.PaymentChannel channel) {
        return new PaymentGatewayPort.ChannelCallback(7L, null, channel, "tx-1", TIANQUE_MCH,
                com.feige.v2.kernel.money.Money.ofCnyMinor(100),
                PaymentGatewayPort.ChannelPayOutcome.PAID, null, "notify-1", "digest-1", "raw", "signature");
    }

    private static String pem(String label) {
        String body = Base64.getEncoder().encodeToString(new byte[128]);
        return "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----";
    }
}
