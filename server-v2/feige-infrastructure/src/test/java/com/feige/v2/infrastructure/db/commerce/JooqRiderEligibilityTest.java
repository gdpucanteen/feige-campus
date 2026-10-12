package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * {@link JooqRiderEligibility} 的判定断言：每次接单/补偿重放都重跑，
 * 判定顺序 账号事实 → 校园归属 → 时段 → 等级 → 距离 → 配额。
 */
class JooqRiderEligibilityTest {

    /** {@code evaluate} 的投影：qualification_level / tenant_id / active_from / active_to /
     *  suspended_until / approved_at / denied_at（V81 补最后一列）。 */
    private static final Field<?>[] PROFILE_ROW = {
            field(name("qualification_level"), String.class),
            field(name("tenant_id"), Long.class),
            field(name("active_from"), LocalTime.class),
            field(name("active_to"), LocalTime.class),
            field(name("suspended_until"), LocalDateTime.class),
            field(name("approved_at"), LocalDateTime.class),
            field(name("denied_at"), LocalDateTime.class)};

    /** {@code evaluateStanding} 的投影比 {@code evaluate} 多一列驳回理由。 */
    private static final Field<?>[] STANDING_ROW = {
            field(name("qualification_level"), String.class),
            field(name("tenant_id"), Long.class),
            field(name("active_from"), LocalTime.class),
            field(name("active_to"), LocalTime.class),
            field(name("suspended_until"), LocalDateTime.class),
            field(name("approved_at"), LocalDateTime.class),
            field(name("denied_at"), LocalDateTime.class),
            field(name("denied_reason"), String.class)};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime APPROVED_AT =
            LocalDateTime.ofInstant(T0.minusSeconds(86_400), ZoneOffset.UTC);
    private static final PublicId RIDER = PublicId.random();
    private static final PublicId ORDER = PublicId.random();
    private static final PublicId CAMPUS = PublicId.random();

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final TimeProvider time = () -> T0;
    private final JooqRiderEligibility eligibility =
            new JooqRiderEligibility(db.dsl(), time, 3000, 20);

    @Test
    @DisplayName("档案齐全且各项达标：ELIGIBLE，等级按 BASIC/VERIFIED/PRO 映射为 1/2/3")
    void eligibleRiderPasses() {
        db.enqueueRows(PROFILE_ROW, profile("VERIFIED", 1001L, LocalTime.of(0, 0), LocalTime.of(23, 59), null));

        RiderEligibility result = eligibility.evaluate(request(800, 5));

        assertThat(result.eligible()).isTrue();
        assertThat(result.riderTier()).isEqualTo(2);
        assertThat(result.maxDistanceMeters()).isEqualTo(3000);
        assertThat(db.lastSql()).containsIgnoringCase("`errand_rider_profile`");
        assertThat(db.wherePart()).contains("`account_id` = ?");
    }

