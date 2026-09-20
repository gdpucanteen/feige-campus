package com.feige.v2.bootstrap.event;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.platform.port.EventBacklogProbe;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 事件积压 Gauge（OBSERVABILITY.md §3）：三张事实表 + outbox 的积压计数以拉模式暴露。
 *
 * <p>Gauge 只能注册强引用的瞬时值，而探针是"查询时才有值"——所以用一个定时刷新的快照
 * 容器做桥：{@code refresh()}（@Scheduled，15s 级）把探针结果写进 {@link ConcurrentHashMap}
 * 与 {@link AtomicLong}，Gauge 注册时绑定这些容器。拉取失败保留上一次快照并 ERROR——
 * 监控链路自身故障时"显示旧值"比"显示消失"更利于告警连续性。
 *
 * <p>指标名即契约（§3），改动必须同步 OBSERVABILITY.md 与
 * {@code docker-v2/monitoring/rules/v2-alerts.yml}。
 */
public final class EventBacklogGauges {

    private static final Logger log = LoggerFactory.getLogger(EventBacklogGauges.class);

    private final EventBacklogProbe probe;
    private final MeterRegistry registry;
    /** eventType → pending 数；Gauge 按 (queue_name, priority) 标签读取。 */
    private final Map<String, AtomicLong> outboxPending = new ConcurrentHashMap<>();
    private final AtomicLong outboxOldestSeconds = new AtomicLong();
    private final AtomicLong inboxUnprocessed = new AtomicLong();
    /** eventType → OPEN 死信数。 */
    private final Map<String, AtomicLong> deadLetterOpen = new ConcurrentHashMap<>();
    /** "jobType:state" → 条数。 */
    private final Map<String, AtomicLong> durableJobs = new ConcurrentHashMap<>();

    public EventBacklogGauges(EventBacklogProbe probe, MeterRegistry registry) {
        this.probe = Objects.requireNonNull(probe, "probe");
        this.registry = Objects.requireNonNull(registry, "registry");
        Gauge.builder("feige_v2_outbox_oldest_pending_seconds", outboxOldestSeconds, AtomicLong::doubleValue)
                .description("最老未投递 outbox 事件的年龄（秒），核心账务 RPO 判据")
                .register(registry);
        Gauge.builder("feige_v2_inbox_unprocessed", inboxUnprocessed, AtomicLong::doubleValue)
                .description("inbox_event 未收敛（RECEIVED/FAILED）条数")
                .register(registry);
    }

    /** 由调度器周期调用；一组失败不影响其余组指标的刷新。 */
    public void refresh() {
        try {
            probe.outboxPendingByEventType().forEach((eventType, count) ->
                    outboxPending.computeIfAbsent(eventType, this::registerOutboxGauge).set(count));
        } catch (RuntimeException ex) {
            log.error("outbox 积压探针失败，保留上次快照", ex);
        }
        try {
            outboxOldestSeconds.set(probe.outboxOldestPendingSeconds());
        } catch (RuntimeException ex) {
            log.error("outbox 最老年龄探针失败，保留上次快照", ex);
        }
        try {
            inboxUnprocessed.set(probe.inboxUnprocessed());
        } catch (RuntimeException ex) {
            log.error("inbox 积压探针失败，保留上次快照", ex);
        }
        try {
            probe.deadLetterOpenByEventType().forEach((eventType, count) ->
                    deadLetterOpen.computeIfAbsent(eventType, this::registerDeadLetterGauge).set(count));
        } catch (RuntimeException ex) {
            log.error("死信积压探针失败，保留上次快照", ex);
        }
        try {
            probe.durableJobsByTypeAndState().forEach((key, count) ->
                    durableJobs.computeIfAbsent(key, this::registerDurableJobGauge).set(count));
        } catch (RuntimeException ex) {
            log.error("durable_job 积压探针失败，保留上次快照", ex);
        }
    }

    Map<String, AtomicLong> snapshotOutboxPending() {
        return Map.copyOf(outboxPending);
    }

    private AtomicLong registerOutboxGauge(String eventType) {
        AtomicLong value = new AtomicLong();
        EventKind kind = kindOrNull(eventType);
        Gauge.builder("feige_v2_outbox_pending_count", value, AtomicLong::doubleValue)
                .tag("queue_name", kind == null ? "unknown" : kind.queueName())
                .tag("priority", kind == null ? "unknown" : kind.priority().name())
                .description("outbox_event 中 PENDING/PUBLISHING 条数（按事件类型）")
                .register(registry);
        return value;
    }

    private AtomicLong registerDeadLetterGauge(String eventType) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("feige_v2_dlq_open_count", value, AtomicLong::doubleValue)
                .tag("event_type", eventType)
                .description("state=OPEN 的死信条数，必须人工归零")
                .register(registry);
        return value;
    }

    private AtomicLong registerDurableJobGauge(String typeAndState) {
        AtomicLong value = new AtomicLong();
        int split = typeAndState.indexOf(':');
        String jobType = split > 0 ? typeAndState.substring(0, split) : typeAndState;
        String state = split > 0 ? typeAndState.substring(split + 1) : "unknown";
        Gauge.builder("feige_v2_durable_job_state", value, AtomicLong::doubleValue)
                .tag("job_type", jobType)
                .tag("state", state)
                .description("durable_job 状态分布")
                .register(registry);
        return value;
    }

    private EventKind kindOrNull(String eventType) {
        return java.util.Arrays.stream(EventKind.values())
                .filter(k -> k.eventType().equals(eventType))
                .findFirst()
                .orElse(null);
    }
}
