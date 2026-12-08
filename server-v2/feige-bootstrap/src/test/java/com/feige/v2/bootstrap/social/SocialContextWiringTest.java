package com.feige.v2.bootstrap.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import com.feige.v2.bootstrap.config.V2InfrastructureConfiguration;
import com.feige.v2.bootstrap.config.V2Secrets;
import com.feige.v2.bootstrap.config.V2SocialConfiguration;
import com.feige.v2.commerce.application.SecondhandSettingsApplicationService;
import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.infrastructure.db.social.JooqCommentRepository;
import com.feige.v2.infrastructure.db.social.JooqConsultationFirstContactRepository;
import com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.config.SocialConfiguration;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ConsultationFirstContactRepository;
import com.feige.v2.social.port.ContentModerationPort;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 社交上下文装配（V2SocialConfiguration）：十四个适配器 Bean + 一次 compose 出七个应用服务。
 * 不起真库——装配期只构造适配器，DSLContext 用替身满足构造参数（与 EventTransportWiringTest
 * 同一口径）；内容策略给真实 ContentAccessPolicy 实例（策略引擎是真的，两个查询端口用替身——
 * 策略矩阵本身在 feige-content 侧验证）。
 */
class SocialContextWiringTest {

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
            // 装配期只构造适配器，不触库；mock 即可满足构造参数
            return Mockito.mock(org.jooq.DSLContext.class);
        }

        /**
         * content 组 Bean 的占位：真实 ContentAccessPolicy 由 content 上下文的装配按类型注册，
         * 生产侧接线与本测试同型——按类型注入，不认 Bean 名。
         */
        @Bean
        ContentAccessPolicy contentAccessPolicy() {
            return new ContentAccessPolicy(Mockito.mock(AccessPolicyRepository.class),
                    Mockito.mock(AuthorQueryPort.class), new AccessPolicyEngine(),
                    TimeProvider.fixed(Instant.parse("2026-09-18T10:00:00Z")));
        }

        /**
         * 媒体端口占位（V64 评论配图闸依赖它）：社交切片上下文没有存储装配，
         * 注入拒绝式实现——携带配图的写操作在此如实失败，切片内无配图路径不受影响。
         */
        @Bean
        com.feige.v2.content.port.MediaAccessPort mediaAccessPort() {
            return new com.feige.v2.infrastructure.storage.UnconfiguredMediaAccessAdapter();
        }

        /** A7b 桥接依赖占位：举报联动治理桥要拿 ContentApplicationService；装配测试给 mock 占位。 */
        @Bean
        com.feige.v2.content.application.ContentApplicationService contentApplicationService() {
            return Mockito.mock(com.feige.v2.content.application.ContentApplicationService.class);
        }

        /**
         * 私信装配依赖占位：生产由 commerce 配置提供（JooqConversationListingLinkPort），
         * 社交切片单独起上下文时用替身满足构造参数；端口行为在 infrastructure 侧测试。
         */
        @Bean
        com.feige.v2.social.port.ConversationListingLinkPort conversationListingLinkPort() {
            return Mockito.mock(com.feige.v2.social.port.ConversationListingLinkPort.class);
        }

        /** 生产从二手配置读取学校设置，独立社交上下文由替身提供该跨域依赖。 */
        @Bean
        SecondhandSettingsApplicationService secondhandSettingsApplicationService() {
            return Mockito.mock(SecondhandSettingsApplicationService.class);
        }

        /**
         * 咨询会话学生身份校验依赖占位：生产由 identity 配置提供；社交切片单独起上下文时用替身。
         */
        @Bean
        com.feige.v2.identity.application.StudentVerificationApplicationService studentVerificationApplicationService() {
            return Mockito.mock(com.feige.v2.identity.application.StudentVerificationApplicationService.class);
        }

        /** 校规工作流决策端口（V196）：生产由 identity 配置提供，社交切片测试用替身。 */
        @Bean
        com.feige.v2.contracts.access.ActionDecisionPort actionDecisionPort() {
            return Mockito.mock(com.feige.v2.contracts.access.ActionDecisionPort.class);
        }
    }

    private ApplicationContextRunner runner() {
        // 裸 Spring 上下文没有 Boot 的转换服务：@Value 的 Duration（"7d"）解析不出来，
        // 生产上由 SpringApplication 注册同一转换服务——这里显式补齐等价环境。
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class,
                        V2SocialConfiguration.class);
    }

    @Test
    @DisplayName("七个应用服务一次 compose：Bean 与 SocialServices 逐一同一实例（不是各 new 一套）")
    void socialServicesComposedExactlyOnce() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            SocialConfiguration.SocialServices services = context.getBean(SocialConfiguration.SocialServices.class);
            assertThat(context.getBean(NotificationApplicationService.class)).isSameAs(services.notifications());
            assertThat(context.getBean(CommentApplicationService.class)).isSameAs(services.comments());
            assertThat(context.getBean(ReactionApplicationService.class)).isSameAs(services.reactions());
            assertThat(context.getBean(FavoriteApplicationService.class)).isSameAs(services.favorites());
            assertThat(context.getBean(ReportApplicationService.class)).isSameAs(services.reports());
            assertThat(context.getBean(FollowApplicationService.class)).isSameAs(services.follows());
            assertThat(context.getBean(DirectMessageApplicationService.class)).isSameAs(services.messages());
        });
    }

    @Test
    @DisplayName("事件出口复用 V2InfrastructureConfiguration 的 socialEvents：Outbox 是唯一发布通道")
    void eventsFlowThroughSharedOutboxPublisher() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SocialConfiguration.PortBundle.class).events())
                    .isSameAs(context.getBean(DomainEventPublisher.class));
        });
    }

    @Test
    @DisplayName("实时投递接 InMemoryRealtimeDelivery（单实例档，跨实例待 rabbit 轮）")
    void realtimeWiredInMemoryDelivery() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(RealtimeDeliveryPort.class))
                    .isInstanceOf(InMemoryRealtimeDelivery.class);
        });
    }

    @Test
    @DisplayName("仓储与治理端口落到 jOOQ 适配器/聚合链桥（防静默换成内存实现）")
    void repositoriesAndGovernanceWireJooqAdapters() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(CommentRepository.class)).isInstanceOf(JooqCommentRepository.class);
            assertThat(context.getBean(ConsultationFirstContactRepository.class))
                    .isInstanceOf(JooqConsultationFirstContactRepository.class);
            // A7b：举报联动治理改走聚合链桥（委托 ContentApplicationService.moderate），不再 SQL 直改。
            assertThat(context.getBean(ContentModerationPort.class))
                    .isInstanceOf(com.feige.v2.bootstrap.config.ReportModerationBridge.class);
        });
    }

    @Test
    @DisplayName("运行参数为生产默认值（举报折叠阈值 5 等，见 SocialOperationSettings.productionDefaults）")
    void settingsAreProductionDefaults() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            // B5 二期：settings() 是供给器，取值语义不变（无覆盖行时解析回生产默认）
            assertThat(context.getBean(SocialConfiguration.class).settings().get())
                    .isEqualTo(com.feige.v2.social.config.SocialOperationSettings.productionDefaults());
        });
    }

    @Test
    @DisplayName("缺 ContentAccessPolicy Bean 时 fail-closed：上下文起不来，绝不本地复写访问策略")
    void missingContentAccessPolicyFailsClosed() {
        new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withBean(V2Secrets.class, () -> new V2Secrets(
                        new V2Secrets.Jwt("0123456789abcdef0123456789abcdef",
                                "fedcba9876543210fedcba9876543210fed", "feige-campus-v2",
                                Duration.ofMinutes(15), Duration.ofDays(30)),
                        new V2Secrets.Crypto(AES_B64, HMAC_B64)))
                .withBean(org.jooq.DSLContext.class, () -> Mockito.mock(org.jooq.DSLContext.class))
                // A7b 桥接与申诉用例的依赖占位：不给它们新的"缺 bean"噪音，
                // 让本测试的失败原因仍然唯一落在 ContentAccessPolicy 上（fail-closed 原意）。
                .withBean(com.feige.v2.content.application.ContentApplicationService.class,
                        () -> Mockito.mock(com.feige.v2.content.application.ContentApplicationService.class))
                .withUserConfiguration(V2InfrastructureConfiguration.class, V2SocialConfiguration.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining(ContentAccessPolicy.class.getName());
                });
    }
}
