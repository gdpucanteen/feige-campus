package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Base64;

import com.feige.v2.bootstrap.config.V2InfrastructureConfiguration;
import com.feige.v2.bootstrap.config.V2MoneyConfiguration;
import com.feige.v2.bootstrap.config.V2Secrets;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.UnconfiguredCallbackSignatureVerifier;
import com.feige.v2.money.port.UnconfiguredPaymentGateway;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 资金上下文装配（HANDOFF §11 缺口）：十一个 jOOQ 仓储 + 审计 + 拒绝式渠道桩 +
 * {@code MoneyConfiguration.compose} 得到七个应用服务。不起真库、不发真渠道请求——
 * 装配期只构造适配器，DSLContext 用 mock 满足构造参数（EventTransportWiringTest 同款手法）。
 *
 * <p>核心断言是启动阻塞的解除：默认配置（未开微信支付）下上下文能起、
 * {@code PaymentCallbackController} 依赖的 {@link PaymentCallbackApplicationService} 存在、
 * 渠道出口为拒绝式桩（fail-closed，绝不允许"缺配置就静默跳过验签/受理"）。
 */
class MoneyContextWiringTest {

    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);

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
            // 装配期只构造适配器，不触库；mock 即可满足构造参数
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
        // 裸 Spring 上下文没有 Boot 的转换服务：@Value 的 Duration（"10m"/"7d"）解析不出来，
        // 生产上由 SpringApplication 注册同一转换服务——这里显式补齐等价环境。
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class,
                        V2MoneyConfiguration.class);
    }

    @Test
    @DisplayName("默认配置：上下文起得来，回调应用服务存在（启动阻塞解除）")
    void defaultContextWiresAllMoneyServices() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PaymentCallbackApplicationService.class);
            assertThat(context).hasSingleBean(com.feige.v2.money.application.PaymentApplicationService.class);
            assertThat(context).hasSingleBean(com.feige.v2.money.application.RefundApplicationService.class);
            assertThat(context).hasSingleBean(com.feige.v2.money.application.WalletApplicationService.class);
            assertThat(context).hasSingleBean(com.feige.v2.money.application.SettlementApplicationService.class);
            assertThat(context).hasSingleBean(com.feige.v2.money.application.LedgerApplicationService.class);
            assertThat(context).hasSingleBean(com.feige.v2.money.application.ReconciliationApplicationService.class);
        });
    }

    @Test
    @DisplayName("无微信配置：网关与验签器都是拒绝式桩（CAPABILITY_NOT_CONFIGURED，fail-closed）")
    void unconfiguredChannelIsFailClosed() {
        // V119 起主端口是注册表背书的动态委托（支持后台保险柜热切换）：
        // "未配置渠道"的判据从"主 bean 是拒绝式桩"改为"注册表为空 + 每次调用拒绝"。
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(PaymentGatewayPort.class))
                    .as("未配置渠道时主端口必须是注册表背书的拒绝委托，而不是缺 Bean 或假装受理")
                    .isInstanceOf(com.feige.v2.money.port.RegistryBackedPaymentGateway.class);
            assertThat(context.getBean(com.feige.v2.money.config.RuntimeChannelRegistry.class).snapshot())
                    .as("未配置任何渠道时运行时注册表必须为空")
                    .isEmpty();
            assertThat(context.getBean(CallbackSignatureVerifier.class))
                    .as("验签主端口同样是注册表背书的拒绝委托")
                    .isInstanceOf(com.feige.v2.money.port.RegistryBackedCallbackVerifier.class);
        });
    }

    @Test
    @DisplayName("拒绝式桩真的拒绝：网关资金出口与验签入口全部抛 CAPABILITY_NOT_CONFIGURED")
    void unconfiguredGatewayRefusesEveryFundOperation() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            PaymentGatewayPort gateway = context.getBean(PaymentGatewayPort.class);
            assertThat(gateway.supports(com.feige.v2.money.domain.payment.PaymentChannel.WECHAT)).isFalse();
            assertThatThrownBy(() -> gateway.queryPayment(null))
                    .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                            ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
            assertThatThrownBy(() -> gateway.refund(null))
                    .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                            ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
            CallbackSignatureVerifier verifier = context.getBean(CallbackSignatureVerifier.class);
            assertThatThrownBy(() -> verifier.verify(null))
                    .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                            ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
        });
    }

    @Test
    @DisplayName("enabled=true 但缺证书材料：上下文刷新失败（渠道密钥没有缺省兜底）")
    void enablingWechatWithoutMaterialsFailsFast() {
        // 失败点依环境而异：真实 SpringApplication 的严格占位符解析报 "Could not resolve
        // placeholder"；裸 runner 无严格解析器，@Value 拿到 "${...}" 字面量后在
        // base64/PEM 解析处炸出。两种路径都是刷新失败（fail-closed），本测试只锚定这一点，
        // 不绑定具体文案——绑死会随占位符语义漂移而脆断。
        runner()
                .withPropertyValues("feige.v2.payment.wechat.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }
}
