package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;

/**
 * 定位扫尾调度器回归：把"骑手失联标 STALE"与"保留期到期坐标匿名化"两条一直
 * 没有生产调用方的扫尾用例接进调度循环。谓词与 CAS 语义由应用服务自身负责，
 * 这里锁住"worker 真正驱动两条扫尾、单条失败不拖累另一条"这条接线。
 */
class ErrandLocationSweepWorkerTest {

    private static final Instant T0 = Instant.parse("2026-10-13T08:00:00Z");

    private ScriptedLocationRepository locations;
    private ErrandLocationSweepWorker worker;

    @BeforeEach
    void setUp() {
        locations = new ScriptedLocationRepository();
        ErrandLocationService service = new ErrandLocationService(mock(ErrandOrderRepository.class),
                locations, mock(IdempotentCommandRepository.class), TimeProvider.mutable(T0),
                UnitOfWork.passthrough(), ErrandLocationService.LocationThresholds.defaults());
        worker = new ErrandLocationSweepWorker(service);
    }

    @Test
    @DisplayName("失联扫描：末报超过 staleAfter 的 ACTIVE 轨迹被标 STALE，新鲜轨迹不受影响")
    void marksStaleOnlyBeyondThreshold() {
        locations.insert(locations.track("stale-one", T0.minus(Duration.ofMinutes(10)), T0.plus(Duration.ofDays(5))));
        locations.insert(locations.track("fresh-one", T0.minus(Duration.ofMinutes(1)), T0.plus(Duration.ofDays(5))));

        worker.sweep();

        assertThat(locations.byLabel("stale-one").status()).isEqualTo(ErrandLocationStatus.STALE);
        assertThat(locations.byLabel("fresh-one").status()).isEqualTo(ErrandLocationStatus.ACTIVE);
    }

    @Test
    @DisplayName("保留期扫描：到期轨迹坐标被清空且不再被二次扫到，未到期轨迹原样保留")
    void anonymizesOnlyExpiredRetention() {
        locations.insert(locations.track("expired-one", T0.minus(Duration.ofDays(8)), T0.minus(Duration.ofDays(1))));
        locations.insert(locations.track("kept-one", T0.minus(Duration.ofMinutes(1)), T0.plus(Duration.ofDays(5))));

        worker.sweep();

        ErrandLocationTrack anonymized = locations.byLabel("expired-one");
        assertThat(anonymized.firstPoint()).isNull();
        assertThat(anonymized.lastPoint()).isNull();
        assertThat(anonymized.retentionExpiresAt()).isEqualTo(T0.minus(Duration.ofDays(1)));
        assertThat(locations.byLabel("kept-one").firstPoint()).isNotNull();

        // 匿名化后的行不再命中 findExpiredBefore（first_point IS NULL 谓词），下一轮零动作
        worker.sweep();
        assertThat(locations.byLabel("expired-one").version()).isEqualTo(anonymized.version());
    }

    @Test
    @DisplayName("单条扫尾抛错被吸收：同轮另一条照常执行，sweep 不外抛")
    void isolatesPerSweepFailure() {
        locations.failStaleScan = true;
        locations.insert(locations.track("expired-one", T0.minus(Duration.ofDays(8)), T0.minus(Duration.ofDays(1))));

        worker.sweep();

        assertThat(locations.byLabel("expired-one").firstPoint())
                .as("STALE 扫描失败时保留期匿名化照常执行").isNull();
    }

    @Test
    @DisplayName("空引用在构造期拒绝")
    void constructorGuards() {
        org.assertj.core.api.Assertions
                .assertThatThrownBy(() -> new ErrandLocationSweepWorker(null))
                .isInstanceOf(NullPointerException.class);
    }

    // ------------------------------------------------------------------ 脚本化假体

