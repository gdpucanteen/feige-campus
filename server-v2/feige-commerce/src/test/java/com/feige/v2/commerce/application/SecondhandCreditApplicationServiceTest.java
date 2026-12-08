package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.function.Supplier;

import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 二手信用分（V41）：事件驱动、重放幂等、分值收敛。
 * 假件把"事件唯一键 + 分值 CAS"的语义钉在与真仓储一致的位置——
 * fake 不这么做的话，"至少一次投递不重复计分"这条最该被测的规则就测不到。
 */
class SecondhandCreditApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-30T08:00:00Z");

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final InMemoryCreditStore store = new InMemoryCreditStore();
    private final SnapshotUnitOfWork unitOfWork = new SnapshotUnitOfWork(store);
    private final SecondhandCreditApplicationService service = new SecondhandCreditApplicationService(
            store, time, unitOfWork);

    private ActiveTenant actor;

    @BeforeEach
    void setUp() {
        actor = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1, java.util.Set.of());
    }

    @Test
    @DisplayName("无事件：初始分 100 但数据不足，前端展示'暂无足够交易数据'")
    void newUserHasInsufficientData() {
        var view = service.scoreOf(actor);
        assertThat(view.score()).isEqualTo(100);
        assertThat(view.sufficientData()).isFalse();
    }

    @Test
    @DisplayName("订单完成：买卖双方各 +2（满分封顶）；同一订单事件重放不重复计分")
    void tradeCompletedScoresBothPartiesOnce() {
        PublicId orderId = PublicId.random();
        PublicId buyer = actor.actorId();
        PublicId seller = PublicId.random();
        store.seedScore(TENANT, buyer, 95);
        store.seedScore(TENANT, seller, 95);

        service.onTradeCompleted(TENANT, orderId, buyer, seller, T0);
        service.onTradeCompleted(TENANT, orderId, buyer, seller, T0);

        assertThat(service.scoreOf(actor).score()).isEqualTo(97);
        assertThat(service.scoreOf(actor).sufficientData()).isTrue();
        // 重放只落一次事实：事件数不翻倍
        assertThat(store.eventCount(TENANT, buyer)).isEqualTo(1);
        assertThat(store.eventCount(TENANT, seller)).isEqualTo(1);
    }

    @Test
    @DisplayName("仲裁败诉 -10；分值下限收敛到 0，不出现负分")
    void arbitrationLossClampsAtZero() {
        PublicId orderId = PublicId.random();
        store.seedScore(TENANT, actor.actorId(), 5);
        service.onArbitrationLoss(TENANT, orderId, actor.actorId(), T0);

        assertThat(service.scoreOf(actor).score()).isZero();
    }

    @Test
    @DisplayName("分值上限收敛到 100")
    void scoreClampsAtHundred() {
        store.seedScore(TENANT, actor.actorId(), 99);
        service.onTradeCompleted(TENANT, PublicId.random(), actor.actorId(), PublicId.random(), T0);
        assertThat(service.scoreOf(actor).score()).isEqualTo(100);
    }

    @Test
    @DisplayName("分值写失败必须回滚事件，重投不会被 dedupe 挡住而永久丢分")
    void scoreFailureRollsBackEventSoReplayAppliesOnce() {
        PublicId orderId = PublicId.random();
        store.seedScore(TENANT, actor.actorId(), 95);
        store.failNextScoreUpdates(1);

        assertThatThrownBy(() -> service.onTradeCompleted(TENANT, orderId, actor.actorId(), PublicId.random(), T0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IT 注入分值写失败");
        assertThat(store.eventCount(TENANT, actor.actorId())).isZero();
        assertThat(service.scoreOf(actor).score()).isEqualTo(95);

        service.onTradeCompleted(TENANT, orderId, actor.actorId(), PublicId.random(), T0);
        service.onTradeCompleted(TENANT, orderId, actor.actorId(), PublicId.random(), T0);

        assertThat(service.scoreOf(actor).score()).isEqualTo(97);
        assertThat(store.eventCount(TENANT, actor.actorId())).isEqualTo(1);
    }

    @Test
    @DisplayName("CAS 预算耗尽必须回滚且不得标记完成，重投最终只加一次")
    void exhaustedCasRollsBackAndReplayEventuallyAppliesOnce() {
        PublicId orderId = PublicId.random();
        store.seedScore(TENANT, actor.actorId(), 95);
        store.failNextCasAttempts(3);

        assertThatThrownBy(() -> service.onTradeCompleted(TENANT, orderId, actor.actorId(), PublicId.random(), T0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CAS");
        assertThat(store.eventCount(TENANT, actor.actorId())).isZero();
        assertThat(service.scoreOf(actor).score()).isEqualTo(95);

        service.onTradeCompleted(TENANT, orderId, actor.actorId(), PublicId.random(), T0);

        assertThat(service.scoreOf(actor).score()).isEqualTo(97);
        assertThat(store.eventCount(TENANT, actor.actorId())).isEqualTo(1);
    }

    /** 与真实 UnitOfWork 相同的外层回滚语义；快照让内存仓储也能验证原子性。 */
    private static final class SnapshotUnitOfWork implements UnitOfWork {
        private final InMemoryCreditStore store;

        private SnapshotUnitOfWork(InMemoryCreditStore store) {
            this.store = store;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            var scores = copyMap(store.scores);
            var events = copyMap(store.events);
            var applied = copySet(store.applied);
            var counts = copyMap(store.eventCounts);
            try {
                return action.get();
            } catch (RuntimeException | Error ex) {
                store.scores.clear();
                store.scores.putAll(scores);
                store.events.clear();
                store.events.putAll(events);
                store.applied.clear();
                store.applied.putAll(applied);
                store.eventCounts.clear();
                store.eventCounts.putAll(counts);
                throw ex;
            }
        }

        private static <K, V> java.util.Map<Long, java.util.Map<K, V>> copyMap(
                java.util.Map<Long, java.util.Map<K, V>> source) {
            java.util.Map<Long, java.util.Map<K, V>> copy = new java.util.HashMap<>();
            source.forEach((tenant, values) -> copy.put(tenant, new java.util.HashMap<>(values)));
            return copy;
        }

        private static java.util.Map<Long, java.util.Set<String>> copySet(
                java.util.Map<Long, java.util.Set<String>> source) {
            java.util.Map<Long, java.util.Set<String>> copy = new java.util.HashMap<>();
            source.forEach((tenant, values) -> copy.put(tenant, new java.util.HashSet<>(values)));
            return copy;
        }
    }

    /**
     * 最小内存版：与 jOOQ 真仓储同一组判据——
     * record 返回 false 当且仅当 (tenant, dedupeKey) 唯一键冲突；score 更新走 version CAS。
     */
    private static final class InMemoryCreditStore implements SecondhandCreditRepository {

        private final java.util.Map<Long, java.util.Map<PublicId, Score>> scores = new java.util.HashMap<>();
        private final java.util.Map<Long, java.util.Map<String, Event>> events = new java.util.HashMap<>();
        private final java.util.Map<Long, java.util.Set<String>> applied = new java.util.HashMap<>();
        private final java.util.Map<Long, java.util.Map<PublicId, Long>> eventCounts = new java.util.HashMap<>();
        private int scoreFailuresRemaining;
        private int casFailuresRemaining;

        void failNextScoreUpdates(int count) {
            scoreFailuresRemaining = count;
        }

        void failNextCasAttempts(int count) {
            casFailuresRemaining = count;
        }

        void seedScore(long tenantId, PublicId userId, int score) {
            scores.computeIfAbsent(tenantId, k -> new java.util.HashMap<>())
                    .put(userId, new Score(userId, score, 1, T0));
        }

        long eventCount(long tenantId, PublicId userId) {
            return eventCounts.getOrDefault(tenantId, java.util.Map.of()).getOrDefault(userId, 0L);
        }

        @Override
        public java.util.Optional<Score> find(long tenantId, PublicId userId) {
            return java.util.Optional.ofNullable(
                    scores.getOrDefault(tenantId, java.util.Map.of()).get(userId));
        }

        @Override
        public long countEvents(long tenantId, PublicId userId) {
            return eventCount(tenantId, userId);
        }

        @Override
        public java.util.List<Event> findEvents(long tenantId, PublicId userId) {
            return java.util.List.of();
        }

        @Override
        public java.util.Optional<Event> begin(Event event) {
            Event stored = events.computeIfAbsent(tenantId(event), k -> new java.util.HashMap<>())
                    .putIfAbsent(event.dedupeKey(), event);
            if (stored == null) {
                stored = event;
                eventCounts.computeIfAbsent(tenantId(event), k -> new java.util.HashMap<>())
                        .merge(event.userId(), 1L, Long::sum);
            }
            return applied.getOrDefault(tenantId(event), java.util.Set.of()).contains(event.dedupeKey())
                    ? java.util.Optional.empty() : java.util.Optional.of(stored);
        }

        @Override
        public boolean markApplied(long tenantId, String dedupeKey, Instant at) {
            return applied.computeIfAbsent(tenantId, k -> new java.util.HashSet<>()).add(dedupeKey);
        }

        @Override
        public boolean updateScore(long tenantId, PublicId userId, long expectedVersion, int newScore, Instant at) {
            if (scoreFailuresRemaining > 0) {
                scoreFailuresRemaining--;
                throw new IllegalStateException("CAS 写入 IT 注入分值写失败");
            }
            if (casFailuresRemaining > 0) {
                casFailuresRemaining--;
                return false;
            }
            var row = scores.getOrDefault(tenantId, java.util.Map.of()).get(userId);
            if (row == null) {
                scores.computeIfAbsent(tenantId, k -> new java.util.HashMap<>())
                        .put(userId, new Score(userId, newScore, 1, at));
                return true;
            }
            if (row.version() != expectedVersion) {
                return false;
            }
            scores.get(tenantId).put(userId, new Score(userId, newScore, expectedVersion + 1, at));
            return true;
        }

        @Override
        public java.util.List<Event> findRecentEvents(long tenantId, PublicId userId, int limit) {
            return java.util.List.of();
        }

        private static long tenantId(Event event) {
            return event.tenantId();
        }
    }
}
