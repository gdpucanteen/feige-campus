package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.content.port.ContentReviewSlaProbe;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 人审超时 Gauge 的发射面（OBSERVABILITY.md §3.7）：告警规则引用的是这个名字，
 * 拼错一个字符规则就永远匹配不到序列，而值班看到的是"没有超时"。
 */
class ContentReviewSlaGaugesTest {

    private static final String METRIC = "feige_v2_content_review_overdue_count";

    @Test
    @DisplayName("Gauge 名即契约：刷新后 Prometheus 侧取到的就是探针那条读数")
    void gaugeExposesProbeSnapshot() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AtomicLong probeValue = new AtomicLong(0L);
        ContentReviewSlaGauges gauges = new ContentReviewSlaGauges(probeValue::get, registry);

        // 注册即存在（构造期），第一轮刷新前读 0 —— 这格的含义是"还没测过"，见类注释
        assertThat(registry.find(METRIC).gauge()).as("构造期就注册，不依赖第一轮刷新").isNotNull();
        assertThat(registry.get(METRIC).gauge().value()).isZero();

        probeValue.set(7L);
        gauges.refresh();
        assertThat(registry.get(METRIC).gauge().value()).isEqualTo(7.0);
        assertThat(gauges.overdueCountSnapshot()).isEqualTo(7L);

        probeValue.set(0L);
        gauges.refresh();
        assertThat(registry.get(METRIC).gauge().value())
                .as("超时排空后读数必须回到 0，否则这条告警只会一直响")
                .isZero();
    }

    @Test
    @DisplayName("探针异常：不外抛（一次数据库抖动不能让调度任务停摆），且保留上次快照")
    void probeFailureKeepsLastSnapshot() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AtomicInteger calls = new AtomicInteger();
        ContentReviewSlaProbe flaky = () -> {
            if (calls.incrementAndGet() > 1) {
                throw new IllegalStateException("BadSqlGrammarException: 真进程里列名写错就是这个形状");
            }
            return 4L;
        };
        ContentReviewSlaGauges gauges = new ContentReviewSlaGauges(flaky, registry);

        gauges.refresh();
        // 第二次探针抛异常：异常必须在 refresh 内部消化，否则调度线程停摆、Gauge 冻在旧值上无人知晓
        assertThatCode(gauges::refresh).doesNotThrowAnyException();

        assertThat(gauges.overdueCountSnapshot())
                .as("刷新失败时显示旧值，而不是把读数抹成 0 假装健康")
                .isEqualTo(4L);
        assertThat(registry.get(METRIC).gauge().value()).isEqualTo(4.0);
    }
}
