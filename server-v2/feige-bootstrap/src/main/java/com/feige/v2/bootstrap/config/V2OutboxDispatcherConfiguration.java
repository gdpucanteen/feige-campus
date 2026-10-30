package com.feige.v2.bootstrap.config;

import java.time.Duration;
import java.util.UUID;

import com.feige.v2.bootstrap.event.OutboxDispatcher;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.EventBusMetrics;
import com.feige.v2.platform.event.OutboxPublisher;
import com.feige.v2.platform.event.RetryPolicy;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.OutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Outbox 分发循环的装配：把 {@link OutboxPublisher}（平台上下文的纯 Java 编排）
 * 与 {@code feige.v2.events.outbox.*} 配置拼成可被 {@code @Scheduled} 驱动的 worker。
 *
 * <p>{@code worker-id} 是租约互斥的署名：多副本部署必须逐副本互异（k8s 用 Pod 名注入），
 * 留空时用随机短后缀兜底——单机随便起两个进程也不会互相顶掉对方的租约，代价是日志里
 * 的署名不可读，生产应当显式配置。
 */
@Configuration(proxyBeanMethods = false)
public class V2OutboxDispatcherConfiguration {

    @Bean
    OutboxDispatcher outboxDispatcher(OutboxRepository outbox,
                                      EventTransport transport,
                                      DeadLetterRepository deadLetters,
                                      TimeProvider time,
                                      EventBusMetrics eventBusMetrics,
                                      @Value("${feige.v2.events.outbox.lease:30s}") Duration lease,
                                      @Value("${feige.v2.events.outbox.max-attempts:8}") int maxAttempts,
                                      @Value("${feige.v2.events.outbox.batch-size:100}") int batchSize,
                                      @Value("${feige.v2.events.outbox.worker-id:}") String configuredWorkerId,
                                      org.springframework.beans.factory.ObjectProvider<V2Metrics> metrics) {
        OutboxPublisher publisher = new OutboxPublisher(outbox, transport, deadLetters, time, lease,
                new RetryPolicy(Duration.ofSeconds(2), Duration.ofMinutes(15), maxAttempts), eventBusMetrics);
        publisher.setMetrics(metrics.getIfAvailable(V2Metrics::noop));
        String workerId = configuredWorkerId == null || configuredWorkerId.isBlank()
                ? "outbox-" + UUID.randomUUID().toString().substring(0, 8)
                : configuredWorkerId.trim();
        return new OutboxDispatcher(publisher, workerId, batchSize);
    }
}