    @Test
    @DisplayName("无档案/未审批：RIDER_INACTIVE；停用中的骑手：RIDER_BANNED")
    void accountFactsComeFirst() {
        db.enqueueEmptySelect();
        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.RIDER_INACTIVE);

        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, null, null,
                LocalDateTime.ofInstant(T0.plusSeconds(3600), ZoneOffset.UTC)));
        RiderEligibility banned = eligibility.evaluate(request(800, 5));
        assertThat(banned.decision()).isEqualTo(RiderEligibility.Decision.RIDER_BANNED);
        assertThat(banned.describe()).contains("停用");
    }

    @Test
    @DisplayName("档案租户与订单租户不符：CAMPUS_MISMATCH（每次核验都重新比对，不认历史凭证）")
    void campusMismatchIsDetectedPerEvaluation() {
        db.enqueueRows(PROFILE_ROW, profile("VERIFIED", 999L, null, null, null));

        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.CAMPUS_MISMATCH);
    }

    @Test
    @DisplayName("停用期优先于归属租户：「既停用又归属不符」在两个入口都判 RIDER_BANNED（P3-30）")
    void suspensionOutranksCampusMismatch() {
        // 档案归属别的学校（999L ≠ 订单租户 1001L），且停用期未过 —— 两个入口都必须先答账号事实。
        LocalDateTime suspendedUntil = LocalDateTime.ofInstant(T0.plusSeconds(3600), ZoneOffset.UTC);

        db.enqueueRows(PROFILE_ROW, profile("PRO", 999L, null, null, suspendedUntil));
        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .as("接单核验：账号事实先于校园归属")
                .isEqualTo(RiderEligibility.Decision.RIDER_BANNED);

        db.enqueueRows(STANDING_ROW, standingRow("PRO", 999L, null, null, suspendedUntil, APPROVED_AT, null, null));
        assertThat(eligibility.evaluateStanding(new RiderEligibilityPort.StandingRequest(RIDER, 1001L, T0, 0))
                .decision())
                .as("「我现在能不能接单」与接单核验必须给出同一原因，否则页面归因与真实拒绝原因不一致")
                .isEqualTo(RiderEligibility.Decision.RIDER_BANNED);
    }

    @Test
    @DisplayName("被管理员驳回的档案：RIDER_DENIED 而不是 RIDER_INACTIVE（否则骑手只看到「未审批」、看不到驳回原因）")
    void deniedRiderIsDeniedNotInactive() {
        LocalDateTime deniedAt = LocalDateTime.ofInstant(T0.plusSeconds(600), ZoneOffset.UTC);
        db.enqueueRows(PROFILE_ROW, deniedProfile("VERIFIED", 1001L, deniedAt));

        RiderEligibility result = eligibility.evaluate(request(800, 0));

        assertThat(result.decision())
                .as("approved_at 为空同时 denied_at 非空：必须答「被驳回」，不能与「尚未审批」混为一谈")
                .isEqualTo(RiderEligibility.Decision.RIDER_DENIED);
        assertThat(result.describe()).contains("驳回");
    }

    @Test
    @DisplayName("standing 的驳回态带上驳回理由：页面要能原样展示管理员写的原因")
    void standingCarriesDenialReason() {
        LocalDateTime deniedAt = LocalDateTime.ofInstant(T0.plusSeconds(600), ZoneOffset.UTC);
        db.enqueueRows(STANDING_ROW, standingRow("VERIFIED", 1001L, null, null, null, null, deniedAt,
                "学生证照片模糊，请重传"));

        RiderStanding standing = eligibility.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(RIDER, 1001L, T0, 0));

        assertThat(standing.decision()).isEqualTo(RiderEligibility.Decision.RIDER_DENIED);
        assertThat(standing.deniedReason()).isEqualTo("学生证照片模糊，请重传");
        assertThat(standing.detail()).contains("学生证照片模糊，请重传");
    }

    @Test
    @DisplayName("服务时刻不在骑手可服务时段：OUT_OF_SERVICE_WINDOW")
    void serviceWindowIsChecked() {
        db.enqueueRows(PROFILE_ROW, profile("VERIFIED", 1001L, LocalTime.of(8, 0), LocalTime.of(10, 0), null));

        // T0 = 02:00 UTC，窗口 08:00~10:00 → 不在时段内。
        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW);
    }

    @Test
    @DisplayName("等级、距离、配额逐项拦截")
    void tierDistanceAndQuotaAreChecked() {
        db.enqueueRows(PROFILE_ROW, profile("BASIC", 1001L, null, null, null));
        assertThat(eligibility.evaluate(request(800, 2)).decision())
                .isEqualTo(RiderEligibility.Decision.TIER_TOO_LOW);

        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, null, null, null));
        assertThat(eligibility.evaluate(request(3001, 1)).decision())
                .isEqualTo(RiderEligibility.Decision.DISTANCE_EXCEEDED);

        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, null, null, null));
        assertThat(eligibility.evaluate(request(800, 20)).decision())
                .isEqualTo(RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("未知资质等级是数据损坏：响亮报错而不是静默按最低档处理")
    void unknownTierFailsLoudly() {
        db.enqueueRows(PROFILE_ROW, profile("GOLD", 1001L, null, null, null));

        assertThatExceptionOfType(com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> eligibility.evaluate(request(800, 1)));
    }

    // ------------------------------------------------------------------ 造数

    private static RiderEligibilityPort.Request request(int distanceMeters, int acceptedToday) {
        return new RiderEligibilityPort.Request(RIDER, ORDER, CAMPUS, 1001L, 2, distanceMeters,
                T0, T0.plusSeconds(7200), T0, acceptedToday);
    }

    private static Object[] profile(String level, long tenantId, LocalTime from, LocalTime to,
                                    LocalDateTime suspendedUntil) {
        return profileRow(level, tenantId, from, to, suspendedUntil, APPROVED_AT, null);
    }

    /** 已通过审批、但被管理员驳回的档案：approved_at 为空、denied_at 非空（P0-1 的驳回态）。 */
    private static Object[] deniedProfile(String level, long tenantId, LocalDateTime deniedAt) {
        return profileRow(level, tenantId, null, null, null, null, deniedAt);
    }

    private static Object[] profileRow(String level, long tenantId, LocalTime from, LocalTime to,
                                       LocalDateTime suspendedUntil, LocalDateTime approvedAt,
                                       LocalDateTime deniedAt) {
        return new Object[] {level, tenantId, from, to, suspendedUntil, approvedAt, deniedAt};
    }

    private static Object[] standingRow(String level, long tenantId, LocalTime from, LocalTime to,
                                        LocalDateTime suspendedUntil, LocalDateTime approvedAt,
                                        LocalDateTime deniedAt, String deniedReason) {
        return new Object[] {level, tenantId, from, to, suspendedUntil, approvedAt, deniedAt, deniedReason};
    }
}
