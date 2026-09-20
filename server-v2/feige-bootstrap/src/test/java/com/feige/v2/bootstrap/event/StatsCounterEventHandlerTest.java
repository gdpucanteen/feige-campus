package com.feige.v2.bootstrap.event;

import java.util.Map;

import com.feige.v2.bootstrap.event.EventConsumerTestSupport.FakeStatsCounters;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link StatsCounterEventHandler} 的消费契约测试（W5-3）：
 * 负载四字段 → {@code stats_counter} 增量投影；坏负载一律死信。
 */
class StatsCounterEventHandlerTest {

    private static final long TENANT = 7L;

    private FakeStatsCounters counters;
    private StatsCounterEventHandler handler;

    @BeforeEach
    void setUp() {
        counters = new FakeStatsCounters();
        handler = new StatsCounterEventHandler(counters);
    }

    @Test
    @DisplayName("负载四字段 → increment 调用，租户取自信封")
    void incrementsCounterFromPayload() {
        PublicId subjectId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.STATS_COUNTER_INCREMENTED,
                PublicId.random().value(), TENANT, subjectId, Map.of(
                        "subjectType", "content", "subjectId", subjectId.value(),
                        "metric", "views", "delta", 1));

        String summary = handler.onCounterIncremented(envelope);

        assertThat(summary).isEqualTo("stats-increment:content:" + subjectId.value() + ":views:1");
        assertThat(counters.increments).hasSize(1);
        FakeStatsCounters.Increment call = counters.increments.get(0);
        assertThat(call.tenantId()).isEqualTo(TENANT);
        assertThat(call.subjectType()).isEqualTo("content");
        assertThat(call.subjectId()).isEqualTo(subjectId);
        assertThat(call.metric()).isEqualTo("views");
        assertThat(call.delta()).isEqualTo(1L);
    }

    @Test
    @DisplayName("负 delta 允许（撤销点赞等反向事实）")
    void negativeDeltaAllowed() {
        PublicId subjectId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.STATS_COUNTER_INCREMENTED,
                PublicId.random().value(), TENANT, subjectId, Map.of(
                        "subjectType", "content", "subjectId", subjectId.value(),
                        "metric", "likes", "delta", -1));

        handler.onCounterIncremented(envelope);

        assertThat(counters.increments.get(0).delta()).isEqualTo(-1L);
    }

    @Test
    @DisplayName("缺 metric：VALIDATION_FAILED（死信），不落半条计数")
    void missingMetricFails() {
        PublicId subjectId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.STATS_COUNTER_INCREMENTED,
                PublicId.random().value(), TENANT, subjectId, Map.of(
                        "subjectType", "content", "subjectId", subjectId.value(), "delta", 1));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.onCounterIncremented(envelope))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(counters.increments).isEmpty();
    }

    @Test
    @DisplayName("delta 为 0：死信（零增量无事实含义，出现即生产者漂移）")
    void zeroDeltaFails() {
        PublicId subjectId = PublicId.random();
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.STATS_COUNTER_INCREMENTED,
                PublicId.random().value(), TENANT, subjectId, Map.of(
                        "subjectType", "content", "subjectId", subjectId.value(),
                        "metric", "views", "delta", 0));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.onCounterIncremented(envelope))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(counters.increments).isEmpty();
    }

    @Test
    @DisplayName("信封缺 tenantId：死信（计数按租户隔离，主键含 tenant_id）")
    void missingTenantFails() {
        PublicId subjectId = PublicId.random();
        // tenantId 传 0 → requireTenant 判死信
        DomainEventEnvelope<?> envelope = EventConsumerTestSupport.envelope(EventKind.STATS_COUNTER_INCREMENTED,
                PublicId.random().value(), 0L, subjectId, Map.of(
                        "subjectType", "content", "subjectId", subjectId.value(),
                        "metric", "views", "delta", 1));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.onCounterIncremented(envelope))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(counters.increments).isEmpty();
    }
}
