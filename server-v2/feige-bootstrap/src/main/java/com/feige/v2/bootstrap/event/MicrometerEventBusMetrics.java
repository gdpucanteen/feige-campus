package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.platform.event.EventBusMetrics;

/**
 * 事件总线指标的 Micrometer 实现（OBSERVABILITY.md §3 的 {@code feige_v2_*} 契约）。
 *
 * <p>只承载 Counter 类钩子；Gauge（积压三表计数）由 {@link EventBacklogGauges} 以拉模式
 * 暴露——计数器记录"发生了什么"，Gauge 记录"现在积着多少"。
 */
public final class MicrometerEventBusMetrics implements EventBusMetrics {

    /** 最近一批 Outbox 分发是否健康（dead==0）；1=健康 0=不健康，告警规则挂在它上面。 */
    public static final String GAUGE_OUTBOX_BATCH_HEALTHY = "feige_v2_outbox_batch_healthy";

    private final MeterRegistry registry;
    private final AtomicLong outboxBatchHealthy;

    public MicrometerEventBusMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.outboxBatchHealthy = new AtomicLong(1);
        registry.gauge(GAUGE_OUTBOX_BATCH_HEALTHY, outboxBatchHealthy);
        // 预注册死信计数器的零值样本（每个事件类型 × INBOX/OUTBOX），否则正常启动时
        // feige_v2_dead_letter_total 在第一次死信前不存在，观察窗口的 increase() 会得到
        // 空向量 NODATA（2026-12-19 观察窗口实测）；死信是零容忍门禁，不能让“未发生”
        // 变成“无法判定”。
        for (EventKind kind : EventKind.values()) {
            for (String sourceTable : new String[] {"INBOX", "OUTBOX"}) {
                registry.counter("feige_v2_dead_letter_total",
                        "source_table", sourceTable,
                        "event_type", kind.eventType());
            }
        }
    }

    @Override
    public void onDeadLetter(String sourceTable, String eventType) {
        Counter.builder("feige_v2_dead_letter_total")
                .tag("source_table", sourceTable)
                .tag("event_type", eventType)
                .description("死信计数（outbox/inbox 消费与投递侧汇总）")
                .register(registry)
                .increment();
    }

    @Override
    public void onOutboxBatch(int claimed, int dead) {
        outboxBatchHealthy.set(dead == 0 ? 1 : 0);
        if (claimed <= 0) {
            return;
        }
        Counter.builder("feige_v2_outbox_publish_total")
                .tag("queue_name", "all")
                .tag("outcome", dead == 0 ? "ok" : "error")
                .description("Outbox 发布尝试结果")
                .register(registry)
                .increment(claimed);
    }

    @Override
    public void onInboxDuplicate(String consumerGroup) {
        Counter.builder("feige_v2_inbox_duplicate_total")
                .tag("consumer_group", consumerGroup)
                .description("Inbox 幂等命中的重复投递")
                .register(registry)
                .increment();
    }

    @Override
    public void onInboxPayloadConflict(String consumerGroup) {
        Counter.builder("feige_v2_inbox_payload_conflict_total")
                .tag("consumer_group", consumerGroup)
                .description("同 eventId 不同 payload_hash：重放被篡改（P0）")
                .register(registry)
                .increment();
    }
}
