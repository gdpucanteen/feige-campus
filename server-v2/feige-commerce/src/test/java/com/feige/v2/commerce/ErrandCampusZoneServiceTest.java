package com.feige.v2.commerce;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 校园服务区域（6.1）服务级测试：开放时段边界、跨零点、无配置不拦、配置了但全停用/不在时段拒绝、
 * 同名校验与 CAS 并发。时间轴按 UTC 当日分钟（与 {@code RiderServiceDay} 同口径）。
 */
class ErrandCampusZoneServiceTest {

    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;
    private static final Instant T0 = Instant.parse("2026-09-29T08:00:00Z");
    private static final PublicId CAMPUS = PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final PublicId OTHER_CAMPUS = PublicId.parse("018f0000-0000-7000-8000-000000000002");
    private static final PublicId ADMIN = PublicId.parse("018f0000-0000-7000-8000-000000000003");

    private final Map<String, ZoneRow> store = new LinkedHashMap<>();
    /** CAS 失败注入点：并发改动用例里让下一次 compareAndSet 返回 0 行（顺序单测无法真并发）。 */
    private boolean failNextCas;

    private final ErrandCampusZoneRepository zones = new ErrandCampusZoneRepository() {
        @Override
        public boolean insert(ZoneRow row) {
            if (store.values().stream().anyMatch(existing -> existing.tenantId() == row.tenantId()
                    && existing.campusId().equals(row.campusId()) && existing.name().equals(row.name()))) {
                return false;
            }
            store.put(row.id().value(), row);
            return true;
        }

        @Override
        public boolean compareAndSet(ZoneRow next, long expectRowVersion) {
            if (failNextCas) {
                failNextCas = false;
                return false;
            }
            ZoneRow current = store.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion) {
                return false;
            }
            store.put(next.id().value(), next);
            return true;
        }

        @Override
        public Optional<ZoneRow> find(long tenantId, PublicId id) {
            return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public List<ZoneRow> findByCampus(long tenantId, PublicId campusId) {
            return store.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.campusId().equals(campusId))
                    .sorted(Comparator.comparing(ZoneRow::name)).toList();
        }

