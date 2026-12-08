package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Base64;

import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.config.ContentConfiguration;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.infrastructure.cache.UnconfiguredContentCacheAdapter;
import com.feige.v2.infrastructure.event.OutboxAppenders;
import com.feige.v2.infrastructure.search.MySqlMirrorSearchIndexAdapter;
import com.feige.v2.infrastructure.storage.JooqMediaAccessAdapter;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.infrastructure.storage.UnconfiguredMediaAccessAdapter;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 内容竖切片装配验证（HANDOFF：五上下文生产组装缺口之一）。
 *
 * <p>不起真库——jOOQ 适配器在装配期只被构造，不触库，DSLContext 用替身即可；
 * 本测试证明的是"端口→适配器→compose"这条链在真实 Spring 装配下能刷新成功、
 * fail-closed 桩落位正确、服务实例只 compose 一次。
 * 真库行为由 {@code V2SchemaInstallIT} / 竖切片 IT 覆盖。
 */
class ContentContextWiringTest {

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
        V2Secrets v2Secrets() {
            return new V2Secrets(
                    new V2Secrets.Jwt("0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210fed",
                            "feige-campus-v2", Duration.ofMinutes(15), Duration.ofDays(30)),
                    new V2Secrets.Crypto(AES_B64, HMAC_B64));
        }

        @Bean
        org.jooq.DSLContext dsl() {
            // 装配期只构造适配器，不触库；替身满足构造参数即可
            return org.mockito.Mockito.mock(org.jooq.DSLContext.class);
        }

        /**
         * 媒体应用服务：生产由媒体上下文提供；本测试只验转调边，用替身接住
         * {@code retireAfterContentDeletion} 的调用（真实现由 {@code MediaApplicationTest} 覆盖）。
         */
        @Bean
        MediaApplicationService mediaApplicationService() {
            return org.mockito.Mockito.mock(MediaApplicationService.class);
        }

        @Bean
        SearchMirrorStore searchMirrorStore() {
            return org.mockito.Mockito.mock(SearchMirrorStore.class);
        }

        /**
         * 内容装配新增的身份依赖：生产由 identity 配置提供（学生认证快照 + 租户归属），
         * 内容切片单独起上下文时用替身满足构造参数；身份行为在 identity 侧测试。
         */
        @Bean
        com.feige.v2.identity.application.StudentVerificationApplicationService studentVerificationApplicationService() {
            return org.mockito.Mockito.mock(
                    com.feige.v2.identity.application.StudentVerificationApplicationService.class);
        }

        @Bean
        com.feige.v2.identity.application.TenantApplicationService tenantApplicationService() {
            return org.mockito.Mockito.mock(com.feige.v2.identity.application.TenantApplicationService.class);
        }

        /** 校规工作流决策端口（V196）：生产由 identity 配置的 SchoolPolicyWorkflow 提供，切片测试用替身。 */
        @Bean
        com.feige.v2.contracts.access.ActionDecisionPort actionDecisionPort() {
            return org.mockito.Mockito.mock(com.feige.v2.contracts.access.ActionDecisionPort.class);
        }

        /** 论坛设置中心（B5）：空 store = 注册表默认（装配链 contentPolicyConfiguration 依赖它）。 */
        @Bean
        com.feige.v2.platform.operation.ForumSettingStore forumSettingStore() {
            // load 返回 empty = 无覆盖行，ForumSettingsService 回落注册表默认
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

        /**
         * 人审 SLA Gauge（{@code contentReviewSlaGauges}）硬依赖 {@code MeterRegistry}：真应用由
         * actuator + micrometer-registry-prometheus 装配提供，本测试是精简上下文，不起 Micrometer
         * ⇒ 补一个空注册中心（同 {@code ContentReviewSlaGaugesTest} 的 SimpleMeterRegistry）。
         * 不提供它，本类的上下文刷新会直接失败，五条断言全成空转。
         */
        @Bean
        io.micrometer.core.instrument.MeterRegistry meterRegistry() {
            return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        }
    }

