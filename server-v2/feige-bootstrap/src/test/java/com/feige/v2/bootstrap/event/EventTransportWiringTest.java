package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Base64;

import com.feige.v2.bootstrap.config.V2InfrastructureConfiguration;
import com.feige.v2.bootstrap.config.V2OutboxDispatcherConfiguration;
import com.feige.v2.bootstrap.config.V2Secrets;
import com.feige.v2.infrastructure.event.InMemoryEventTransport;
import com.feige.v2.infrastructure.rabbit.RabbitEventPublisher;
import com.feige.v2.platform.port.EventTransport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 事件传输装配（HANDOFF §5 缺口）：transport=memory|rabbit 切换、未知取值 fail-closed、
 * OutboxDispatcher 装配齐整。不起真 broker——rabbit 分支只验证 Bean 类型。
 */
class EventTransportWiringTest {

    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);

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
        org.jooq.DSLContext dsl() {
            // 装配期只构造适配器，不触库；mock 即可满足构造参数
            return org.mockito.Mockito.mock(org.jooq.DSLContext.class);
        }
    }

    private ApplicationContextRunner runner() {
        // 裸 Spring 上下文没有 Boot 的转换服务：@Value 的 Duration（"7d"/"30s"）解析不出来，
        // 生产上由 SpringApplication 注册同一转换服务——这里显式补齐等价环境。
        // EventBusMetrics：W5 起 OutboxDispatcher 装配的必选依赖，切片里给 noop 替身
        //（生产 Bean 在 V2EventOperationsConfiguration 的 MicrometerEventBusMetrics）。
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory()
                        .setConversionService(ApplicationConversionService.getSharedInstance()))
                .withBean(com.feige.v2.platform.event.EventBusMetrics.class,
                        com.feige.v2.platform.event.EventBusMetrics::noop)
                .withUserConfiguration(SupportBeans.class, V2InfrastructureConfiguration.class);
    }

    @Test
    @DisplayName("默认 transport=memory：生产装配拿到 InMemoryEventTransport（本地/单机档）")
    void defaultsToMemoryTransport() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(EventTransport.class)).isInstanceOf(InMemoryEventTransport.class);
        });
    }

    @Test
    @DisplayName("transport=rabbit：装配 RabbitEventPublisher（只验类型，不连 broker）")
    void rabbitModeWiresRabbitPublisher() {
        runner()
                .withPropertyValues("feige.v2.events.transport=rabbit")
                // RabbitTemplate 的构造需要 ConnectionFactory：用替身连接工厂，不连 broker。
                .withBean("rabbitTemplate", RabbitTemplate.class,
                        () -> new RabbitTemplate(org.mockito.Mockito
                                .mock(org.springframework.amqp.rabbit.connection.ConnectionFactory.class)))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EventTransport.class)).isInstanceOf(RabbitEventPublisher.class);
                });
    }

    @Test
    @DisplayName("transport=rabbit 但没有 RabbitTemplate：上下文刷新失败（响铃而不是静默降级 memory）")
    void rabbitModeWithoutTemplateFailsFast() {
        runner()
                .withPropertyValues("feige.v2.events.transport=rabbit")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("未知取值 fail-closed：上下文刷新失败，绝不静默落回 memory 吞事件")
    void unknownTransportFailsClosed() {
        runner()
                .withPropertyValues("feige.v2.events.transport=carrier-pigeon")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage(
                            "feige.v2.events.transport 只支持 memory|rabbit，实际: carrier-pigeon");
                });
    }

    @Test
    @DisplayName("OutboxDispatcher 装配齐整：workerId 未配置时自动生成互异署名")
    void dispatcherWiredWithGeneratedWorkerId() {
        runner()
                .withUserConfiguration(V2OutboxDispatcherConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    OutboxDispatcher dispatcher = context.getBean(OutboxDispatcher.class);
                    assertThat(dispatcher.workerId()).startsWith("outbox-");
                    assertThat(dispatcher.batchSize()).isEqualTo(100);
                });
    }

    @Test
    @DisplayName("显式 worker-id 原样生效（k8s 用 Pod 名注入租约署名）")
    void dispatcherHonorsConfiguredWorkerId() {
        runner()
                .withPropertyValues("feige.v2.events.outbox.worker-id=pod-a-7")
                .withUserConfiguration(V2OutboxDispatcherConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OutboxDispatcher.class).workerId()).isEqualTo("pod-a-7");
                });
    }
}
