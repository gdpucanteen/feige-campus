package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.content.port.ContentReviewSlaProbe;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 人工审核超时 Gauge（OBSERVABILITY.md §3.7）：送审后超过 4 小时仍未出结论的条数，拉模式暴露。
 *
 * <p>与 {@link EventBacklogGauges} 同一套桥接纪律：Gauge 只能绑定强引用的瞬时值，
 * 所以用定时刷新的 {@link AtomicLong} 承接探针结果；<b>拉取失败保留上次快照并 ERROR</b>——
 * 监控链路自身故障时"显示旧值"比"读数消失"更利于告警连续性。
 *
 * <p>启动后、第一轮刷新前读数是 0，这格含义是"还没测过"而不是"没有超时"；本指标不做
 * {@code absent()} 判据（Prometheus 侧无法区分这两种 0，靠告警规则也分不出来），
 * 值班若怀疑探针停摆看 ERROR 日志与 {@code feige_v2_outbox_*} 那组同频刷新的读数。
 *
 * <p>指标名即契约（§3），改动必须同步 OBSERVABILITY.md 与
 * {@code docker-v2/monitoring/rules/v2-alerts.yml}。
 */
public final class ContentReviewSlaGauges {

    private static final Logger log = LoggerFactory.getLogger(ContentReviewSlaGauges.class);

    private final ContentReviewSlaProbe probe;
    private final AtomicLong overdueCount = new AtomicLong();

    public ContentReviewSlaGauges(ContentReviewSlaProbe probe, MeterRegistry registry) {
        this.probe = Objects.requireNonNull(probe, "probe");
        Gauge.builder("feige_v2_content_review_overdue_count", overdueCount, AtomicLong::doubleValue)
                .description("进入人工审核队列已超过 SLA（送审 + 4 小时）仍未出结论的条数，整表口径")
                .register(Objects.requireNonNull(registry, "registry"));
    }

    /** 由调度器周期调用；探针异常不外抛，否则一次数据库抖动会让调度任务停止。 */
    public void refresh() {
        try {
            overdueCount.set(probe.overdueReviewCount());
        } catch (RuntimeException ex) {
            log.error("人审超时探针失败，保留上次快照", ex);
        }
    }

    /** 当前快照（单测用：既要能断言 Gauge 绑的是这个容器，也要能断言失败时它没被动过）。 */
    public long overdueCountSnapshot() {
        return overdueCount.get();
    }
}
