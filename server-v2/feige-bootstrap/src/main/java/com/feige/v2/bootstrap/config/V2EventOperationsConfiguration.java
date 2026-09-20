package com.feige.v2.bootstrap.config;

import java.util.Objects;

import com.feige.v2.bootstrap.event.EventBacklogGauges;
import com.feige.v2.bootstrap.event.MicrometerEventBusMetrics;
import com.feige.v2.infrastructure.rabbit.RabbitDeadLetterRedrive;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.DeadLetterReplayService;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.port.DeadLetterRedrive;
import com.feige.v2.platform.port.EventBacklogProbe;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 事件总线运营件装配（HANDOFF §24 W5-4/5/6）：DLQ 重驱、死信重放应用服务、
 * 事件总线指标与积压 Gauge。
 *
 * <p>重放入口 {@link DeadLetterReplayService#replay} 当前只暴露给运维路径（管理端
 * Controller 属 Task 11/13 交付面），本配置先把 Bean 与调度装配齐；积压 Gauge 的
 * 指标名与告警阈值是对外契约，见 OBSERVABILITY.md §3/§4 与
 * {@code docker-v2/monitoring/rules/v2-alerts.yml}。
 */
@Configuration(proxyBeanMethods = false)
public class V2EventOperationsConfiguration {

    @Bean
    DeadLetterRedrive deadLetterRedrive(ConnectionFactory connectionFactory) {
        return new RabbitDeadLetterRedrive(connectionFactory);
    }

    @Bean
    DeadLetterReplayService deadLetterReplayService(com.feige.v2.platform.port.DeadLetterRepository deadLetters,
                                                    com.feige.v2.platform.port.InboxRepository inbox,
                                                    DeadLetterRedrive redrive, TimeProvider time) {
        return new DeadLetterReplayService(deadLetters, inbox, redrive, time);
    }

    @Bean
    EventBusMetrics eventBusMetrics(MeterRegistry registry) {
        return new MicrometerEventBusMetrics(registry);
    }

    @Bean
    EventBacklogGauges eventBacklogGauges(EventBacklogProbe probe, MeterRegistry registry) {
        return new EventBacklogGauges(probe, registry);
    }

    /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度。 */
    @Bean
    EventBacklogRefresher eventBacklogRefresher(EventBacklogGauges gauges) {
        Objects.requireNonNull(gauges, "gauges");
        return new EventBacklogRefresher(gauges);
    }

    static final class EventBacklogRefresher {

        private final EventBacklogGauges gauges;

        EventBacklogRefresher(EventBacklogGauges gauges) {
            this.gauges = gauges;
        }

        @Scheduled(fixedDelayString = "${feige.v2.events.backlog.poll-interval:15s}")
        public void refresh() {
            gauges.refresh();
        }
    }
}
