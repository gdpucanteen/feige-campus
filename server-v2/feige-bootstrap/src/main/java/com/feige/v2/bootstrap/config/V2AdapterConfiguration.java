package com.feige.v2.bootstrap.config;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.infrastructure.ai.HttpAiGatewayAdapter;
import com.feige.v2.infrastructure.http.JdkHttpTransport;
import com.feige.v2.infrastructure.mediascan.ClamAvVirusScanAdapter;
import com.feige.v2.infrastructure.notify.HttpNotificationChannelAdapter;
import com.feige.v2.infrastructure.notify.RedisWsNotificationChannelAdapter;
import com.feige.v2.infrastructure.observability.AdapterMetrics;
import com.feige.v2.infrastructure.search.ElasticsearchSearchAdapter;
import com.feige.v2.infrastructure.storage.S3BlobStorageAdapter;
import com.feige.v2.bootstrap.observability.MicrometerV2Metrics;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.NotificationChannelGateway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * 外部能力适配器的配置绑定与韧性指标桥（P0-2：适配器统一具备连接/读写超时、
 * 有限重试、指数退避、熔断、指标与供应商错误映射——口径集中在
 * {@code ResilientHttp}/{@code ClamAvVirusScanAdapter}/{@code HttpAiGatewayAdapter}）。
 *
 * <p>真实适配器的注册条件是各能力的 {@code enabled} 开关（application.yml 提供环境变量透传）；
 * 开关为 false 时由 {@code V2PlatformConfiguration}/{@code V2IdentityConfiguration} 的
 * 拒绝式桩兜底（与缓存开关同一条"严格互补、恰好一个 Bean"的纪律）。
 * {@code enabled=true} 时本文件的紧凑构造器逐项校验必填参数——渠道密钥不允许
 * "缺了就跳过"的兜底，缺参让上下文刷新失败，把故障压回发布窗口。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(V2AdapterConfiguration.V2ExternalProperties.class)
public class V2AdapterConfiguration {

    // ---------------------------------------------------------------- 韧性指标桥

    /**
     * 指标实现按运行时可用性选择：有 MeterRegistry（actuator 装配）→ Micrometer；
     * 没有（极简测试上下文）→ noop。刻意用 {@link ObjectProvider} 在 Bean 创建期解析——
     * {@code @ConditionalOnBean(MeterRegistry)} 写在组件扫描的用户配置里不可靠
     * （用户配置先于自动配置解析，彼时 MeterRegistry 的 Bean 定义还不存在，条件恒 false，
     * 指标会静默退化成 noop）。
     */
    @Bean
    AdapterMetrics adapterMetrics(ObjectProvider<MeterRegistry> meterRegistries) {
        MeterRegistry registry = meterRegistries.getIfAvailable();
        if (registry == null) {
            return AdapterMetrics.noop();
        }
        return (component, operation, outcome, latencyMs) -> {
            registry.counter("feige_v2_adapter_calls_total",
                    "component", component, "operation", operation, "outcome", outcome).increment();
            registry.timer("feige_v2_adapter_latency_seconds",
                    "component", component, "operation", operation).record(java.time.Duration.ofMillis(latencyMs));
        };
    }

    @Bean
    V2Metrics v2Metrics(ObjectProvider<MeterRegistry> meterRegistries) {
        MeterRegistry registry = meterRegistries.getIfAvailable();
        return registry == null ? V2Metrics.noop() : new MicrometerV2Metrics(registry);
    }

    // ---------------------------------------------------------------- 配置绑定