        @Override
        public CursorPage<ZoneRow> page(long tenantId, PublicId campusId, String cursor, int limit) {
            List<ZoneRow> rows = store.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> campusId == null || row.campusId().equals(campusId))
                    .sorted(Comparator.comparing((ZoneRow row) -> row.campusId().value())
                            .thenComparing(row -> row.id().value()))
                    .toList();
            // 简化游标：内存实现按"取游标之后"的线性位置切页（服务级测试不盯 keyset，盯排序与 hasMore）。
            int from = 0;
            if (cursor != null && !cursor.isBlank()) {
                String cursorId = cursor.substring(cursor.indexOf('|') + 1);
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).id().value().equals(cursorId)) {
                        from = i + 1;
                        break;
                    }
                }
            }
            List<ZoneRow> rest = new ArrayList<>(rows.subList(from, rows.size()));
            boolean hasMore = rest.size() > limit;
            List<ZoneRow> items = hasMore ? rest.subList(0, limit) : rest;
            String nextCursor = hasMore ? "x|" + items.get(items.size() - 1).id().value() : null;
            return new CursorPage<>(items, nextCursor, hasMore);
        }

        /**
         * P3-29：按名字的存在性校验。这里按"全租户任一校园"判定（与生产 EXISTS 谓词同口径：
         * 不要求该名字在骑手所在校园也存在——骑手档案没有校园列）。
         */
        @Override
        public boolean existsByName(long tenantId, String name) {
            return store.values().stream()
                    .anyMatch(row -> row.tenantId() == tenantId && row.name().equals(name));
        }
    };

    private final ErrandCampusZoneService service =
            new ErrandCampusZoneService(zones, TimeProvider.fixed(T0), UnitOfWork.passthrough());

    // ------------------------------------------------------------------ 配置

    @Test
    void createRejectsDuplicateNameWithinCampus() {
        service.upsert(TENANT, null, CAMPUS, "东区", 480, 1320, true, ADMIN);

        // 同校同名 409（UNIQUE 兜底并发）；同校不同名/他校同名都放行
        assertThatThrownBy(() -> service.upsert(TENANT, null, CAMPUS, "东区", 480, 1320, true, ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatCode(() -> service.upsert(TENANT, null, CAMPUS, "西区", 480, 1320, true, ADMIN))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.upsert(OTHER_TENANT, null, CAMPUS, "东区", 480, 1320, true, ADMIN))
                .doesNotThrowAnyException();
        assertThat(store).hasSize(3);
    }

    @Test
    void updateMovesWithCasAndRejectsStaleWriter() {
        ZoneRow created = service.upsert(TENANT, null, CAMPUS, "东区", 480, 1320, true, ADMIN);
        ZoneRow updated = service.upsert(TENANT, created.id(), CAMPUS, "东区", 540, 1260, false, ADMIN);
        assertThat(updated.openMinute()).isEqualTo(540);
        assertThat(updated.serviceable()).isFalse();
        assertThat(updated.rowVersion()).isEqualTo(2L);

        // CAS 落败（另一管理员先改）→ CONFLICT，不悄悄覆盖
        failNextCas = true;
        assertThatThrownBy(() -> service.upsert(TENANT, created.id(), CAMPUS, "东区", 0, 1439, true, ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThat(store.get(created.id().value()).openMinute()).isEqualTo(540);

        // 他校的 zoneId / 不存在的 zoneId → 404（租户谓词收在 find 里）
        assertThatThrownBy(() -> service.upsert(OTHER_TENANT, created.id(), CAMPUS, "东区", 480, 1320, true, ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));
    }

    @Test
    void rowRejectsOutOfRangeMinutesAndBlankName() {
        assertThatThrownBy(() -> service.upsert(TENANT, null, CAMPUS, "东区", -1, 1320, true, ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> service.upsert(TENANT, null, CAMPUS, "东区", 480, 1440, true, ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> service.upsert(TENANT, null, CAMPUS, "  ", 480, 1320, true, ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
    }

    // ------------------------------------------------------------------ 服务范围闸

    @Test
    void campusWithoutZonesIsNeverBlocked() {
        // 未配置区域的校园 = 不限制（向后兼容），任何时刻都放行
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS, T0)).doesNotThrowAnyException();
        // 配置了，但 campus 无关（他校园无配置）也放行
        service.upsert(TENANT, null, OTHER_CAMPUS, "东区", 480, 1320, true, ADMIN);
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS, T0)).doesNotThrowAnyException();
    }

    @Test
    void gateBlocksOutsideWindowAndDisabledZones() {
        // 08:00~22:00（UTC 480~1320）开放
        service.upsert(TENANT, null, CAMPUS, "东区", 480, 1320, true, ADMIN);

        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS, T0)).doesNotThrowAnyException();
        // 边界：open 含、close 不含（半开区间）
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T08:00:00Z"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T22:00:00Z")))
                .isInstanceOfSatisfying(V2Exception.class, ex -> {
                    assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED");
                    assertThat(ex.getMessage()).contains("当前时段不在校园服务范围内");
                });
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T07:59:59Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));

        // 全部停用 = 真事实，闸要拦（与"没配置"区分）
        ZoneRow zone = findByCampusName(TENANT, CAMPUS, "东区");
        service.upsert(TENANT, zone.id(), CAMPUS, "东区", 480, 1320, false, ADMIN);
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS, T0))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void crossMidnightWindowCoversAcrossZeroOClock() {
        // 22:00 开、次日 06:00 关（close < open 跨零点）
        service.upsert(TENANT, null, CAMPUS, "夜班专区", 1320, 360, true, ADMIN);

        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T22:00:00Z"))).doesNotThrowAnyException();
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T23:59:00Z"))).doesNotThrowAnyException();
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-30T00:00:00Z"))).doesNotThrowAnyException();
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-30T05:59:00Z"))).doesNotThrowAnyException();
        // 06:00 关（不含）、白天不开放
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-30T06:00:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T12:00:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));

        // 任一区域命中即放行：白天开第二间，夜间窗口外的时刻落在白班窗内
        service.upsert(TENANT, null, CAMPUS, "白班专区", 480, 1320, true, ADMIN);
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T12:00:00Z"))).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------ 摘要

    @Test
    void summaryDistinguishesUnconfiguredFromAllDisabled() {
        // 未配置：configured=false、serviceableNow=true（放行口径）
        var unconfigured = service.zoneSummaryFor(TENANT, CAMPUS);
        assertThat(unconfigured.configured()).isFalse();
        assertThat(unconfigured.serviceableNow()).isTrue();

        service.upsert(TENANT, null, CAMPUS, "东区", 480, 1320, true, ADMIN);
        var open = service.zoneSummaryFor(TENANT, CAMPUS);
        assertThat(open.configured()).isTrue();
        assertThat(open.serviceableNow()).isTrue();
        assertThat(open.openZoneCount()).isEqualTo(1);

        ZoneRow zone = findByCampusName(TENANT, CAMPUS, "东区");
        service.upsert(TENANT, zone.id(), CAMPUS, "东区", 480, 1320, false, ADMIN);
        var disabled = service.zoneSummaryFor(TENANT, CAMPUS);
        assertThat(disabled.configured()).isTrue();
        assertThat(disabled.serviceableNow()).isFalse();
        assertThat(disabled.openZoneCount()).isZero();
    }

    private ZoneRow findByCampusName(long tenantId, PublicId campusId, String name) {
        return zones.findByCampus(tenantId, campusId).stream()
                .filter(row -> row.name().equals(name)).findFirst().orElseThrow();
    }
}