    /**
     * 内存版定位轨迹仓储：扫描谓词与真库/jOOQ 口径一致（STALE=ACTIVE 且末报早于阈值；
     * 匿名化=仍持坐标且保留期已到）。标签只是断言用的可读名，不参与匹配语义。
     */
    private static final class ScriptedLocationRepository
            implements com.feige.v2.commerce.port.ErrandLocationRepository {

        final Map<PublicId, ErrandLocationTrack> store = new LinkedHashMap<>();
        final Map<PublicId, String> labels = new LinkedHashMap<>();
        boolean failStaleScan;

        ErrandLocationTrack byLabel(String label) {
            return store.values().stream()
                    .filter(track -> label.equals(labels.get(track.orderId())))
                    .findFirst()
                    .orElseThrow();
        }

        private ErrandLocationTrack track(String label, Instant capturedAt, Instant retentionExpiresAt) {
            PublicId orderId = PublicId.random();
            labels.put(orderId, label);
            return ErrandLocationTrack.begin(orderId, 42L, PublicId.random(), 1, "consent-v1", capturedAt,
                    new ErrandLocationTrack.Point(30.5, 114.3, 50, capturedAt), retentionExpiresAt);
        }

        @Override
        public boolean insert(com.feige.v2.commerce.domain.errand.ErrandLocationTrack track) {
            return store.putIfAbsent(track.orderId(), track) == null;
        }

        @Override
        public boolean compareAndSet(ErrandLocationTrack next, long expectVersion) {
            ErrandLocationTrack current = store.get(next.orderId());
            if (current == null || current.version() != expectVersion) {
                return false;
            }
            store.put(next.orderId(), next);
            return true;
        }

        @Override
        public boolean transferRider(ErrandLocationTrack next, long expectVersion) {
            ErrandLocationTrack current = store.get(next.orderId());
            if (current == null || current.tenantId() != next.tenantId() || current.version() != expectVersion) {
                return false;
            }
            store.put(next.orderId(), next);
            return true;
        }

        @Override
        public Optional<ErrandLocationTrack> find(long tenantId, PublicId orderId) {
            return Optional.ofNullable(store.get(orderId)).filter(track -> track.tenantId() == tenantId);
        }

        @Override
        public CursorPage<ErrandLocationTrack> findExpiredBefore(Instant threshold, String cursor, int limit) {
            return page(track -> track.firstPoint() != null && !track.retentionExpiresAt().isAfter(threshold),
                    cursor, limit);
        }

        @Override
        public CursorPage<ErrandLocationTrack> findStaleBefore(Instant lastReportBefore, String cursor, int limit) {
            if (failStaleScan) {
                throw new IllegalStateException("注入的 STALE 扫描失败");
            }
            return page(track -> track.status() == ErrandLocationStatus.ACTIVE
                    && track.lastReportAt() != null && !track.lastReportAt().isAfter(lastReportBefore),
                    cursor, limit);
        }

        @Override
        public boolean eraseCoordinates(long tenantId, PublicId orderId, long expectVersion) {
            ErrandLocationTrack current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId || current.version() != expectVersion) {
                return false;
            }
            store.put(orderId, current.anonymized(expectVersion + 1));
            return true;
        }

        @Override
        public boolean deleteByOrder(long tenantId, PublicId orderId) {
            ErrandLocationTrack current = store.get(orderId);
            if (current == null || current.tenantId() != tenantId) {
                return false;
            }
            store.remove(orderId);
            return true;
        }

        private CursorPage<ErrandLocationTrack> page(java.util.function.Predicate<ErrandLocationTrack> predicate,
                                                     String cursor, int limit) {
            List<ErrandLocationTrack> all = store.values().stream().filter(predicate).toList();
            int from = cursor == null ? 0 : Integer.parseInt(cursor);
            int to = Math.min(all.size(), from + limit);
            boolean hasMore = to < all.size();
            return new CursorPage<>(List.copyOf(all.subList(from, to)), hasMore ? String.valueOf(to) : null,
                    hasMore);
        }
    }
}