    /**
     * 绑定 {@code feige.v2.*} 外部能力段。{@code enabled=true} 时对应段必填字段缺一即
     * 绑定失败（启动失败）——能力开关打开却给不出端点/凭证，是配置错误不是降级场景。
     */
    @ConfigurationProperties(prefix = "feige.v2")
    public record V2ExternalProperties(Search search, Storage storage, VirusScan virusScan,
                                       Ai ai, Notification notification) {

        public record Search(boolean enabled, String uris, String indexPrefix, String username, String password,
                             boolean trustAll, Duration connectTimeout, Duration readTimeout) {

            public Search {
                Objects.requireNonNull(indexPrefix, "search.index-prefix");
                if (enabled) {
                    requireText("search.uris", uris);
                    connectTimeout = requirePositive("search.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("search.read-timeout", readTimeout);
                }
            }
        }

        public record Storage(boolean enabled, String endpoint, String region, String bucket,
                              String accessKey, String secretKey, Duration connectTimeout, Duration readTimeout) {

            public Storage {
                if (enabled) {
                    requireText("storage.endpoint", endpoint);
                    requireText("storage.region", region);
                    requireText("storage.bucket", bucket);
                    requireText("storage.access-key", accessKey);
                    requireText("storage.secret-key", secretKey);
                    connectTimeout = requirePositive("storage.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("storage.read-timeout", readTimeout);
                }
            }
        }

        public record VirusScan(boolean enabled, String host, int port,
                                Duration connectTimeout, Duration readTimeout) {

            public VirusScan {
                if (enabled) {
                    requireText("virus-scan.host", host);
                    connectTimeout = requirePositive("virus-scan.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("virus-scan.read-timeout", readTimeout);
                }
            }
        }

        public record Ai(boolean enabled, String baseUrl, String apiKey, String model,
                         Duration connectTimeout, Duration readTimeout) {

            public Ai {
                if (enabled) {
                    requireText("ai.base-url", baseUrl);
                    requireText("ai.api-key", apiKey);
                    requireText("ai.model", model);
                    connectTimeout = requirePositive("ai.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("ai.read-timeout", readTimeout);
                }
            }
        }

        public record Notification(Sms sms, Push push, Websocket websocket, Wechat wechat) {
        }

        public record Sms(boolean enabled, String endpoint, String authHeaderName, String authHeaderValue,
                          Duration connectTimeout, Duration readTimeout) {

            public Sms {
                if (enabled) {
                    requireText("notification.sms.endpoint", endpoint);
                    requireText("notification.sms.auth-header-name", authHeaderName);
                    requireText("notification.sms.auth-header-value", authHeaderValue);
                    connectTimeout = requirePositive("notification.sms.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("notification.sms.read-timeout", readTimeout);
                }
            }
        }

        public record Push(boolean enabled, String endpoint, String authHeaderName, String authHeaderValue,
                           Duration connectTimeout, Duration readTimeout) {

            public Push {
                if (enabled) {
                    requireText("notification.push.endpoint", endpoint);
                    requireText("notification.push.auth-header-name", authHeaderName);
                    requireText("notification.push.auth-header-value", authHeaderValue);
                    connectTimeout = requirePositive("notification.push.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("notification.push.read-timeout", readTimeout);
                }
            }
        }

        public record Websocket(boolean enabled) {
        }

        /**
         * 微信小程序订阅消息渠道。
         *
         * <p><b>enabled=true 时不强制要求 templates 非空</b>：与 SMS/PUSH 不同，订阅消息的
         * 模板 ID 是按"通知 kind"逐个在微信公众平台申请的（订单状态/骑手接单/评论回复/举报结果
         * 各一个模板），申请周期由产品侧走。配置缺失模板 ID 的 kind 时，适配器在投递时对该 kind
         * 显式 fail-closed（非重试，降级站内信），而不是启动失败——这样产品可以先申请一个模板、
         * 灰度接一个事件，其余 kind 继续走站内信，不用等四类模板全部申请完才开渠道。
         *
         * <p>access_token 复用 {@code feige.v2.identity.wechat.app-id/app-secret}（同小程序 appid），
         * 此处不重复配。
         */
        public record Wechat(boolean enabled,
                             java.util.Map<String, String> templates,
                             String defaultPage,
                             Duration connectTimeout,
                             Duration readTimeout) {

            public Wechat {
                templates = templates == null ? java.util.Map.of() : java.util.Map.copyOf(templates);
                if (enabled) {
                    connectTimeout = requirePositive("notification.wechat.connect-timeout", connectTimeout);
                    readTimeout = requirePositive("notification.wechat.read-timeout", readTimeout);
                }
            }
        }

        private static void requireText(String name, String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalStateException("feige.v2." + name + " 未配置：能力开关已打开，必填参数缺一即启动失败");
            }
        }

        private static Duration requirePositive(String name, Duration duration) {
            if (duration == null || duration.isZero() || duration.isNegative()) {
                throw new IllegalStateException("feige.v2." + name + " 必须为正时长");
            }
            return duration;
        }
    }

    // ---------------------------------------------------------------- 通知渠道真适配器

    // 渠道三个真适配器（sms/push/websocket）的注册在 V2PlatformConfiguration——与各渠道的
    // 拒绝式桩写在同一文件，保证"同一渠道恰好一个 Bean"一眼可查。这里若再注册一份，
    // 开关打开时会出现重复渠道 Bean（NotificationApplicationService 直接拒绝装配）。

    // ---------------------------------------------------------------- 能力矩阵守卫（P0-4a / P0-2 第 3 条）

    /**
     * 启动期生产能力矩阵：所有单例就绪后逐项校验必需能力，任何一项仍是拒绝式桩即抛异常
     * 拒绝启动。强制条件：{@code feige.v2.capabilities.enforce=true}，或（未显式配置时）
     * 激活 profile 含 {@code prod}/{@code staging}；必需能力清单
     * {@code feige.v2.capabilities.required}（逗号分隔）缺省为全部登记项。
     */
    @Bean
    V2ProductionCapabilityGuard v2ProductionCapabilityGuard(
            @Value("${feige.v2.capabilities.enforce:}") String enforce,
            @Value("${feige.v2.capabilities.required:}") String required,
            @Value("${spring.profiles.active:dev}") String activeProfiles,
            @Value("${feige.v2.events.transport:memory}") String transport,
            com.feige.v2.platform.search.SearchPort searchPort,
            com.feige.v2.platform.port.BlobStorageGateway blobStorage,
            com.feige.v2.platform.port.VirusScanGateway virusScan,
            com.feige.v2.platform.ai.AiGatewayPort aiGateway,
            com.feige.v2.identity.port.VerificationEvidencePort evidence,
            com.feige.v2.money.port.PaymentGatewayPort paymentGateway,
            com.feige.v2.money.port.CallbackSignatureVerifier callbackVerifier,
            com.feige.v2.content.port.ContentCachePort contentCache,
            java.util.List<com.feige.v2.platform.port.NotificationChannelGateway> notificationChannels) {
        java.util.Map<String, java.util.function.Supplier<String>> checks = new java.util.LinkedHashMap<>();
        checks.put("events-transport-rabbit", () ->
                "rabbit".equalsIgnoreCase(transport.trim()) ? null
                        : "feige.v2.events.transport=" + transport + "（生产/多副本必须 rabbit）");
        checks.put("search", () -> searchPort instanceof com.feige.v2.infrastructure.search.UnavailableSearchAdapter
                ? "检索仍是降级桩（UnavailableSearchAdapter），接入 ES 并置 feige.v2.search.enabled=true"
                : null);
        checks.put("blob-storage", () ->
                blobStorage instanceof com.feige.v2.infrastructure.storage.UnconfiguredBlobStorageAdapter
                        ? "对象存储仍是拒绝式桩，配置 feige.v2.storage.* 后启用"
                        : null);
        checks.put("virus-scan", () ->
                virusScan instanceof com.feige.v2.infrastructure.mediascan.UnconfiguredVirusScanAdapter
                        ? "病毒扫描仍是拒绝式桩，配置 feige.v2.virus-scan.* 后启用"
                        : null);
        checks.put("ai-gateway", () ->
                aiGateway instanceof com.feige.v2.infrastructure.ai.UnconfiguredAiGatewayAdapter
                        ? "AI 网关仍是拒绝式桩，配置 feige.v2.ai.* 后启用"
                        : null);
        checks.put("verification-evidence", () ->
                evidence instanceof com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter
                        ? "认证材料存储仍是拒绝式桩，配置 feige.v2.storage.* 后启用"
                        : null);
        checks.put("payment-gateway", () ->
                paymentGateway instanceof com.feige.v2.money.port.UnconfiguredPaymentGateway
                        ? "支付渠道仍是拒绝式桩，配置 feige.v2.payment.wechat.* 后启用"
                        : null);
        checks.put("payment-callback-verifier", () ->
                callbackVerifier instanceof com.feige.v2.money.port.UnconfiguredCallbackSignatureVerifier
                        ? "回调验签器仍是拒绝式桩，配置 feige.v2.payment.wechat.* 后启用"
                        : null);
        checks.put("content-cache", () ->
                contentCache instanceof com.feige.v2.infrastructure.cache.UnconfiguredContentCacheAdapter
                        ? "内容缓存仍是拒绝式桩，置 feige.v2.cache.enabled=true（Redis）"
                        : null);
        for (com.feige.v2.platform.port.NotificationChannelGateway channelGateway : notificationChannels) {
            String channel = channelGateway.channel().name().toLowerCase(java.util.Locale.ROOT);
            checks.put("notification-" + channel, () ->
                    channelGateway instanceof com.feige.v2.infrastructure.db.platform.UnconfiguredNotificationChannelAdapter
                            ? "通知渠道 " + channel + " 仍是拒绝式桩，配置 feige.v2.notification." + channel + ".* 后启用"
                            : null);
        }
        return new V2ProductionCapabilityGuard(
                V2ProductionCapabilityGuard.Settings.of(enforce, required, activeProfiles, transport), checks);
    }
}
