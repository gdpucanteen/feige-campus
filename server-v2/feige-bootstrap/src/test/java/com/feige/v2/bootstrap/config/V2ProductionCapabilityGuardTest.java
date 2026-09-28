package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.identity.port.VerificationEvidencePort;
import com.feige.v2.infrastructure.ai.UnconfiguredAiGatewayAdapter;
import com.feige.v2.infrastructure.cache.UnconfiguredContentCacheAdapter;
import com.feige.v2.infrastructure.db.platform.UnconfiguredNotificationChannelAdapter;
import com.feige.v2.infrastructure.mediascan.UnconfiguredVirusScanAdapter;
import com.feige.v2.infrastructure.search.UnavailableSearchAdapter;
import com.feige.v2.infrastructure.storage.UnconfiguredBlobStorageAdapter;
import com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter;
import com.feige.v2.money.port.UnconfiguredCallbackSignatureVerifier;
import com.feige.v2.money.port.UnconfiguredPaymentGateway;
import com.feige.v2.platform.ai.AiGatewayPort;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.VirusScanGateway;
import com.feige.v2.platform.search.SearchPort;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 生产能力矩阵守卫的判定表（P0-4a / P0-2 第 3 条的机器判据）：
 * <ol>
 *   <li>dev（无 prod/staging profile）+ memory + 全桩：合法本地形态，启动放行；</li>
 *   <li>prod profile + 任一桩：启动失败，失败信息点名能力与解锁配置；</li>
 *   <li>prod + EVENTS_TRANSPORT=memory：启动失败（P0-4 的硬规则）；</li>
 *   <li>required 子集：清单内的能力真实现即可放行，清单外不拦。</li>
 * </ol>
 */
class V2ProductionCapabilityGuardTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(V2AdapterConfiguration.class, AllStubConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    static class AllStubConfiguration {

        @Bean SearchPort searchPort() { return new UnavailableSearchAdapter(); }
        @Bean BlobStorageGateway blobStorageGateway() { return new UnconfiguredBlobStorageAdapter(); }
        @Bean VirusScanGateway virusScanGateway() { return new UnconfiguredVirusScanAdapter(); }
        @Bean AiGatewayPort aiGatewayPort() { return new UnconfiguredAiGatewayAdapter(); }
        @Bean VerificationEvidencePort verificationEvidencePort() {
            return new UnconfiguredVerificationEvidenceAdapter();
        }
        @Bean com.feige.v2.money.port.PaymentGatewayPort paymentGatewayPort() {
            return new UnconfiguredPaymentGateway();
        }
        @Bean com.feige.v2.money.port.CallbackSignatureVerifier callbackSignatureVerifier() {
            return new UnconfiguredCallbackSignatureVerifier();
        }
        @Bean ContentCachePort contentCachePort() { return new UnconfiguredContentCacheAdapter(); }
        @Bean NotificationChannelGateway smsChannelGateway() {
            return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.SMS);
        }
        @Bean NotificationChannelGateway websocketChannelGateway() {
            return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.WEBSOCKET);
        }
        @Bean NotificationChannelGateway pushChannelGateway() {
            return new UnconfiguredNotificationChannelAdapter(NotificationDelivery.Channel.PUSH);
        }
    }

    @Test
    @DisplayName("dev 本地形态（全桩 + memory transport）：不强制，启动放行")
    void devContextStartsWithStubs() {
        runner.withPropertyValues("feige.v2.events.transport=memory").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(V2ProductionCapabilityGuard.class)).isNotNull();
        });
    }

    @Test
    @DisplayName("prod profile + 桩：启动失败，逐项点名（search / blob-storage / virus-scan / …）")
    void prodContextRefusesStubCapabilities() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "feige.v2.events.transport=rabbit").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class);
            String message = context.getStartupFailure().getMessage();
            assertThat(message)
                    .contains("生产能力矩阵校验失败")
                    .contains("[search]")
                    .contains("[blob-storage]")
                    .contains("[virus-scan]")
                    .contains("[ai-gateway]")
                    .contains("[verification-evidence]")
                    .contains("[payment-gateway]")
                    .contains("[content-cache]")
                    .contains("[notification-sms]")
                    .contains("[notification-websocket]");
        });
    }

    @Test
    @DisplayName("prod profile + EVENTS_TRANSPORT=memory：启动失败（P0-4 硬规则，不随能力清单豁免）")
    void prodContextRefusesMemoryTransport() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "feige.v2.events.transport=memory",
                // 即便只要求 cache 一项，transport 检查仍然硬性生效
                "feige.v2.capabilities.required=content-cache").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure().getMessage())
                    .contains("[events-transport-rabbit]")
                    .contains("memory");
        });
    }

    @Test
    @DisplayName("required 子集：清单内能力真实现即可放行，清单外不拦")
    void prodHonorsExplicitRequiredSubset() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "feige.v2.events.transport=rabbit",
                "feige.v2.capabilities.required=content-cache").run(context -> {
            assertThat(context).hasFailed(); // content-cache 仍是桩
            assertThat(context.getStartupFailure().getMessage()).contains("[content-cache]");
            assertThat(context.getStartupFailure().getMessage()).doesNotContain("[search]");
        });
    }

    @Test
    @DisplayName("staging profile 同样强制（生产切换的彩排场不允许降档）")
    void stagingEnforcesByDefault() {
        runner.withPropertyValues(
                "spring.profiles.active=staging",
                "feige.v2.events.transport=rabbit",
                "feige.v2.capabilities.required=payment-gateway").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure().getMessage()).contains("[payment-gateway]");
        });
    }

    @Test
    @DisplayName("Settings.of：显式 enforce 压过 profile 推断；required 解析去空白")
    void settingsParsing() {
        assertThatThrownBy(() -> V2ProductionCapabilityGuard.Settings.of("false", " a , b ", "prod", "rabbit"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prod");
        var enforced = V2ProductionCapabilityGuard.Settings.of("true", " a , b ", "prod", "rabbit");
        assertThat(enforced.enforce()).isTrue();
        assertThat(enforced.required()).isEqualTo(Set.of("a", "b"));
        var inferred = V2ProductionCapabilityGuard.Settings.of("", "", "dev,staging", "memory");
        assertThat(inferred.enforce()).isTrue();
        assertThat(inferred.required()).isEmpty();
        var devDefault = V2ProductionCapabilityGuard.Settings.of(null, null, null, "memory");
        assertThat(devDefault.enforce()).isFalse();
    }

    @Test
    @DisplayName("指标桥：上下文有 MeterRegistry 时调用真写入计数（不是静默 noop）")
    void adapterMetricsWriteToRegistryWhenPresent() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        runner.withBean(io.micrometer.core.instrument.MeterRegistry.class, () -> registry)
                .withPropertyValues("feige.v2.events.transport=memory").run(context -> {
            assertThat(context).hasNotFailed();
            com.feige.v2.infrastructure.observability.AdapterMetrics metrics =
                    context.getBean(com.feige.v2.infrastructure.observability.AdapterMetrics.class);
            metrics.onCall("sms", "deliver", "ok", 5);
            assertThat(registry.get("feige_v2_adapter_calls_total")
                    .tag("component", "sms").tag("outcome", "ok").counter().count()).isEqualTo(1.0);
        });
    }
}