    private ApplicationContextRunner runner() {
        // 裸 Spring 上下文没有 Boot 的转换服务：@Value 的 Duration（"7d"）解析不出来，
        // 生产上由 SpringApplication 注册同一转换服务——这里显式补齐等价环境（照 EventTransportWiringTest）。
        // V2InfrastructureConfiguration 一并入场：contentEvents（OutboxAppenders.ForContent）
        // 与 AesGcmCipher / HmacIndexer 原语 / TimeProvider 都由它提供，单独测本配置会漏掉真实依赖边。
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class,
                        V2ContentConfiguration.class);
    }

    @Test
    @DisplayName("上下文刷新成功：12 个端口全部落位，写侧与读侧应用服务同时存在")
    void contextStartsWithContentServices() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContentApplicationService.class);
            assertThat(context).hasSingleBean(ContentOutletService.class);
            assertThat(context).hasSingleBean(ContentConfiguration.ContentServices.class);
            assertThat(context).hasSingleBean(ContentConfiguration.PortBundle.class);
        });
    }

    @Test
    @DisplayName("只 compose 一次：写侧/读侧服务来自同一份 ContentServices（共享同一把策略闸门）")
    void servicesComeFromSingleCompose() {
        runner().run(context -> {
            ContentConfiguration.ContentServices services = context.getBean(
                    ContentConfiguration.ContentServices.class);
            assertThat(context.getBean(ContentApplicationService.class)).isSameAs(services.contents());
            assertThat(context.getBean(ContentOutletService.class)).isSameAs(services.outlets());
        });
    }

    @Test
    @DisplayName("未启用 ES 时内容搜索走带策略的 MySQL 镜像，缓存与媒体仍拒绝未配置能力")
    void failClosedStubsAreRegistered() {
        runner().run(context -> {
            assertThat(context.getBean(ContentCachePort.class))
                    .isInstanceOf(UnconfiguredContentCacheAdapter.class);
            assertThat(context.getBean(SearchIndexPort.class))
                    .isInstanceOf(MySqlMirrorSearchIndexAdapter.class);
            assertThat(context.getBean(MediaAccessPort.class))
                    .isInstanceOf(UnconfiguredMediaAccessAdapter.class);
        });
    }

    @Test
    @DisplayName("fail-closed 不是摆设：缓存读与媒体校验显式抛 CAPABILITY_NOT_CONFIGURED，而非静默空结果")
    void failClosedStubsRefuseInsteadOfSilentlySucceeding() {
        runner().run(context -> {
            ContentCachePort cache = context.getBean(ContentCachePort.class);
            assertThatThrownBy(() -> cache.get("v2:content:1:1:ANONYMOUS:detail:x"))
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
            MediaAccessPort media = context.getBean(MediaAccessPort.class);
            assertThatThrownBy(() -> media.requireUsable(1L, null, java.util.List.of()))
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        });
    }

    @Test
    @DisplayName("事件出口复用 V2InfrastructureConfiguration 的 contentEvents（OutboxAppenders.ForContent）")
    void domainEventsGoThroughSharedOutboxAppender() {
        runner().run(context -> {
            assertThat(context).hasSingleBean(com.feige.v2.content.port.DomainEventPublisher.class);
            assertThat(context.getBean(com.feige.v2.content.port.DomainEventPublisher.class))
                    .isInstanceOf(OutboxAppenders.ForContent.class);
            assertThat(context.getBean(ContentConfiguration.PortBundle.class).events())
                    .isSameAs(context.getBean(com.feige.v2.content.port.DomainEventPublisher.class));
        });
    }

    /**
     * 卡 #53 的装配半：内容侧"删帖→退休"级联已由 {@code ContentLifecycleTest#deleteCascadesMediaRetirement}
     * 钉住，缺的是<b>生产装配里这只端口到底有没有接媒体上下文</b>。{@code JooqMediaAccessAdapter}
     * 的单参构造默认 {@code Retirement.NONE}（沉默不退休），接线回退时编译、上下文刷新、内容侧单测
     * 全都照绿——只有"调一次端口，看媒体服务有没有被调到"能抓住它。
     */
    @Test
    @DisplayName("storage.enabled=true：删帖退休必须转调 MediaApplicationService，而不是沉默不退休")
    void deletionRetirementForwardsToMediaServiceWhenStorageEnabled() {
        runner().withPropertyValues("feige.v2.storage.enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            MediaAccessPort media = context.getBean(MediaAccessPort.class);
            assertThat(media).isInstanceOf(JooqMediaAccessAdapter.class);
            // 内容服务消费的是 PortBundle 里这只端口：它若被换成别的 bean，"删帖转调"在装配期就断了
            assertThat(context.getBean(ContentConfiguration.PortBundle.class).media()).isSameAs(media);

            MediaApplicationService platform = context.getBean(MediaApplicationService.class);
            org.mockito.Mockito.clearInvocations(platform);

            long tenantId = 7001L;
            PublicId contentId = PublicId.random();
            PublicId mediaId = PublicId.random();
            media.retireAfterContentDeletion(tenantId, contentId, java.util.List.of(
                    new com.feige.v2.content.domain.MediaRef(
                            new com.feige.v2.content.domain.MediaRef.PublicMediaId(mediaId.value()),
                            com.feige.v2.content.domain.MediaRef.Kind.IMAGE, 1L, null)));

            org.mockito.Mockito.verify(platform)
                    .retireAfterContentDeletion(tenantId, mediaId, contentId);
        });
    }
}
