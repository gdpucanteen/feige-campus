package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;

/**
 * {@link RiderEligibilityPort} 的 jOOQ 实现：读 {@code errand_rider_profile} 做每次接单/每次补偿重放
 * 都要重跑的核验（V1 只在接单时校验一次，被永久封禁的骑手能靠历史消息补偿入账）。
 *
 * <p>判定顺序即语义优先级：账号事实（无档案/未批准 → INACTIVE；停用中 → BANNED）→
 * 校园归属（档案租户与订单租户不符 → CAMPUS_MISMATCH）→ 服务时段（{@code active_from/active_to}
 * 当日窗口）→ 资质等级（BASIC=1/VERIFIED=2/PRO=3）→ 距离上限 → 当日配额。
 * 返回的 {@link RiderEligibility} 是值对象，订单聚合还会复核凭证与订单/租户/校园归属及时间窗。
 *
 * <p>距离上限与当日配额来自部署配置（本类构造参数），库表没有对应列；接单量本身由调用方
 * 按服务端事实统计后传入（{@code Request#acceptedCountToday}），本类不重复计数。
 */
public final class JooqRiderEligibility implements RiderEligibilityPort {

    private static final Field<String> QUALIFICATION =
            field(name("errand_rider_profile", "qualification_level"), String.class);
    private static final Field<Long> PROFILE_TENANT_ID =
            field(name("errand_rider_profile", "tenant_id"), Long.class);
    private static final Field<LocalTime> ACTIVE_FROM =
            field(name("errand_rider_profile", "active_from"), LocalTime.class);
    private static final Field<LocalTime> ACTIVE_TO =
            field(name("errand_rider_profile", "active_to"), LocalTime.class);
    private static final Field<java.time.LocalDateTime> SUSPENDED_UNTIL =
            field(name("errand_rider_profile", "suspended_until"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> APPROVED_AT =
            field(name("errand_rider_profile", "approved_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> DENIED_AT =
            field(name("errand_rider_profile", "denied_at"), java.time.LocalDateTime.class);
    private static final Field<String> DENIED_REASON =
            field(name("errand_rider_profile", "denied_reason"), String.class);
    private static final Field<byte[]> PROFILE_ACCOUNT_ID =
            field(name("errand_rider_profile", "account_id"), byte[].class);

    private final DSLContext dsl;
    private final TimeProvider time;
    private final int maxDistanceMeters;
    private final int dailyAcceptedQuota;

    public JooqRiderEligibility(DSLContext dsl, TimeProvider time, int maxDistanceMeters, int dailyAcceptedQuota) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
        if (maxDistanceMeters <= 0 || dailyAcceptedQuota <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("骑手距离上限与当日配额必须为正: distance=" + maxDistanceMeters
                    + " quota=" + dailyAcceptedQuota);
        }
        this.maxDistanceMeters = maxDistanceMeters;
        this.dailyAcceptedQuota = dailyAcceptedQuota;
    }

    @Override
    public void lockForAccept(PublicId riderId) {
        Objects.requireNonNull(riderId, "riderId");
        // 锁住该骑手的档案行（PK = account_id，全局唯一）。取不到行说明无档案，接单本就会判 INACTIVE，
        // 无需在此报错；RR 下未命中的等值 FOR UPDATE 只取间隙锁，代价可忽略。
        dsl.select(PROFILE_ACCOUNT_ID)
                .from(table(name("errand_rider_profile")))
                .where(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())))
                .forUpdate()
                .fetch();
    }

    @Override
    public RiderEligibility evaluate(Request request) {
        Objects.requireNonNull(request, "request");
        Record profile = dsl.select(QUALIFICATION, PROFILE_TENANT_ID, ACTIVE_FROM, ACTIVE_TO,
                        SUSPENDED_UNTIL, APPROVED_AT, DENIED_AT)
                .from(table(name("errand_rider_profile")))
                .where(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(request.riderId().uuid())))
                .fetchOne();
        Instant evaluatedAt = time.now();
        if (profile == null || profile.get(APPROVED_AT) == null) {
            java.time.LocalDateTime deniedAt = profile == null ? null : profile.get(DENIED_AT);
            if (deniedAt != null) {
                return ineligible(request, RiderEligibility.Decision.RIDER_DENIED, "资质审批未通过，请按驳回原因补件后重新提交",
                        evaluatedAt, maxDistanceMeters);
            }
            return ineligible(request, RiderEligibility.Decision.RIDER_INACTIVE, "无骑手档案或尚未审批通过",
                    evaluatedAt, maxDistanceMeters);
        }
        java.time.LocalDateTime suspendedUntil = profile.get(SUSPENDED_UNTIL);
        if (suspendedUntil != null && request.serviceAt().isBefore(CommerceValues.instant(suspendedUntil))) {
            return ineligible(request, RiderEligibility.Decision.RIDER_BANNED, "账号停用至 " + suspendedUntil,
                    evaluatedAt, maxDistanceMeters);
        }
        Long profileTenant = profile.get(PROFILE_TENANT_ID);
        if (profileTenant == null || profileTenant != request.tenantId()) {
            return ineligible(request, RiderEligibility.Decision.CAMPUS_MISMATCH, "骑手档案归属租户 " + profileTenant
                    + "，与订单租户 " + request.tenantId() + " 不一致", evaluatedAt, maxDistanceMeters);
        }
        if (!withinServiceWindow(profile, request.serviceAt())) {
            return ineligible(request, RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW,
                    "服务时刻 " + request.serviceAt() + " 不在骑手可服务时段内", evaluatedAt, maxDistanceMeters);
        }
        int riderTier = tierOf(profile.get(QUALIFICATION));
        if (riderTier < request.requiredTier()) {
            return ineligible(request, RiderEligibility.Decision.TIER_TOO_LOW, "骑手等级 " + riderTier
                    + " 低于订单要求 " + request.requiredTier(), evaluatedAt, maxDistanceMeters);
        }
        if (request.distanceMeters() > maxDistanceMeters) {
            return ineligible(request, RiderEligibility.Decision.DISTANCE_EXCEEDED, "配送距离 "
                    + request.distanceMeters() + "m 超出上限 " + maxDistanceMeters + "m", evaluatedAt,
                    maxDistanceMeters);
        }
        if (request.acceptedCountToday() >= dailyAcceptedQuota) {
            return ineligible(request, RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED, "当日已接单 "
                    + request.acceptedCountToday() + " 单，达到配额 " + dailyAcceptedQuota, evaluatedAt,
                    maxDistanceMeters);
        }
        return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(), request.campusId(),
                riderTier, request.requiredTier(), request.distanceMeters(), maxDistanceMeters,
                request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(), evaluatedAt,
                RiderEligibility.Decision.ELIGIBLE, null);
    }

    /**
     * 订单外的"我现在能不能接单"。判据与 {@link #evaluate(Request)} 同源同序（档案存在且已审批 →
     * 停用期 → 归属租户 → 服务时段 → 当日配额），只是没有目标订单，因此：
     * <ul>
     *   <li>不判 {@code TIER_TOO_LOW}——"等级够不够"必须有"要多少级"的那一单才成立；</li>
     *   <li>不判 {@code DISTANCE_EXCEEDED}——{@link RiderStanding} 的构造期直接把这条禁掉，
     *       没有目标订单就没有距离可判。</li>
     * </ul>
     * 资质等级仍然原样返回，供页面展示"我是 VERIFIED，能接哪类单"。
     *
     * <p>P3-30：本方法的分支顺序原先与 {@link #evaluate(Request)} <b>相反</b>（先判归属租户、后判
     * 停用期），而两处 javadoc 都自称"同源同序"。于是"既被停用、档案归属又对不上当前学校"的骑手
     * 在两个入口会拿到不同原因码：页面说 {@code CAMPUS_MISMATCH}，真正抢单时判 {@code RIDER_BANNED}。
     * 现已按类注释的优先级（账号事实 → 校园归属）与 {@code evaluate} 对齐。
     */
    @Override
    public RiderStanding evaluateStanding(StandingRequest request) {
        Objects.requireNonNull(request, "request");
        Record profile = dsl.select(QUALIFICATION, PROFILE_TENANT_ID, ACTIVE_FROM, ACTIVE_TO,
                        SUSPENDED_UNTIL, APPROVED_AT, DENIED_AT, DENIED_REASON)
                .from(table(name("errand_rider_profile")))
                .where(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(request.riderId().uuid())))
                .fetchOne();
        Instant evaluatedAt = time.now();
        LocalTime from = profile == null ? null : profile.get(ACTIVE_FROM);
        LocalTime to = profile == null ? null : profile.get(ACTIVE_TO);
        java.time.LocalDateTime suspendedUntil = profile == null ? null : profile.get(SUSPENDED_UNTIL);
        java.time.LocalDateTime deniedAt = profile == null ? null : profile.get(DENIED_AT);
        String deniedReason = profile == null ? null : profile.get(DENIED_REASON);
        boolean withinWindow = profile != null && withinServiceWindow(profile, request.serviceAt());
        int tier = profile == null || profile.get(APPROVED_AT) == null ? 0 : tierOf(profile.get(QUALIFICATION));
        Long profileTenant = profile == null ? null : profile.get(PROFILE_TENANT_ID);
        boolean belongsToTenant = profileTenant != null && profileTenant == request.tenantId();

        RiderEligibility.Decision decision;
        String detail;
        if (profile == null) {
            decision = RiderEligibility.Decision.RIDER_INACTIVE;
            detail = "尚无骑手档案，先在资质页提交材料";
        } else if (deniedAt != null) {
            decision = RiderEligibility.Decision.RIDER_DENIED;
            detail = "资质审批被驳回：" + (deniedReason == null ? "" : deniedReason);
        } else if (profile.get(APPROVED_AT) == null) {
            decision = RiderEligibility.Decision.RIDER_INACTIVE;
            detail = "档案待审批，通过后才能接单";
        } else if (suspendedUntil != null
                && request.serviceAt().isBefore(CommerceValues.instant(suspendedUntil))) {
            decision = RiderEligibility.Decision.RIDER_BANNED;
            detail = "账号停用至 " + suspendedUntil;
        } else if (!belongsToTenant) {
            decision = RiderEligibility.Decision.CAMPUS_MISMATCH;
            detail = "档案归属租户 " + profileTenant + "，与当前学校 " + request.tenantId() + " 不一致";
        } else if (!withinWindow) {
            decision = RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW;
            detail = "此刻不在可服务时段内";
        } else if (request.acceptedCountToday() >= dailyAcceptedQuota) {
            decision = RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED;
            detail = "当日已接单 " + request.acceptedCountToday() + " 单，达到配额 " + dailyAcceptedQuota;
        } else {
            decision = RiderEligibility.Decision.ELIGIBLE;
            detail = null;
        }
        return new RiderStanding(request.riderId(), request.tenantId(), profile != null, decision, tier, from, to,
                withinWindow, request.acceptedCountToday(), dailyAcceptedQuota, maxDistanceMeters,
                profile == null || profile.get(APPROVED_AT) == null ? null
                        : CommerceValues.instant(profile.get(APPROVED_AT)),
                suspendedUntil == null ? null : CommerceValues.instant(suspendedUntil), deniedReason, detail,
                evaluatedAt);
    }

    // ------------------------------------------------------------------ 内部

    private boolean withinServiceWindow(Record profile, Instant serviceAt) {
        LocalTime from = profile.get(ACTIVE_FROM);
        LocalTime to = profile.get(ACTIVE_TO);
        LocalTime at = serviceAt.atZone(java.time.ZoneOffset.UTC).toLocalTime();
        if (from != null && at.isBefore(from)) {
            return false;
        }
        return to == null || !at.isAfter(to);
    }

    private static int tierOf(String qualificationLevel) {
        return switch (qualificationLevel == null ? "" : qualificationLevel) {
            case "BASIC" -> 1;
            case "VERIFIED" -> 2;
            case "PRO" -> 3;
            default -> throw ErrorCode.INTERNAL_ERROR.of("未知骑手资质等级: " + qualificationLevel);
        };
    }

    private static RiderEligibility ineligible(Request request, RiderEligibility.Decision decision, String detail,
                                               Instant evaluatedAt, int maxDistanceMeters) {
        return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(), request.campusId(),
                0, request.requiredTier(), request.distanceMeters(), maxDistanceMeters,
                request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(), evaluatedAt,
                decision, detail);
    }
}
