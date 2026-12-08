package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * {@link JooqRiderEligibility} 的判定断言：每次接单/补偿重放都重跑，
 * 判定顺序 账号事实 → 校园归属 → 时段 → 等级 → 距离 → 配额。
 */
class JooqRiderEligibilityTest {

    /** {@code evaluate} 的投影：qualification_level / tenant_id / active_from / active_to / allowed_zone /
     *  suspended_until / approved_at / denied_at / online（P3-29 补 allowed_zone）。 */
    private static final Field<?>[] PROFILE_ROW = {
            field(name("qualification_level"), String.class),
            field(name("tenant_id"), Long.class),
            field(name("active_from"), LocalTime.class),
            field(name("active_to"), LocalTime.class),
            field(name("allowed_zone"), String.class),
            field(name("suspended_until"), LocalDateTime.class),
            field(name("approved_at"), LocalDateTime.class),
            field(name("denied_at"), LocalDateTime.class),
            field(name("online"), Boolean.class)};

    /** {@code evaluateStanding} 的投影比 {@code evaluate} 多一列驳回理由。 */
    private static final Field<?>[] STANDING_ROW = {
            field(name("qualification_level"), String.class),
            field(name("tenant_id"), Long.class),
            field(name("active_from"), LocalTime.class),
            field(name("active_to"), LocalTime.class),
            field(name("suspended_until"), LocalDateTime.class),
            field(name("approved_at"), LocalDateTime.class),
            field(name("denied_at"), LocalDateTime.class),
            field(name("denied_reason"), String.class),
            field(name("online"), Boolean.class)};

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
    /** 注入校园区域仓储的同一实例（P3-29 的 allowed_zone 判定）；替身只实现 findByCampus。 */
    private final FakeCampusZones campusZones = new FakeCampusZones();
    private final JooqRiderEligibility zonedEligibility =
            new JooqRiderEligibility(db.dsl(), time, 3000, 20, campusZones);
    private final FakeCampusPolicy campusPolicy = new FakeCampusPolicy();
    private final JooqRiderEligibility schoolTimeZoneEligibility =
            new JooqRiderEligibility(db.dsl(), time, 3000, 20, campusZones, campusPolicy, null);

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

