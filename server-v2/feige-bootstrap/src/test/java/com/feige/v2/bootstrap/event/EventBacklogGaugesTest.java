package com.feige.v2.bootstrap.event;

import java.util.Map;

import com.feige.v2.platform.port.EventBacklogProbe;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EventBacklogGauges} 的拉模式桥接测试（W5-5）：refresh 把探针快照写进 Gauge，
 * 探针失败保留上次快照（监控链路自身故障不丢告警连续性）。
 */
class EventBacklogGaugesTest {

    private static final class FakeProbe implements EventBacklogProbe {

        private Map<String, Long> outbox = Map.of();
        private long oldest;
        private long inbox;
        private Map<String, Long> dead = Map.of();
        private Map<String, Long> jobs = Map.of();
        private long stalled;
        private Map<String, Long> compensation = Map.of();
        private Map<String, Long> callbacks = Map.of();
        private boolean failNext;
        private boolean failStalledNext;

        @Override public Map<String, Long> outboxPendingByEventType() {
            if (failNext) { throw new IllegalStateException("probe down"); }
            return outbox;
        }
        @Override public long outboxOldestPendingSeconds() { return oldest; }
        @Override public long inboxUnprocessed() { return inbox; }
        @Override public Map<String, Long> deadLetterOpenByEventType() { return dead; }
        @Override public Map<String, Long> durableJobsByTypeAndState() { return jobs; }
        @Override public long durableJobsStalled() {
            if (failStalledNext) { throw new IllegalStateException("stalled probe down"); }
            return stalled;
        }
        @Override public Map<String, Long> compensationCasesOpenByKind() { return compensation; }
        @Override public Map<String, Long> paymentCallbacksUnresolvedByChannel() { return callbacks; }
    }

    private FakeProbe probe;
    private SimpleMeterRegistry registry;
    private EventBacklogGauges gauges;

    @BeforeEach
    void setUp() {
        probe = new FakeProbe();
        registry = new SimpleMeterRegistry();
        gauges = new EventBacklogGauges(probe, registry);
    }

    @Test
    @DisplayName("资金积压 Gauge：补偿工单未关闭数/回调未决数按标签呈现，清空后归零")
    void moneyGaugesTrackProbeAndResetToZero() {
        probe.compensation = Map.of("LEDGER_IMBALANCE", 2L);
        probe.callbacks = Map.of("WECHAT", 3L);

        gauges.refresh();

        assertThat(registry.get("feige_v2_compensation_case_open")
                .tag("kind", "LEDGER_IMBALANCE").gauge().value()).isEqualTo(2d);
        assertThat(registry.get("feige_v2_payment_callback_unresolved_count")
                .tag("channel", "WECHAT").gauge().value()).isEqualTo(3d);

        probe.compensation = Map.of();
        probe.callbacks = Map.of();
        gauges.refresh();

        assertThat(registry.get("feige_v2_compensation_case_open")
                .tag("kind", "LEDGER_IMBALANCE").gauge().value())
                .as("队列清空后必须回 0，否则告警永远响")
                .isZero();
        assertThat(registry.get("feige_v2_payment_callback_unresolved_count")
                .tag("channel", "WECHAT").gauge().value()).isZero();
    }

