package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.commerce.port.CommerceAnomalyProbe;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 交易/跑腿异常路径 Gauge 的发射面（OBSERVABILITY.md §3.8，P2-13）。
 *
 * <p>这组读数此前**一条都不存在**：告警规则、看板、发布门禁里的名字拼错一个字符就永远匹配不到
 * 序列，而值班看到的是"一切正常"。所以这里既钉名字（契约），也钉 label（身份）与"消失即归零"。
 */
class CommerceAnomalyGaugesTest {

    private static final String OLDEST = "feige_v2_timeout_failure_oldest_seconds";
    private static final String BACKLOG = "feige_v2_timeout_failure_backlog";
    private static final String DISPUTED = "feige_v2_errand_disputed_orders";
    private static final String LOCKED = "feige_v2_errand_receipt_locked_orders";

    private SimpleMeterRegistry registry;
    private ScriptedProbe probe;
    private CommerceAnomalyGauges gauges;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        probe = new ScriptedProbe();
        gauges = new CommerceAnomalyGauges(probe, registry);
    }

    @Test
    @DisplayName("三条无标签读数在构造期就注册：不依赖第一轮刷新，刷新前的 0 含义是'还没测过'")
    void singleValueGaugesAreRegisteredAtConstruction() {
        assertThat(registry.find(OLDEST).gauge()).isNotNull();
        assertThat(registry.find(DISPUTED).gauge()).isNotNull();
        assertThat(registry.find(LOCKED).gauge()).isNotNull();
        assertThat(registry.get(OLDEST).gauge().value()).isZero();

        probe.oldest = 900L;
        probe.disputed = 3L;
        probe.locked = 2L;
        gauges.refresh();

        assertThat(registry.get(OLDEST).gauge().value()).isEqualTo(900.0);
        assertThat(registry.get(DISPUTED).gauge().value()).isEqualTo(3.0);
        assertThat(registry.get(LOCKED).gauge().value()).isEqualTo(2.0);
        assertThat(gauges.oldestSecondsSnapshot()).isEqualTo(900L);
        assertThat(gauges.disputedOrdersSnapshot()).isEqualTo(3L);
        assertThat(gauges.receiptLockedOrdersSnapshot()).isEqualTo(2L);
    }

    @Test
    @DisplayName("积压 Gauge 的身份是三个 label：同一失败账上的不同组合各占一条序列")
    void backlogGaugeCarriesAllThreeLabels() {
        probe.backlog.put(key("SETTLEMENT_SUBMIT", "errand_order", "RETRY"), 4L);
        probe.backlog.put(key("SETTLEMENT_SUBMIT", "errand_order", "DEAD_LETTER"), 1L);

        gauges.refresh();

        assertThat(registry.get(BACKLOG)
                .tag("timeout_kind", "SETTLEMENT_SUBMIT")
                .tag("aggregate_type", "errand_order")
                .tag("state", "RETRY").gauge().value()).isEqualTo(4.0);
        assertThat(registry.get(BACKLOG)
                .tag("timeout_kind", "SETTLEMENT_SUBMIT")
                .tag("aggregate_type", "errand_order")
                .tag("state", "DEAD_LETTER").gauge().value()).isEqualTo(1.0);
        // 多对一是关键：同一类超时同时挂两种聚合，若把 label 当"分组属性"放进 description，
        // 同组其余组合的数字会被 Micrometer 丢掉（EventBacklogGauges 那处实测踩过的坑）
        assertThat(registry.find(BACKLOG).gauges()).hasSize(2);
    }

    @Test
    @DisplayName("排空即归零：本轮不再出现的 key 必须回到 0，否则'排除了没有'永远无法被证明")
    void vanishedBacklogKeysFallBackToZero() {
        probe.backlog.put(key("PAYMENT_TIMEOUT", "secondhand_order", "RETRY"), 7L);
        gauges.refresh();
        assertThat(registry.get(BACKLOG)
                .tag("timeout_kind", "PAYMENT_TIMEOUT").tag("aggregate_type", "secondhand_order")
                .tag("state", "RETRY").gauge().value()).isEqualTo(7.0);

        probe.backlog.clear();
        gauges.refresh();

        assertThat(registry.get(BACKLOG)
                .tag("timeout_kind", "PAYMENT_TIMEOUT").tag("aggregate_type", "secondhand_order")
                .tag("state", "RETRY").gauge().value())
                .as("只 set 返回项的话这条 Gauge 会永远停在最后一次的非零读数上（2026-09-21 实测）")
                .isZero();
        assertThat(gauges.backlogSnapshot().values()).allSatisfy(value -> assertThat(value.get()).isZero());
    }

    @Test
    @DisplayName("探针异常：不外抛（一次数据库抖动不能让调度任务停摆），且保留上次快照")
    void probeFailureKeepsLastSnapshot() {
        probe.oldest = 120L;
        probe.disputed = 2L;
        probe.locked = 1L;
        gauges.refresh();

        probe.failBacklog = true;
        probe.failOldest = true;
        probe.failDisputed = true;
        probe.failLocked = true;

        assertThatCode(gauges::refresh).doesNotThrowAnyException();

        assertThat(gauges.oldestSecondsSnapshot())
                .as("刷新失败时显示旧值，而不是把读数抹成 0 假装健康")
                .isEqualTo(120L);
        assertThat(gauges.disputedOrdersSnapshot()).isEqualTo(2L);
        assertThat(gauges.receiptLockedOrdersSnapshot()).isEqualTo(1L);
    }

    @Test
    @DisplayName("四条读数各自独立失败：一条探针坏掉不影响其余三条照常刷新")
    void oneFailedProbeDoesNotFreezeTheOthers() {
        probe.failBacklog = true;
        probe.oldest = 42L;
        probe.disputed = 6L;
        probe.locked = 0L;

        gauges.refresh();

        assertThat(gauges.oldestSecondsSnapshot())
                .as("积压探针抛异常不得让后三条读数一起冻住")
                .isEqualTo(42L);
        assertThat(gauges.disputedOrdersSnapshot()).isEqualTo(6L);
    }

    // ------------------------------------------------------------------ 假探针

    /** 只建模 Gauge 看得见的四件事；四个 fail* 开关让"各条独立失败"可以被驱动。 */
    private static final class ScriptedProbe implements CommerceAnomalyProbe {

        private final Map<BacklogKey, Long> backlog = new LinkedHashMap<>();
        private long oldest;
        private long disputed;
        private long locked;
        private final AtomicInteger calls = new AtomicInteger();
        private boolean failBacklog;
        private boolean failOldest;
        private boolean failDisputed;
        private boolean failLocked;

        @Override
        public Map<BacklogKey, Long> timeoutFailureBacklog() {
            calls.incrementAndGet();
            if (failBacklog) {
                throw new IllegalStateException("注入的积压探针失败");
            }
            return Map.copyOf(backlog);
        }

        @Override
        public long oldestTimeoutFailureSeconds() {
            if (failOldest) {
                throw new IllegalStateException("注入的最老年龄探针失败");
            }
            return oldest;
        }

        @Override
        public long disputedErrandOrderCount() {
            if (failDisputed) {
                throw new IllegalStateException("注入的异议订单探针失败");
            }
            return disputed;
        }

        @Override
        public long receiptLockedOrderCount() {
            if (failLocked) {
                throw new IllegalStateException("注入的锁定订单探针失败");
            }
            return locked;
        }

        int backlogCalls() {
            return calls.get();
        }
    }

    private static CommerceAnomalyProbe.BacklogKey key(String kind, String type, String state) {
        return new CommerceAnomalyProbe.BacklogKey(kind, type, state);
    }
}