        db.enqueueRows(STANDING_ROW, standingRow("PRO", 999L, null, null, suspendedUntil, APPROVED_AT, null, null,
                true));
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
                "学生证照片模糊，请重传", true));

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
    @DisplayName("V147 本校发布配置的距离上限/当日配额优先于部署变量；本校无发布行回落部署变量；两个入口同口径")
    void publishedCampusLimitsOverrideDeploymentDefaults() {
        PublishedLimits configs = new PublishedLimits();
        JooqRiderEligibility campusAware = new JooqRiderEligibility(db.dsl(), time, 3000, 20, null, configs);

        // 本校尚无发布行：部署变量（距离 3000、配额 20）照旧
        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, null, null, null));
        assertThat(campusAware.evaluate(request(2500, 10)).eligible()).isTrue();

        configs.publish(1001L, 2000, 10);
        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, null, null, null));
        RiderEligibility tooFar = campusAware.evaluate(request(2500, 0));
        assertThat(tooFar.decision()).isEqualTo(RiderEligibility.Decision.DISTANCE_EXCEEDED);
        assertThat(tooFar.maxDistanceMeters()).isEqualTo(2000);

        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, null, null, null));
        assertThat(campusAware.evaluate(request(800, 10)).decision())
                .isEqualTo(RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED);

        db.enqueueRows(STANDING_ROW, standingRow("PRO", 1001L, null, null, null, APPROVED_AT, null, null, true));
        RiderStanding standing = campusAware.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(RIDER, 1001L, T0, 3));
        assertThat(standing.dailyAcceptedQuota()).as("「我能接几单」与接单闸读同一份配置").isEqualTo(10);
        assertThat(standing.maxOrderDistanceMeters()).isEqualTo(2000);
    }

    @Test
    @DisplayName("未知资质等级是数据损坏：响亮报错而不是静默按最低档处理")
    void unknownTierFailsLoudly() {
        db.enqueueRows(PROFILE_ROW, profile("GOLD", 1001L, null, null, null));

        assertThatExceptionOfType(com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> eligibility.evaluate(request(800, 1)));
    }

    /**
     * P2-27：关掉"在线接单"之后不能接单。此前 {@code online} 只有写、没有读——
     * 端上渲染"已下线"，而判定侧八个分支一个都不看它，等于"端上承诺、后端不执行"。
     * 两个入口必须同序给出同一个码，否则"我能接单吗"与真正抢单会给出两个答案。
     */
    @Test
    @DisplayName("P2-27 关掉在线接单：接单判定与我能接单吗同判 RIDER_OFFLINE，但不拦结算")
    void offlineRiderCannotAccept() {
        db.enqueueRows(PROFILE_ROW, offlineProfile("PRO", 1001L));
        RiderEligibility denied = eligibility.evaluate(request(800, 5));
        assertThat(denied.decision()).isEqualTo(RiderEligibility.Decision.RIDER_OFFLINE);
        assertThat(denied.eligible()).isFalse();
        assertThat(denied.describe()).contains("在线接单");

        db.enqueueRows(STANDING_ROW, standingRow("PRO", 1001L, null, null, null, APPROVED_AT, null, null, false));
        RiderStanding standing = eligibility.evaluateStanding(
                new RiderEligibilityPort.StandingRequest(RIDER, 1001L, T0, 0));
        assertThat(standing.decision()).isEqualTo(RiderEligibility.Decision.RIDER_OFFLINE);
        assertThat(standing.eligible()).isFalse();

        // 下线是"此刻想不想接"的自陈开关，不是骑手身份事实：
        // 事后拿它拒绝已完成的劳务，会错误扣住骑手应得收入
        assertThat(denied.blocksEarningSettlement()).isFalse();
    }

    /**
     * 自陈开关不得盖过账号事实：同时"下线"与"归属租户不符"时报 CAMPUS_MISMATCH——
     * 修档案归属才是先该做的事，而"重新开在线"救不了它。
     */
    @Test
    @DisplayName("P2-27 离线不盖过账号事实：同时下线 + 跨校仍报 CAMPUS_MISMATCH")
    void offlineDoesNotMaskAccountFacts() {
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 999L, null, null, null, null, APPROVED_AT, null, false));

        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.CAMPUS_MISMATCH);
    }

    /** 历史行 online 为 NULL（列是后来加的）：按"未开启"处理——缺席不放行。 */
    @Test
    @DisplayName("P2-27 online 列为 NULL 的历史行：按未开启处理（缺席不放行）")
    void nullOnlineIsTreatedAsOffline() {
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, null, null, APPROVED_AT, null, (Boolean) null));

        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.RIDER_OFFLINE);
    }

    // ------------------------------------------------------------------ P3-29 可服务区域

    /**
     * {@code allowed_zone} 此前零写入口 + 零判定读者，"骑手可服务校园"这个限制根本没实现。
     * 这几个用例把它钉住：非空 ⇒ 订单校园要有同名且**当前开放**的区域，否则 ZONE_NOT_ALLOWED。
     */
    @Test
    @DisplayName("P3-29 allowed_zone 非空且订单校园无同名开放区域：ZONE_NOT_ALLOWED（且不拦结算）")
    void allowedZoneBlocksForeignCampus() {
        campusZones.rows.add(zone("东区", 8 * 60, 22 * 60, true));
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, "东区", null, APPROVED_AT, null, true));

        RiderEligibility denied = zonedEligibility.evaluate(request(800, 5));

        assertThat(denied.decision()).isEqualTo(RiderEligibility.Decision.ZONE_NOT_ALLOWED);
        assertThat(denied.describe()).contains("东区");
        // 区域是"服务范围"而非"骑手身份"：事后不能拿它扣住已完成劳务的应得收入
        assertThat(denied.blocksEarningSettlement()).isFalse();
    }

    @Test
    @DisplayName("P3-29 allowed_zone 命中同名开放区域：放行；区域停用或时段未到：拦")
    void allowedZoneAdmitsMatchingOpenZone() {
        campusZones.rows.add(zone("东区", 0, 1439, true));
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, "东区", null, APPROVED_AT, null, true));
        assertThat(zonedEligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.ELIGIBLE);

        // 同名但已停用：闸要能区分"没配置"与"配置了但全停用"——后者拦
        campusZones.rows.clear();
        campusZones.rows.add(zone("东区", 0, 1439, false));
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, "东区", null, APPROVED_AT, null, true));
        assertThat(zonedEligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.ZONE_NOT_ALLOWED);

        // 同名且可服务，但 T0=02:00 UTC 落在开放时段之外
        campusZones.rows.clear();
        campusZones.rows.add(zone("东区", 8 * 60, 22 * 60, true));
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, "东区", null, APPROVED_AT, null, true));
        assertThat(zonedEligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.ZONE_NOT_ALLOWED);
    }

    @Test
    @DisplayName("本校区域按已保存的 IANA 时区营业，骑手自身服务时段仍按 UTC")
    void allowedZoneUsesTrustedSchoolTimeZoneWithoutChangingRiderUtcWindow() {
        campusZones.rows.add(zone("东区", 8 * 60, 10 * 60, true));
        campusPolicy.rows.put(1001L, new com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow(
                1001L, true, true, java.time.ZoneId.of("Asia/Shanghai"), 1, PublicId.random(), T0, "test"));
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, "东区", null, APPROVED_AT, null, true));

        assertThat(schoolTimeZoneEligibility.evaluate(requestAt(Instant.parse("2026-09-19T01:30:00Z"), 800, 0))
                .decision()).as("10:00 本校营业时间应命中，而同一瞬间的 UTC 分钟为 02:00")
                .isEqualTo(RiderEligibility.Decision.ELIGIBLE);

        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, "东区", null, APPROVED_AT, null, true));
        assertThat(schoolTimeZoneEligibility.evaluate(requestAt(Instant.parse("2026-09-19T08:00:00Z"), 800, 0))
                .decision()).as("16:00 本校时间超出区域营业窗口，即使 UTC 是 08:00 也应拒绝")
                .isEqualTo(RiderEligibility.Decision.ZONE_NOT_ALLOWED);

        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, LocalTime.of(8, 0), LocalTime.of(10, 0),
                "东区", null, APPROVED_AT, null, true));
        assertThat(schoolTimeZoneEligibility.evaluate(requestAt(Instant.parse("2026-09-19T01:30:00Z"), 800, 0))
                .decision()).as("骑手自身 08:00–10:00 UTC 时段不得随学校时区改为本地时刻")
                .isEqualTo(RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW);
    }

    @Test
    @DisplayName("P3-29 allowed_zone 为 NULL（历史行）：不判区域，行为与加上本判定之前完全一致")
    void nullAllowedZoneIsUnrestricted() {
        campusZones.rows.add(zone("西区", 8 * 60, 22 * 60, true));
        db.enqueueRows(PROFILE_ROW, profileRow("PRO", 1001L, null, null, null, null, APPROVED_AT, null, true));

        assertThat(zonedEligibility.evaluate(request(800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.ELIGIBLE);
    }

    /**
     * "一把尺子"（P3-29 第 4 条）：22:00–06:00 的夜班窗口必须真的能接单。
     * 此前骑手门的私有实现对 {@code from > to} 恒 false ⇒ 夜班骑手永久无法接单，
     * 而页面只说"此刻不在可服务时段内"——既没提示也改不了。
     */
    @Test
    @DisplayName("P3-29 跨零点夜班窗口 22:00–06:00：02:00 落在窗口内（私有尺子会恒判永关）")
    void crossMidnightServiceWindowAdmitsNightShift() {
        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, LocalTime.of(22, 0), LocalTime.of(6, 0), null));

        assertThat(eligibility.evaluate(request(800, 5)).decision())
                .as("T0 = 02:00 UTC，跨零点窗口必须命中")
                .isEqualTo(RiderEligibility.Decision.ELIGIBLE);
    }

    @Test
    @DisplayName("P3-29 半开边界：窗口 08:00–10:00 时 08:00 放行、10:00 拒绝")
    void serviceWindowIsHalfOpen() {
        Instant atOpen = Instant.parse("2026-09-19T08:00:00Z");
        Instant atClose = Instant.parse("2026-09-19T10:00:00Z");

        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, LocalTime.of(8, 0), LocalTime.of(10, 0), null));
        assertThat(eligibility.evaluate(requestAt(atOpen, 800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.ELIGIBLE);

        db.enqueueRows(PROFILE_ROW, profile("PRO", 1001L, LocalTime.of(8, 0), LocalTime.of(10, 0), null));
        assertThat(eligibility.evaluate(requestAt(atClose, 800, 5)).decision())
                .isEqualTo(RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW);
    }

    // ------------------------------------------------------------------ 造数

    private static RiderEligibilityPort.Request request(int distanceMeters, int acceptedToday) {
        return requestAt(T0, distanceMeters, acceptedToday);
    }

    /** 指定服务时刻的请求：时段/区域判定都按 {@code serviceAt} 走，与生产一致。 */
    private static RiderEligibilityPort.Request requestAt(Instant serviceAt, int distanceMeters,
                                                          int acceptedToday) {
        return new RiderEligibilityPort.Request(RIDER, ORDER, CAMPUS, 1001L, 2, distanceMeters,
                serviceAt, serviceAt.plusSeconds(7200), serviceAt, acceptedToday);
    }

    private static Object[] profile(String level, long tenantId, LocalTime from, LocalTime to,
                                    LocalDateTime suspendedUntil) {
        return profileRow(level, tenantId, from, to, null, suspendedUntil, APPROVED_AT, null, Boolean.TRUE);
    }

    /**
     * 关掉"在线接单"的档案（P2-27）：其余事实与 {@link #profile} 完全相同，
     * 只有 {@code online} 一列不同——这样"拒绝确实只由这一列导致"才是可证的。
     */
    private static Object[] offlineProfile(String level, long tenantId) {
        return profileRow(level, tenantId, null, null, null, null, APPROVED_AT, null, Boolean.FALSE);
    }

    /** 已通过审批、但被管理员驳回的档案：approved_at 为空、denied_at 非空（P0-1 的驳回态）。 */
    private static Object[] deniedProfile(String level, long tenantId, LocalDateTime deniedAt) {
        return profileRow(level, tenantId, null, null, null, null, null, deniedAt, Boolean.TRUE);
    }

    private static Object[] profileRow(String level, long tenantId, LocalTime from, LocalTime to,
                                       String allowedZone, LocalDateTime suspendedUntil,
                                       LocalDateTime approvedAt, LocalDateTime deniedAt, Boolean online) {
        return new Object[] {level, tenantId, from, to, allowedZone, suspendedUntil, approvedAt, deniedAt, online};
    }

    private static Object[] standingRow(String level, long tenantId, LocalTime from, LocalTime to,
                                        LocalDateTime suspendedUntil, LocalDateTime approvedAt,
                                        LocalDateTime deniedAt, String deniedReason, Boolean online) {
        return new Object[] {level, tenantId, from, to, suspendedUntil, approvedAt, deniedAt, deniedReason, online};
    }

    /** 校园区域行（只填判定要用的三列：名字 / 开放时段 / 是否可服务）。 */
    private static ErrandCampusZoneRepository.ZoneRow zone(String name, int openMinute, int closeMinute,
                                                           boolean serviceable) {
        return new ErrandCampusZoneRepository.ZoneRow(PublicId.random(), 1001L, CAMPUS, name, openMinute,
                closeMinute, serviceable, PublicId.random(), T0, T0, 1L);
    }

    /**
     * 校园区域仓储替身：只实现 {@code findByCampus}（判定侧唯一的读路径）。
     *
     * <p>刻意<b>不</b>实现 {@code existsByName} 之类——本测试关心的是接单闸怎么读区域，
     * 写入侧校验由 {@code ErrandCampusZoneServiceTest} / {@code RiderApprovalGuardTest} 各自覆盖。
     */
    private static final class FakeCampusZones implements ErrandCampusZoneRepository {

        private final List<ErrandCampusZoneRepository.ZoneRow> rows = new java.util.ArrayList<>();

        @Override
        public List<ErrandCampusZoneRepository.ZoneRow> findByCampus(long tenantId,
                                                                     com.feige.v2.kernel.id.PublicId campusId) {
            return List.copyOf(rows);
        }

        @Override
        public List<ErrandCampusZoneRepository.ZoneRow> findAllByTenant(long tenantId, int limit) {
            return rows.stream().limit(limit).toList();
        }

        @Override
        public boolean insert(ErrandCampusZoneRepository.ZoneRow row) {
            throw new UnsupportedOperationException("判定测试不写区域");
        }

        @Override
        public boolean compareAndSet(ErrandCampusZoneRepository.ZoneRow next, long expectRowVersion) {
            throw new UnsupportedOperationException("判定测试不写区域");
        }

        @Override
        public Optional<ErrandCampusZoneRepository.ZoneRow> find(long tenantId,
                                                                 com.feige.v2.kernel.id.PublicId id) {
            throw new UnsupportedOperationException("判定测试不写区域");
        }

        @Override
        public CursorPage<ErrandCampusZoneRepository.ZoneRow> page(long tenantId,
                                                                   com.feige.v2.kernel.id.PublicId campusId,
                                                                   String cursor, int limit) {
            throw new UnsupportedOperationException("判定测试不写区域");
        }

        @Override
        public boolean existsByName(long tenantId, String name) {
            throw new UnsupportedOperationException("判定测试不写区域");
        }
    }

    private static final class FakeCampusPolicy
            implements com.feige.v2.commerce.port.ErrandCampusPolicyRepository {
        private final java.util.Map<Long, PolicyRow> rows = new java.util.HashMap<>();

        @Override
        public Optional<PolicyRow> find(long tenantId) {
            return Optional.ofNullable(rows.get(tenantId));
        }

        @Override
        public boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit) {
            throw new UnsupportedOperationException("判定测试不写学校策略");
        }
    }

    /** 只回答"本校当前发布行"的配置仓储（V147）：判定只读距离上限与配额两格。 */
    private static final class PublishedLimits
            implements com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository {

        private ConfigRow published;

        void publish(long tenantId, int maxDistanceMeters, int dailyQuota) {
            var d = com.feige.v2.commerce.domain.errand.ErrandOperationSettings.DEFAULTS;
            var operations = new com.feige.v2.commerce.domain.errand.ErrandOperationSettings(
                    d.acceptWindowMinutes(), d.pickupWindowMinutes(), d.deliveryWindowMinutes(),
                    d.platformCommissionBps(), d.riderDefaultBps(), d.riderDefaultEnabled(), dailyQuota,
                    maxDistanceMeters, d.receiptCodeLockMinutes(), d.receiptRegenerateCooldownSeconds(),
                    d.locationStaleMinutes(), d.locationJumpMeters(), d.urgeMaxPerOrder(), d.itemValueCeilingMinor());
            published = new ConfigRow(PublicId.random(), tenantId, 1, ConfigStatus.PUBLISHED, "REQUIRED", 1, 3,
                    "REQUIRED", 1, 3, 30, 48, 5, 180, 7, false, 200L, 10_000_000L, null, 300, 100, 30, operations,
                    "测试发布行", PublicId.random(), null, "checksum", T0, T0, 1L);
        }

        @Override
        public Optional<ConfigRow> findPublished(long tenantId) {
            return Optional.ofNullable(published).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public boolean insert(ConfigRow row) {
            throw new UnsupportedOperationException("判定测试不写配置");
        }

        @Override
        public boolean compareAndSet(ConfigRow next, long expectRowVersion) {
            throw new UnsupportedOperationException("判定测试不写配置");
        }

        @Override
        public Optional<ConfigRow> find(long tenantId, PublicId id) {
            throw new UnsupportedOperationException("判定只读发布行");
        }

        @Override
        public List<ConfigRow> findByStatus(long tenantId, ConfigStatus status) {
            throw new UnsupportedOperationException("判定只读发布行");
        }

        @Override
        public List<ConfigRow> findDueScheduled(Instant now) {
            throw new UnsupportedOperationException("判定只读发布行");
        }

        @Override
        public List<ConfigRow> history(long tenantId, int limit) {
            throw new UnsupportedOperationException("判定只读发布行");
        }

        @Override
        public int maxPublishedVersion(long tenantId) {
            throw new UnsupportedOperationException("判定只读发布行");
        }
    }
}
