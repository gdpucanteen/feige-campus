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
    /** eventType → pending 数；Gauge 的身份含 event_type（队列/优先级只是属性标签，见 registerOutboxGauge）。 */
    private final Map<String, AtomicLong> outboxPending = new ConcurrentHashMap<>();
    private final AtomicLong outboxOldestSeconds = new AtomicLong();
    private final AtomicLong inboxUnprocessed = new AtomicLong();
    /** eventType → OPEN 死信数。 */
    private final Map<String, AtomicLong> deadLetterOpen = new ConcurrentHashMap<>();
    /** "jobType:state" → 条数。 */
    private final Map<String, AtomicLong> durableJobs = new ConcurrentHashMap<>();
    /** durable_job 停滞总值（FAILED/BLOCKED + 到期 RUNNING；OBSERVABILITY §3.1 的 STALLED 序列）。 */
    private final AtomicLong durableJobsStalled = new AtomicLong();
    /** kind → 未关闭补偿工单数。 */
    private final Map<String, AtomicLong> compensationOpen = new ConcurrentHashMap<>();
    /** channel → 未决回调数。 */
    private final Map<String, AtomicLong> callbackUnresolved = new ConcurrentHashMap<>();

    public EventBacklogGauges(EventBacklogProbe probe, MeterRegistry registry) {
        this.probe = Objects.requireNonNull(probe, "probe");
        this.registry = Objects.requireNonNull(registry, "registry");
        Gauge.builder("feige_v2_outbox_oldest_pending_seconds", outboxOldestSeconds, AtomicLong::doubleValue)
                .description("最老未投递（非终态）outbox 事件的年龄（秒），核心账务 RPO 判据")
                .register(registry);
        Gauge.builder("feige_v2_inbox_unprocessed", inboxUnprocessed, AtomicLong::doubleValue)
                .description("inbox_event 未收敛（RECEIVED/FAILED）条数")
                .register(registry);
        // STALLED 是跨类型合计值（无 job_type 标签）：FAILED/BLOCKED + 租约到期的 RUNNING。
        // 不与分组序列（job_type/state 标签）相加——那会把 FAILED/BLOCKED 数两遍。
        Gauge.builder("feige_v2_durable_job_state", durableJobsStalled, AtomicLong::doubleValue)
                .tag("state", "STALLED")
                .description("durable_job 停滞总值：FAILED/BLOCKED（不会自愈）+ 持锁 worker 已死的到期 RUNNING；"
                        + "跨类型合计，不与分组序列求和相加")
                .register(registry);
    }

    /** 由调度器周期调用；一组失败不影响其余组指标的刷新。 */
    public void refresh() {
        try {
            applyByType(outboxPending, probe.outboxPendingByEventType(), this::registerOutboxGauge);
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
            applyByType(deadLetterOpen, probe.deadLetterOpenByEventType(), this::registerDeadLetterGauge);
        } catch (RuntimeException ex) {
            log.error("死信积压探针失败，保留上次快照", ex);
        }
        try {
            applyByType(durableJobs, probe.durableJobsByTypeAndState(), this::registerDurableJobGauge);
        } catch (RuntimeException ex) {
            log.error("durable_job 积压探针失败，保留上次快照", ex);
        }
        try {
            durableJobsStalled.set(probe.durableJobsStalled());
        } catch (RuntimeException ex) {
            log.error("durable_job 停滞探针失败，保留上次快照", ex);
        }
        try {
            applyByType(compensationOpen, probe.compensationCasesOpenByKind(),
                    this::registerCompensationOpenGauge);
        } catch (RuntimeException ex) {
            log.error("补偿工单未关闭数探针失败，保留上次快照", ex);
        }
        try {
            applyByType(callbackUnresolved, probe.paymentCallbacksUnresolvedByChannel(),
                    this::registerCallbackUnresolvedGauge);
        } catch (RuntimeException ex) {
            log.error("回调未决数探针失败，保留上次快照", ex);
        }
    }

    /**
     * 按 key 刷新分组型 Gauge，并把这次结果里<b>没出现</b>的 key 归零。
     *
     * <p>归零这一步不能省：GROUP BY 不再返回某个事件类型，意味着它的积压已经清空，而不是
     * "没有新数据"——只 set 返回项的话，那条 Gauge 会永远停在最后一次的非零读数上。
     * 活进程实测（2026-09-21）：outbox 排空后 {@code feige_v2_outbox_oldest_pending_seconds}
     * 正确回到 0，而 {@code feige_v2_outbox_pending_count} 仍报 1.0，
     * 于是"排除了没有"这件事在这条指标上永远无法被证明，告警也只能一直响。
     *
     * <p>实现落到 {@link GaugeSnapshot}：这条纪律的消费方已不止一处，
     * 各写一遍等于给下一个读数的作者留一次"漏一句"的机会。
     */
    private static void applyByType(Map<String, AtomicLong> live, Map<String, Long> fresh,
                                    java.util.function.Function<String, AtomicLong> registrar) {
        GaugeSnapshot.apply(live, fresh, registrar);
    }

    Map<String, AtomicLong> snapshotOutboxPending() {
        return Map.copyOf(outboxPending);
    }

    private AtomicLong registerOutboxGauge(String eventType) {
        AtomicLong value = new AtomicLong();
        EventKind kind = kindOrNull(eventType);
        Gauge.builder("feige_v2_outbox_pending_count", value, AtomicLong::doubleValue)
                // event_type 必须在标签里：队列/优先级这组标签是**多对一**的（28 个 EventKind 只落在
                // 11 组上，money/CRITICAL 一组就挂着 7 个类型；登记表之外的类型还全挤在 unknown/unknown）。
                // Micrometer 对"同名 + 同标签"只认第一个注册成功的 meter，后面的 register() 拿到的是既有
                // meter，而我仍把新的 AtomicLong 存进快照容器 ⇒ 那些类型的条数写进了没人读的对象，
                // 监控与告警永远看不见它们（而且"哪个类型可见"取决于第一次 GROUP BY 的顺序，重启都不稳定）。
                .tag("event_type", eventType)
                .tag("queue_name", kind == null ? "unknown" : kind.queueName())
                .tag("priority", kind == null ? "unknown" : kind.priority().name())
                .description("outbox_event 中未投递（非终态，含会被重新抢占的 FAILED）条数；按事件类型一条，"
                        + "队列口径用 sum by (queue_name, priority) 聚合")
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
                .description("durable_job 未收敛状态分布（SUCCEEDED 是历史，不进读数）")
                .register(registry);
        return value;
    }

    private AtomicLong registerCompensationOpenGauge(String kind) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("feige_v2_compensation_case_open", value, AtomicLong::doubleValue)
                .tag("kind", kind)
                .description("compensation_case 未关闭（OPEN/IN_REVIEW）条数，按差异类型分组")
                .register(registry);
        return value;
    }

    private AtomicLong registerCallbackUnresolvedGauge(String channel) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("feige_v2_payment_callback_unresolved_count", value, AtomicLong::doubleValue)
                .tag("channel", channel)
                .description("payment_callback_inbox 中未决（RECEIVED）回调条数，按渠道分组")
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