    @Test
    @DisplayName("refresh 后 Gauge 呈现探针快照，outbox 标签映射 queue_name/priority")
    void refreshPublishesSnapshot() {
        probe.outbox = Map.of("payment.succeeded", 12L);
        probe.oldest = 42L;
        probe.inbox = 3L;
        probe.dead = Map.of("secondhand.shipped", 2L);
        probe.jobs = Map.of("CHANNEL_REFUND:RETRY", 5L, "CLOSE_EXPIRED_PAYMENT:READY", 1L);
        probe.stalled = 7L;

        gauges.refresh();

        assertThat(registry.get("feige_v2_outbox_pending_count")
                .tag("queue_name", "feige.v2.money.queue").tag("priority", "CRITICAL")
                .gauge().value()).isEqualTo(12.0);
        assertThat(registry.get("feige_v2_outbox_oldest_pending_seconds").gauge().value()).isEqualTo(42.0);
        assertThat(registry.get("feige_v2_inbox_unprocessed").gauge().value()).isEqualTo(3.0);
        assertThat(registry.get("feige_v2_dlq_open_count").tag("event_type", "secondhand.shipped")
                .gauge().value()).isEqualTo(2.0);
        assertThat(registry.get("feige_v2_durable_job_state")
                .tag("job_type", "CHANNEL_REFUND").tag("state", "RETRY").gauge().value()).isEqualTo(5.0);
        assertThat(registry.get("feige_v2_durable_job_state")
                .tag("job_type", "CLOSE_EXPIRED_PAYMENT").tag("state", "READY").gauge().value()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("STALLED 停滞总值跟随探针刷新；探针失败保留上次快照（O-02 接线口径）")
    void stalledTotalTracksProbeAndKeepsSnapshotOnFailure() {
        probe.stalled = 4L;
        gauges.refresh();
        assertThat(registry.get("feige_v2_durable_job_state")
                .tag("state", "STALLED").gauge().value())
                .as("countStalled 口径（FAILED/BLOCKED + 到期 RUNNING）必须进读数")
                .isEqualTo(4.0);

        probe.stalled = 0L;
        gauges.refresh();
        assertThat(registry.get("feige_v2_durable_job_state")
                .tag("state", "STALLED").gauge().value())
                .as("全部处置完毕后必须归零，否则告警下不去")
                .isZero();

        probe.stalled = 9L;
        probe.failStalledNext = true;
        gauges.refresh();
        assertThat(registry.get("feige_v2_durable_job_state")
                .tag("state", "STALLED").gauge().value())
                .as("停滞探针失败保留上次快照（0），不跳到失败前的脏值")
                .isZero();
    }

    @Test
    @DisplayName("探针失败保留上次快照（Gauge 不消失，告警连续性优先）")
    void probeFailureKeepsLastSnapshot() {
        probe.inbox = 9L;
        gauges.refresh();

        probe.failNext = true;
        probe.outbox = Map.of("payment.succeeded", 77L);
        gauges.refresh();

        // inbox 的非探针路径已更新为 9；outbox 抛错保留上一次（空）快照，未出现 77 的 Gauge
        assertThat(registry.get("feige_v2_inbox_unprocessed").gauge().value()).isEqualTo(9.0);
        assertThat(registry.find("feige_v2_outbox_pending_count").gauges()).isEmpty();
    }

    @Test
    @DisplayName("分组聚合里消失的 key 必须归零（GROUP BY 不再返回 ≠ 没有新数据）")
    void drainedKeysResetToZero() {
        probe.outbox = Map.of("payment.succeeded", 12L, "w7.gauges.transient", 3L);
        probe.dead = Map.of("secondhand.shipped", 2L);
        probe.jobs = Map.of("CHANNEL_REFUND:RETRY", 5L);
        gauges.refresh();
        assertThat(pendingOf("payment.succeeded")).isEqualTo(12.0);
        assertThat(pendingOf("w7.gauges.transient")).isEqualTo(3.0);

        // 那一类排空了：聚合语句不再返回它。Gauge 若停在最后一次非零读数，告警就永远下不去。
        probe.outbox = Map.of("payment.succeeded", 12L);
        probe.dead = Map.of();
        probe.jobs = Map.of();
        gauges.refresh();

        assertThat(pendingOf("w7.gauges.transient")).as("已排空的类型").isZero();
        assertThat(pendingOf("payment.succeeded")).as("仍在积压的类型不受影响").isEqualTo(12.0);
        assertThat(registry.get("feige_v2_dlq_open_count").tag("event_type", "secondhand.shipped")
                .gauge().value()).isZero();
        assertThat(registry.get("feige_v2_durable_job_state")
                .tag("job_type", "CHANNEL_REFUND").tag("state", "RETRY").gauge().value()).isZero();
    }

    /** 已知事件类型带 EventKind 的队列/优先级标签，未知类型统一 unknown/unknown。 */
    private double pendingOf(String eventType) {
        io.micrometer.core.instrument.Gauge gauge = registry.find("feige_v2_outbox_pending_count")
                .tag("event_type", eventType).gauge();
        assertThat(gauge).as("eventType=" + eventType + " 的 Gauge 应当已注册").isNotNull();
        return gauge.value();
    }

    /**
     * 同一条队列 + 同一优先级上挂着好几个事件类型（money/CRITICAL 这一组就有 7 个）：
     * 每个类型都必须有自己的读数。Micrometer 对"同名 + 同标签"的 meter 只保留第一个注册成功的，
     * 后注册的拿到的是既有 meter，我这边却把新的 AtomicLong 存进了快照容器 —— 于是后面那些类型
     * 的数字写进了没人读的容器里，监控与告警永远看不见它们（标签越粗，被吞掉的类型越多）。
     */
    @Test
    @DisplayName("同队列同优先级的多个事件类型各自都要有读数（标签身份不得相撞）")
    void siblingEventTypesEachGetTheirOwnMeter() {
        probe.outbox = Map.of("payment.succeeded", 12L, "refund.succeeded", 30L, "settlement.requested", 5L);

        gauges.refresh();

        java.util.Collection<io.micrometer.core.instrument.Gauge> group = registry.find("feige_v2_outbox_pending_count")
                .tag("queue_name", "feige.v2.money.queue").tag("priority", "CRITICAL").gauges();
        assertThat(group).as("三个类型应当有三条读数").hasSize(3);
        assertThat(group.stream().mapToDouble(io.micrometer.core.instrument.Gauge::value).sum())
                .as("三条读数之和就是这一组标签下的总积压").isEqualTo(47.0);
        assertThat(pendingOf("payment.succeeded")).isEqualTo(12.0);
        assertThat(pendingOf("refund.succeeded")).isEqualTo(30.0);
        assertThat(pendingOf("settlement.requested")).isEqualTo(5.0);
    }

    @Test
    @DisplayName("登记表之外的事件类型也不得互相顶掉（未知类型全落在 unknown 标签上）")
    void unknownEventTypesDoNotOverwriteEachOther() {
        probe.outbox = Map.of("w7.first.unknown", 3L, "w7.second.unknown", 8L);

        gauges.refresh();

        assertThat(pendingOf("w7.first.unknown")).isEqualTo(3.0);
        assertThat(pendingOf("w7.second.unknown")).isEqualTo(8.0);
    }
}
