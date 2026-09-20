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
        private boolean failNext;

        @Override public Map<String, Long> outboxPendingByEventType() {
            if (failNext) { throw new IllegalStateException("probe down"); }
            return outbox;
        }
        @Override public long outboxOldestPendingSeconds() { return oldest; }
        @Override public long inboxUnprocessed() { return inbox; }
        @Override public Map<String, Long> deadLetterOpenByEventType() { return dead; }
        @Override public Map<String, Long> durableJobsByTypeAndState() { return jobs; }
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
    @DisplayName("refresh 后 Gauge 呈现探针快照，outbox 标签映射 queue_name/priority")
    void refreshPublishesSnapshot() {
        probe.outbox = Map.of("payment.succeeded", 12L);
        probe.oldest = 42L;
        probe.inbox = 3L;
        probe.dead = Map.of("secondhand.shipped", 2L);
        probe.jobs = Map.of("CHANNEL_REFUND:RETRY", 5L, "CLOSE_EXPIRED_PAYMENT:READY", 1L);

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
}
