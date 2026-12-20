package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** S21 rider earnings HTTP projection over real authenticated identity and persisted MySQL facts. */
class ErrandRiderEarningsHttpIT extends V2EndToEndFixture {
    @Autowired
    private com.feige.v2.commerce.application.ErrandCampusZoneService campusZones;

    @Autowired
    private com.feige.v2.commerce.port.ErrandOrderRepository errandOrders;

    /**
     * 共享 E2E 数据库下，上一轮/上一个方法留下的 SCHOOL_A 校内时区会影响“今日”桶；
     * 每个方法从明确的默认状态（无行 = UTC）开始，并在结束后清掉本类写入的策略。
     */
    @BeforeEach
    void clearSchoolTimeZonePolicy() {
        jdbc.update("DELETE FROM errand_school_policy WHERE tenant_id = ?", SCHOOL_A);
        jdbc.update("DELETE FROM errand_school_policy_audit WHERE tenant_id = ?", SCHOOL_A);
    }

    @AfterEach
    void restoreSchoolTimeZonePolicy() {
        jdbc.update("DELETE FROM errand_school_policy WHERE tenant_id = ?", SCHOOL_A);
        jdbc.update("DELETE FROM errand_school_policy_audit WHERE tenant_id = ?", SCHOOL_A);
    }

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h",
                "feige.v2.commerce.settlement.poll-interval", "1h"));
    }

    @Test
    void authenticatedRiderReadsOnlyOwnTenantAndSettledCompletedEarningsIncludingPostSaleDispute() {
        var riderA = registerAndLogin(SCHOOL_A);
        var riderB = registerAndLogin(SCHOOL_A);
        PublicId riderAId = PublicId.parse(riderA.accountId);
        PublicId riderBId = PublicId.parse(riderB.accountId);
        Instant now = Instant.now();
        // 2026-12-21 修：不再用 now-3100s 猜“今天”。共享库跑在零点后 52 分钟内时，
        // 这个时间会落到学校时区的昨天，导致 today 断言随机器时钟翻红。明确 UTC 日界，
        // 把完成事实钉在当日 00:00 之后，both today/lifetime 口径与运行时刻无关。
        Instant todayStartUtc = now.truncatedTo(java.time.temporal.ChronoUnit.DAYS);
        completedOrder(SCHOOL_A, riderAId, 1_000, "SETTLED", "COMPLETED_MANUAL",
                todayStartUtc.plusSeconds(60));
        completedOrder(SCHOOL_A, riderAId, 500, "SETTLEMENT_REQUESTED", "COMPLETED_RECEIPT_CODE",
                todayStartUtc.plusSeconds(120));
        completedOrder(SCHOOL_A, riderAId, 700, "SETTLED", "POST_COMPLETION_DISPUTE",
                todayStartUtc.plusSeconds(180));
        completedOrder(SCHOOL_A, riderBId, 900, "SETTLED", "COMPLETED_MANUAL",
                todayStartUtc.plusSeconds(240));
        // Same rider UUID in another tenant must never contribute to the authenticated school's bucket.
        completedOrder(SCHOOL_B, riderAId, 8_000, "SETTLED", "COMPLETED_MANUAL",
                todayStartUtc.plusSeconds(300));

        var earningsA = riderA.get("/api/v2/errand/riders/me/earnings");
        assertThat(earningsA.status()).as("authenticated rider A earnings: %s", earningsA.body()).isEqualTo(200);
        assertThat(earningsA.body().path("today").path("completedCount").asInt()).isEqualTo(3);
        assertThat(earningsA.body().path("today").path("incomeMinor").asLong())
                .as("仅计同校已结算收益，待结算不冒充到账，售后争议不抹除已结算事实")
                .isEqualTo(1_700L);
        assertThat(earningsA.body().path("today").path("currency").asText()).isEqualTo("CNY");
        assertThat(earningsA.body().path("lifetime").path("completedCount").asInt()).isEqualTo(3);
        assertThat(earningsA.body().path("lifetime").path("incomeMinor").asLong()).isEqualTo(1_700L);

        var earningsB = riderB.get("/api/v2/errand/riders/me/earnings");
        assertThat(earningsB.status()).as("authenticated rider B earnings: %s", earningsB.body()).isEqualTo(200);
        assertThat(earningsB.body().path("lifetime").path("completedCount").asInt()).isEqualTo(1);
        assertThat(earningsB.body().path("lifetime").path("incomeMinor").asLong()).isEqualTo(900L);
    }

    @Test
    void todayEarningsBucketUsesPersistedSchoolTimeZoneAtLocalDayBoundary() {
        var rider = registerAndLogin(SCHOOL_A);
        PublicId riderId = PublicId.parse(rider.accountId);
        Instant now = Instant.now();
        ZoneId schoolZone = List.of("Pacific/Kiritimati", "Asia/Kolkata", "Europe/London", "UTC",
                        "America/Los_Angeles", "Pacific/Honolulu").stream().map(ZoneId::of)
                .filter(zone -> {
                    int hour = now.atZone(zone).getHour();
                    return hour >= 6 && hour <= 18;
                }).findFirst().orElseThrow(() -> new IllegalStateException("No deterministic test zone available"));
        jdbc.update("INSERT INTO errand_school_policy (tenant_id, time_zone_id, updated_by, updated_at, change_reason)"
                        + " VALUES (?, ?, ?, ?, 'S21 HTTP test timezone') ON DUPLICATE KEY UPDATE"
                        + " time_zone_id=VALUES(time_zone_id), updated_by=VALUES(updated_by),"
                        + " updated_at=VALUES(updated_at), change_reason=VALUES(change_reason)",
                SCHOOL_A, schoolZone.getId(), bytes(riderId), utc(now));
        assertThat(campusZones.schoolPolicy(SCHOOL_A).timeZoneId())
                .as("persisted policy read through application service")
                .isEqualTo(schoolZone.getId());
        Instant schoolTodayStart = now.atZone(schoolZone).toLocalDate().atStartOfDay(schoolZone).toInstant();
        completedOrder(SCHOOL_A, riderId, 300, "SETTLED", "COMPLETED_MANUAL", now.minusSeconds(600));
        completedOrder(SCHOOL_A, riderId, 700, "SETTLED", "COMPLETED_MANUAL", schoolTodayStart.minusSeconds(600));

        var directBoundary = errandOrders.riderEarningsSince(SCHOOL_A, riderId, schoolTodayStart);
        Integer jdbcBoundaryCount = jdbc.queryForObject("SELECT COUNT(*) FROM errand_order WHERE tenant_id = ?"
                        + " AND rider_id = ? AND completed_at >= ?", Integer.class,
                SCHOOL_A, bytes(riderId), utc(schoolTodayStart));
        assertThat(jdbcBoundaryCount).as("persisted facts on/after the UTC school-day boundary").isEqualTo(1);
        assertThat(directBoundary.completedCount())
                .as("explicit boundary=%s jdbcCount=%s facts=%s", schoolTodayStart, jdbcBoundaryCount,
                        persistedFacts(riderId))
                .isEqualTo(1);

        var earnings = rider.get("/api/v2/errand/riders/me/earnings");

        assertThat(earnings.status()).as("school-zone earnings: %s", earnings.body()).isEqualTo(200);
        assertThat(earnings.body().path("today").path("completedCount").asInt())
                .as("schoolZone=%s schoolTodayStart=%s now=%s persistedCompletedAt=%s response=%s",
                        schoolZone, schoolTodayStart, now, persistedFacts(riderId), earnings.body())
                .isEqualTo(1);
        assertThat(earnings.body().path("today").path("incomeMinor").asLong()).isEqualTo(300L);
        assertThat(earnings.body().path("lifetime").path("completedCount").asInt()).isEqualTo(2);
        assertThat(earnings.body().path("lifetime").path("incomeMinor").asLong()).isEqualTo(1_000L);
    }

    private void completedOrder(long tenant, PublicId rider, long earning, String settlementState, String state) {
        completedOrder(tenant, rider, earning, settlementState, state, Instant.now().minusSeconds(3100));
    }

    private void completedOrder(long tenant, PublicId rider, long earning, String settlementState, String state,
                                Instant completedAt) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                        + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                        + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                        + " rider_income_minor, platform_fee_minor, pickup_point, deliver_to_point, order_state,"
                        + " payment_state, settlement_state, paid_at, accepted_at, picked_up_at, delivered_at,"
                        + " completed_at, completion_method, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY',"
                        + " ?, 200, '宿舍楼', '图书馆', ?, 'PAID', ?, ?, ?, ?, ?, ?,"
                        + " 'RIDER_RECEIPT_CODE', 1, ?, ?)",
                bytes(id), tenant, "S21-EARN-" + id.value(), bytes(PublicId.random()), bytes(rider),
                bytes(PublicId.random()), utc(completedAt.minusSeconds(4000)), utc(completedAt.plusSeconds(3600)),
                bytes(PublicId.random()), bytes(PublicId.random()), earning, state, settlementState,
                utc(completedAt.minusSeconds(3500)), utc(completedAt.minusSeconds(3400)),
                utc(completedAt.minusSeconds(3300)), utc(completedAt.minusSeconds(3200)), utc(completedAt),
                utc(Instant.now()), utc(Instant.now()));
        jdbc.update("INSERT INTO errand_completion_fact (order_id, tenant_id, method, operator_id, operator_kind,"
                        + " completed_at, order_version, backfilled, created_at)"
                        + " VALUES (?, ?, 'RIDER_RECEIPT_CODE', ?, 'RIDER', ?, 1, 0, ?)",
                bytes(id), tenant, bytes(rider), utc(completedAt), utc(Instant.now()));
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }

    private List<?> persistedFacts(PublicId riderId) {
        return jdbc.queryForList("SELECT completed_at FROM errand_order WHERE tenant_id = ?"
                + " AND rider_id = ? ORDER BY completed_at", Object.class, SCHOOL_A, bytes(riderId));
    }
}
