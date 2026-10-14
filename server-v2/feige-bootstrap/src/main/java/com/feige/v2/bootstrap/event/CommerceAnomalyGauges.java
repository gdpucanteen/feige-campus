package com.feige.v2.bootstrap.event;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.commerce.port.CommerceAnomalyProbe;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 交易/跑腿异常路径 Gauge（OBSERVABILITY.md §3.8，P2-13）：把"资金与异常路径完全不可见"补成读数。
 *
 * <p>在此之前跑腿专属告警 0 条、{@code OBSERVABILITY.md} 零跑腿指标、发布观察窗口也无跑腿项，
 * 于是 P1-4 的超时任务永久失败、P1-5 的退款失败终结、收货码被暴力尝试锁定三件事
 * 在生产里全部只落日志——**日志不是告警面**。
 *
 * <p>与 {@link EventBacklogGauges}/{@link ContentReviewSlaGauges} 同一套桥接纪律：
 * Gauge 只能绑定强引用的瞬时值，所以用定时刷新的容器承接探针结果；
 * <b>拉取失败保留上次快照并 ERROR</b>（显示旧值比读数消失更利于告警连续性）；
 * 分组型读数走 {@link GaugeSnapshot#apply} 以保证"消失的 key 归零"（否则一条已清空的积压
 * 会永远停在最后一个非零读数上）。四组读数各自独立 try/catch：一条探针失败不影响其余三条。
 *
 * <p>启动后、第一轮刷新前全部读 0，含义是"还没测过"而不是"没有异常"。四条都不做
 * {@code absent()} 判据（Prometheus 无法区分这两种 0）。
 *
 * <p>指标名与 label 即契约（§3.8），改动必须同步 OBSERVABILITY.md 与
 * {@code docker-v2/monitoring/rules/v2-alerts.yml}。
 */
public final class CommerceAnomalyGauges {

    private static final Logger log = LoggerFactory.getLogger(CommerceAnomalyGauges.class);

    private final CommerceAnomalyProbe probe;
    private final MeterRegistry registry;
    /** 失败账三列组合 → 条数；Gauge 的身份就是这三列，见 {@link #registerBacklogGauge}。 */
    private final Map<CommerceAnomalyProbe.BacklogKey, AtomicLong> backlog = new ConcurrentHashMap<>();
    private final AtomicLong oldestSeconds = new AtomicLong();
    private final AtomicLong disputedOrders = new AtomicLong();
    private final AtomicLong receiptLockedOrders = new AtomicLong();

    public CommerceAnomalyGauges(CommerceAnomalyProbe probe, MeterRegistry registry) {
        this.probe = Objects.requireNonNull(probe, "probe");
        this.registry = Objects.requireNonNull(registry, "registry");
        Gauge.builder("feige_v2_timeout_failure_oldest_seconds", oldestSeconds, AtomicLong::doubleValue)
                .description("超时任务失败账中最早一条 first_failed_at 距今秒数（'这个单据已经坏了多久'）")
                .register(registry);
        Gauge.builder("feige_v2_errand_disputed_orders", disputedOrders, AtomicLong::doubleValue)
                .description("未裁决的跑腿异议订单条数（DISPUTED + POST_COMPLETION_DISPUTE）："
                        + "自动完结被阻断，用户已付款，只能人工裁决才能出清")
                .register(registry);
        Gauge.builder("feige_v2_errand_receipt_locked_orders", receiptLockedOrders, AtomicLong::doubleValue)
                .description("收货码处于锁定窗口内的订单条数（暴力猜测的安全信号）")
                .register(registry);
    }

    /** 由调度器周期调用；四组读数各自独立失败，一组探针异常不影响其余三组。 */
    public void refresh() {
        try {
            GaugeSnapshot.apply(backlog, probe.timeoutFailureBacklog(), this::registerBacklogGauge);
        } catch (RuntimeException ex) {
            log.error("超时失败账积压探针失败，保留上次快照", ex);
        }
        try {
            oldestSeconds.set(probe.oldestTimeoutFailureSeconds());
        } catch (RuntimeException ex) {
            log.error("超时失败账最老年龄探针失败，保留上次快照", ex);
        }
        try {
            disputedOrders.set(probe.disputedErrandOrderCount());
        } catch (RuntimeException ex) {
            log.error("跑腿异议订单探针失败，保留上次快照", ex);
        }
        try {
            receiptLockedOrders.set(probe.receiptLockedOrderCount());
        } catch (RuntimeException ex) {
            log.error("收货码锁定探针失败，保留上次快照", ex);
        }
    }

    /**
     * 三个 label 都必须在身份里：同一张失败账上不同 {@code timeout_kind}/{@code aggregate_type}
     * 的组合是**多对一**的（同一类超时同时挂跑腿与二手两种聚合），把它们当身份会让同组其余
     * 组合的数字被 Micrometer 丢掉——那正是 {@link EventBacklogGauges} 里
     * {@code registerOutboxGauge} 那处实测踩过的坑（同名 + 同标签只认第一个注册成功的 meter）。
     */
    private AtomicLong registerBacklogGauge(CommerceAnomalyProbe.BacklogKey key) {
        AtomicLong value = new AtomicLong();
        Gauge.builder("feige_v2_timeout_failure_backlog", value, AtomicLong::doubleValue)
                .tag("timeout_kind", key.timeoutKind())
                .tag("aggregate_type", key.aggregateType())
                .tag("state", key.state())
                .description("超时任务失败账条数，按 (超时类, 聚合类型, 状态) 分组；"
                        + "aggregate_type=errand_order 且 timeout_kind=SETTLEMENT_SUBMIT 即跑腿退款/结算失败面。"
                        + "state 取 TimeoutFailureLedger.State：RETRY 未达上限、DEAD_LETTER 已转死信（仍低频重放）")
                .register(registry);
        return value;
    }

    /** 当前快照（单测用：既要能断言 Gauge 绑的是这些容器，也要能断言失败时它们没被动过）。 */
    long oldestSecondsSnapshot() {
        return oldestSeconds.get();
    }

    long disputedOrdersSnapshot() {
        return disputedOrders.get();
    }

    long receiptLockedOrdersSnapshot() {
        return receiptLockedOrders.get();
    }

    Map<CommerceAnomalyProbe.BacklogKey, AtomicLong> backlogSnapshot() {
        return Map.copyOf(backlog);
    }
}
