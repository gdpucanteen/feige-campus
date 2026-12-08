package com.feige.v2.commerce;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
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
    private final Map<Long, ErrandCampusPolicyRepository.PolicyRow> policyStore = new LinkedHashMap<>();
    private final List<ErrandCampusPolicyRepository.PolicyAudit> policyAudits = new ArrayList<>();
    private int policyReadCount;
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
        public List<ZoneRow> findAllByTenant(long tenantId, int limit) {
            return store.values().stream().filter(row -> row.tenantId() == tenantId)
                    .sorted(Comparator.comparing((ZoneRow row) -> row.campusId().value())
                            .thenComparing(row -> row.id().value())).limit(limit).toList();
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

    private final ErrandCampusPolicyRepository policies = new ErrandCampusPolicyRepository() {
        @Override
        public Optional<PolicyRow> find(long tenantId) {
            policyReadCount++;
            return Optional.ofNullable(policyStore.get(tenantId));
        }

        @Override
        public boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit) {
            PolicyRow current = policyStore.get(next.tenantId());
            if (current == null ? expectedVersion != 0 : current.version() != expectedVersion) return false;
            policyStore.put(next.tenantId(), next);
            policyAudits.add(audit);
            return true;
        }
    };

    private final ErrandCampusZoneService service =
            new ErrandCampusZoneService(zones, policies, TimeProvider.fixed(T0), UnitOfWork.passthrough());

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

    @Test
    void equalOpenAndCloseMinutesDefineAZeroWidthWindow() {
        service.upsert(TENANT, null, CAMPUS, "零宽窗口", 480, 480, true, ADMIN);
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T08:00:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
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

    @Test
    void timezonePreviewKeepsStoredMinutesAndLocalZoneControlsTheWindow() {
        ZoneRow zone = service.upsert(TENANT, null, CAMPUS, "东区", 480, 600, true, ADMIN);
        var preview = service.previewTimeZoneChange(TENANT, "Asia/Shanghai");

        assertThat(preview.currentTimeZoneId()).isEqualTo("UTC");
        assertThat(preview.targetTimeZoneId()).isEqualTo("Asia/Shanghai");
        assertThat(preview.zoneCount()).isEqualTo(1);
        assertThat(preview.zones()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(zone.id());
            assertThat(row.openMinute()).isEqualTo(480);
            assertThat(row.closeMinute()).isEqualTo(600);
            assertThat(row.beforeInterpretation()).isEqualTo("UTC 08:00 → 10:00");
            assertThat(row.afterInterpretation()).isEqualTo("Asia/Shanghai 08:00 → 10:00");
        });

        var saved = service.updateSchoolPolicy(TENANT,
                new ErrandCampusZoneService.CampusPolicyChange(true, true, "Asia/Shanghai", 0,
                        "设置本校时区", preview.checksum()), ADMIN);
        assertThat(saved.timeZoneId()).isEqualTo("Asia/Shanghai");
        assertThat(saved.version()).isEqualTo(1);
        assertThat(policyAudits).singleElement().satisfies(audit -> {
            assertThat(audit.beforeTimeZone()).isEqualTo(ZoneId.of("UTC"));
            assertThat(audit.afterTimeZone()).isEqualTo(ZoneId.of("Asia/Shanghai"));
        });

        policyReadCount = 0;
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-30T00:30:00Z"))).doesNotThrowAnyException();
        assertThat(policyReadCount).isEqualTo(1);
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-30T08:30:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThat(policyStore).containsKey(TENANT).doesNotContainKey(OTHER_TENANT);
    }

    @Test
    void staleTimezonePreviewAndInvalidZoneAreRejected() {
        service.upsert(TENANT, null, CAMPUS, "东区", 480, 600, true, ADMIN);
        var preview = service.previewTimeZoneChange(TENANT, "Asia/Shanghai");
        service.upsert(TENANT, null, CAMPUS, "西区", 600, 720, true, ADMIN);

        assertThatThrownBy(() -> service.updateSchoolPolicy(TENANT,
                new ErrandCampusZoneService.CampusPolicyChange(true, true, "Asia/Shanghai", 0,
                        "设置本校时区", preview.checksum()), ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> service.previewTimeZoneChange(TENANT, "UTC+8"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void timezonePreviewLimitExplainsBlockedSafeSwitchAndSupportPath() {
        for (int i = 0; i < 1001; i++) {
            service.upsert(TENANT, null, PublicId.random(), "区域" + i, 480, 600, true, ADMIN);
        }

        assertThatThrownBy(() -> service.previewTimeZoneChange(TENANT, "Asia/Shanghai"))
                .isInstanceOfSatisfying(V2Exception.class, ex -> {
                    assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED");
                    assertThat(ex.getMessage()).contains("超过时区预览上限")
                            .contains("阻止本次安全时区切换").contains("联系平台支持协助制定完整核查方案");
                    assertThat(ex.getMessage()).doesNotContain("分校区逐批核查");
                });
    }

    @Test
    void schoolPauseIsIndependentAndRequiresFreshPolicyVersion() {
        var saved = service.updateSchoolPolicy(TENANT,
                new ErrandCampusZoneService.CampusPolicyChange(false, true, "UTC", 0,
                        "本校暫停发单", null), ADMIN);
        assertThat(saved.publishEnabled()).isFalse();
        assertThatCode(() -> service.assertSchoolAcceptingEnabled(TENANT)).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.assertSchoolPublishingEnabled(TENANT))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatCode(() -> service.assertSchoolPublishingEnabled(OTHER_TENANT)).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.updateSchoolPolicy(TENANT,
                new ErrandCampusZoneService.CampusPolicyChange(true, true, "UTC", 0,
                        "过期版本覆盖", null), ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
    }

    @Test
    void shanghaiCrossMidnightWindowUsesLocalHalfOpenBoundaries() {
        service.upsert(TENANT, null, CAMPUS, "夜间区", 1320, 360, true, ADMIN);
        var preview = service.previewTimeZoneChange(TENANT, "Asia/Shanghai");
        service.updateSchoolPolicy(TENANT,
                new ErrandCampusZoneService.CampusPolicyChange(true, true, "Asia/Shanghai", 0,
                        "按本地营业时间", preview.checksum()), ADMIN);

        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T13:59:59Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T14:00:00Z"))).doesNotThrowAnyException();
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T16:00:00Z"))).doesNotThrowAnyException(); // 本地午夜
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T21:59:59Z"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-09-29T22:00:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void daylightSavingRepeatedLocalMinuteAppliesToBothInstantsAndGapHasNoOpenInstant() {
        service.upsert(TENANT, null, CAMPUS, "凌晨窗口", 90, 150, true, ADMIN);
        var preview = service.previewTimeZoneChange(TENANT, "America/New_York");
        service.updateSchoolPolicy(TENANT,
                new ErrandCampusZoneService.CampusPolicyChange(true, true, "America/New_York", 0,
                        "配置本地时区", preview.checksum()), ADMIN);

        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-11-01T05:45:00Z"))).doesNotThrowAnyException(); // 01:45 EDT
        assertThatCode(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-11-01T06:45:00Z"))).doesNotThrowAnyException(); // 01:45 EST
        ZoneRow row = findByCampusName(TENANT, CAMPUS, "凌晨窗口");
        service.upsert(TENANT, row.id(), CAMPUS, row.name(), 120, 180, true, ADMIN); // 02:00–03:00
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-03-08T06:59:59Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThatThrownBy(() -> service.assertServiceableAt(TENANT, CAMPUS,
                Instant.parse("2026-03-08T07:00:00Z")))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
    }

    private ZoneRow findByCampusName(long tenantId, PublicId campusId, String name) {
        return zones.findByCampus(tenantId, campusId).stream()
                .filter(row -> row.name().equals(name)).findFirst().orElseThrow();
    }
}
