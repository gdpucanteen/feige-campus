package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.support.MinuteOfDayWindow;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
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
 * 校园归属（档案租户与订单租户不符 → CAMPUS_MISMATCH）→ <b>在线开关（P2-27：骑手自己关掉了
 * "在线接单" → RIDER_OFFLINE）</b>→ 服务时段（{@code active_from/active_to} 当日窗口）→
 * <b>可服务区域（P3-29：{@code allowed_zone} 非空时订单校园要有同名开放区域 → ZONE_NOT_ALLOWED）</b>→
 * 资质等级（BASIC=1/VERIFIED=2/PRO=3）→ 距离上限 → 当日配额。
 * 返回的 {@link RiderEligibility} 是值对象，订单聚合还会复核凭证与订单/租户/校园归属及时间窗。
 *
 * <p>距离上限与当日配额来自部署配置（本类构造参数），库表没有对应列；接单量本身由调用方
 * 按服务端事实统计后传入（{@code Request#acceptedCountToday}），本类不重复计数。
 *
 * <p>P2-27：{@code online} 在此之前只有写、没有读——骑手在档案页取消"在线接单"后仍能接任意一单，
 * 端上的"已下线"是一个与系统行为完全无关的标签。现在它进入本判定（两个入口同序），
 * 下线即 {@code RIDER_OFFLINE}；但它**不**进 {@code blocksEarningSettlement}——
 * 下线是"此刻想不想接"的自陈开关，不是骑手身份事实，不能事后扣住已完成劳务的应得收入。
 */
public final class JooqRiderEligibility implements RiderEligibilityPort, RiderEligibilityPort.Candidates {

    private static final Field<String> QUALIFICATION =
            field(name("errand_rider_profile", "qualification_level"), String.class);
    private static final Field<Long> PROFILE_TENANT_ID =
            field(name("errand_rider_profile", "tenant_id"), Long.class);
    private static final Field<LocalTime> ACTIVE_FROM =
            field(name("errand_rider_profile", "active_from"), LocalTime.class);
    private static final Field<LocalTime> ACTIVE_TO =
            field(name("errand_rider_profile", "active_to"), LocalTime.class);
    private static final Field<String> ALLOWED_ZONE =
            field(name("errand_rider_profile", "allowed_zone"), String.class);
    private static final Field<java.time.LocalDateTime> SUSPENDED_UNTIL =
            field(name("errand_rider_profile", "suspended_until"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> APPROVED_AT =
            field(name("errand_rider_profile", "approved_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> DENIED_AT =
            field(name("errand_rider_profile", "denied_at"), java.time.LocalDateTime.class);
    private static final Field<String> DENIED_REASON =
            field(name("errand_rider_profile", "denied_reason"), String.class);
    private static final Field<Boolean> ONLINE =
            field(name("errand_rider_profile", "online"), Boolean.class);
    private static final Field<byte[]> PROFILE_ACCOUNT_ID =
            field(name("errand_rider_profile", "account_id"), byte[].class);

    private final DSLContext dsl;
    private final TimeProvider time;
    private final int maxDistanceMeters;
    private final int dailyAcceptedQuota;
    /**
     * 校园服务区域行（P3-29 的 {@code allowed_zone} 判定要按订单校园取区域行）。
     * 可空 = 不判区域：与 {@code ErrandApplicationService} 的校园闸同一约定（未注入不限制），
     * 装配根在 {@code V2CommerceConfiguration} 里注入。
     */
    private final ErrandCampusZoneRepository campusZones;
    private final ErrandCampusPolicyRepository campusPolicies;
    /**
     * 本校发布配置（V147）：距离上限与当日配额优先取发布行，无发布行回落部署变量。
     * 可空 = 只看部署变量（测试直构口径）。
     */
    private final ErrandFulfillmentConfigRepository configs;

    public JooqRiderEligibility(DSLContext dsl, TimeProvider time, int maxDistanceMeters, int dailyAcceptedQuota) {
        this(dsl, time, maxDistanceMeters, dailyAcceptedQuota, null, null);
    }

    public JooqRiderEligibility(DSLContext dsl, TimeProvider time, int maxDistanceMeters, int dailyAcceptedQuota,
                                ErrandCampusZoneRepository campusZones) {
        this(dsl, time, maxDistanceMeters, dailyAcceptedQuota, campusZones, null);
    }

    public JooqRiderEligibility(DSLContext dsl, TimeProvider time, int maxDistanceMeters, int dailyAcceptedQuota,
                                ErrandCampusZoneRepository campusZones, ErrandFulfillmentConfigRepository configs) {
        this(dsl, time, maxDistanceMeters, dailyAcceptedQuota, campusZones, null, configs);
    }

    public JooqRiderEligibility(DSLContext dsl, TimeProvider time, int maxDistanceMeters, int dailyAcceptedQuota,
                                ErrandCampusZoneRepository campusZones,
                                ErrandCampusPolicyRepository campusPolicies,
                                ErrandFulfillmentConfigRepository configs) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
        if (maxDistanceMeters <= 0 || dailyAcceptedQuota <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("骑手距离上限与当日配额必须为正: distance=" + maxDistanceMeters
                    + " quota=" + dailyAcceptedQuota);
        }
        this.maxDistanceMeters = maxDistanceMeters;
        this.dailyAcceptedQuota = dailyAcceptedQuota;
        this.campusZones = campusZones;
        this.campusPolicies = campusPolicies;
        this.configs = configs;
    }

    /** 本次判定用的距离上限与配额：一次判定只读一次配置，同一次判定内两个数同源。 */
    private record RiderLimits(int maxDistanceMeters, int dailyAcceptedQuota) {
    }

    private RiderLimits limitsOf(long tenantId) {
        RiderLimits deployed = new RiderLimits(maxDistanceMeters, dailyAcceptedQuota);
        if (configs == null) {
            return deployed;
        }
        return configs.findPublished(tenantId)
                .map(row -> new RiderLimits(row.operations().riderMaxDistanceMeters(),
                        row.operations().riderDailyQuota()))
                .orElse(deployed);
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
        Record profile = dsl.select(QUALIFICATION, PROFILE_TENANT_ID, ACTIVE_FROM, ACTIVE_TO, ALLOWED_ZONE,
                        SUSPENDED_UNTIL, APPROVED_AT, DENIED_AT, ONLINE)
                .from(table(name("errand_rider_profile")))
                .where(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(request.riderId().uuid())))
                .fetchOne();
        return decide(request, profile, time.now(), limitsOf(request.tenantId()),
                zone -> withinAllowedZone(zone, request, request.serviceAt()));
    }

    @Override
    public RiderEligibility evaluateForSettlement(Request request) {
        Objects.requireNonNull(request,"request");
        Record profile = dsl.select(QUALIFICATION,PROFILE_TENANT_ID,ACTIVE_FROM,ACTIVE_TO,ALLOWED_ZONE,
                        SUSPENDED_UNTIL,APPROVED_AT,DENIED_AT,ONLINE)
                .from(table(name("errand_rider_profile")))
                .where(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(request.riderId().uuid())))
                .forUpdate().fetchOne();
        return decide(request,profile,time.now(),limitsOf(request.tenantId()),
                zone -> withinAllowedZone(zone,request,request.serviceAt()));
    }

    private RiderEligibility decide(Request request, Record profile, Instant evaluatedAt, RiderLimits limits,
                                    java.util.function.Predicate<String> allowed) {
        int distanceCap = limits.maxDistanceMeters();
        if (profile == null || profile.get(APPROVED_AT) == null) {
            java.time.LocalDateTime deniedAt = profile == null ? null : profile.get(DENIED_AT);
            if (deniedAt != null) {
                return ineligible(request, RiderEligibility.Decision.RIDER_DENIED, "资质审批未通过，请按驳回原因补件后重新提交",
                        evaluatedAt, distanceCap);
            }
            return ineligible(request, RiderEligibility.Decision.RIDER_INACTIVE, "无骑手档案或尚未审批通过",
                    evaluatedAt, distanceCap);
        }
        java.time.LocalDateTime suspendedUntil = profile.get(SUSPENDED_UNTIL);
        if (suspendedUntil != null && request.serviceAt().isBefore(CommerceValues.instant(suspendedUntil))) {
            return ineligible(request, RiderEligibility.Decision.RIDER_BANNED, "账号停用至 " + suspendedUntil,
                    evaluatedAt, distanceCap);
        }
        Long profileTenant = profile.get(PROFILE_TENANT_ID);
        if (profileTenant == null || profileTenant != request.tenantId()) {
            return ineligible(request, RiderEligibility.Decision.CAMPUS_MISMATCH, "骑手档案归属租户 " + profileTenant
                    + "，与订单租户 " + request.tenantId() + " 不一致", evaluatedAt, distanceCap);
        }
        // P2-27：骑手自己关掉了"在线接单"就不再出现在接单池里。判据放在账号事实之后、
        // 时段/等级/距离/配额之前：离线是骑手的主动选择，报它比报"不在可服务时段"更贴近事实。
        if (!Boolean.TRUE.equals(profile.get(ONLINE))) {
            return ineligible(request, RiderEligibility.Decision.RIDER_OFFLINE, "已关闭在线接单，请在骑手档案页重新开启",
                    evaluatedAt, distanceCap);
        }
        if (!withinServiceWindow(profile, request.tenantId(), request.serviceAt())) {
            return ineligible(request, RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW,
                    "服务时刻 " + request.serviceAt() + " 不在骑手可服务时段内", evaluatedAt, distanceCap);
        }
        // P3-29：可服务校园区域（allowed_zone）。放在时段之后：两者都是"服务范围"事实，
        // 而等级/距离/配额是"这一单能不能接"的事实。NULL 或未注入区域行 = 不限制（向后兼容）。
        if (!allowed.test(profile.get(ALLOWED_ZONE))) {
            return ineligible(request, RiderEligibility.Decision.ZONE_NOT_ALLOWED,
                    "骑手可服务区域「" + profile.get(ALLOWED_ZONE) + "」不含订单校园 " + request.campusId()
                            + " 的开放区域", evaluatedAt, distanceCap);
        }
        int riderTier = tierOf(profile.get(QUALIFICATION));
        if (riderTier < request.requiredTier()) {
            return ineligible(request, RiderEligibility.Decision.TIER_TOO_LOW, "骑手等级 " + riderTier
                    + " 低于订单要求 " + request.requiredTier(), evaluatedAt, distanceCap);
        }
        if (request.distanceMeters() > distanceCap) {
            return ineligible(request, RiderEligibility.Decision.DISTANCE_EXCEEDED, "配送距离 "
                    + request.distanceMeters() + "m 超出上限 " + distanceCap + "m", evaluatedAt,
                    distanceCap);
        }
        if (request.acceptedCountToday() >= limits.dailyAcceptedQuota()) {
            return ineligible(request, RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED, "当日已接单 "
                    + request.acceptedCountToday() + " 单，达到配额 " + limits.dailyAcceptedQuota(), evaluatedAt,
                    distanceCap);
        }
        return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(), request.campusId(),
                riderTier, request.requiredTier(), request.distanceMeters(), distanceCap,
                request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(), evaluatedAt,
                RiderEligibility.Decision.ELIGIBLE, null);
    }

    /**
     * 订单外的"我现在能不能接单"。判据与 {@link #evaluate(Request)} 同源同序（档案存在且已审批 →
     * 停用期 → 归属租户 → 在线开关（P2-27）→ 服务时段 → 当日配额），只是没有目标订单，因此：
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
     *
     * <p>P3-29：可服务区域（{@code ZONE_NOT_ALLOWED}）在这里<b>判不了</b>——它要按订单校园取区域行，
     * 而"我能接单吗"没有目标订单（与 {@code TIER_TOO_LOW}/{@code DISTANCE_EXCEEDED} 同一族理由）。
     * 骑手的区域配置在管理端骑手列表可见，不会出现"页面说能接、抢单才说不行"的归因错位。
     */
    @Override
    public RiderStanding evaluateStanding(StandingRequest request) {
        Objects.requireNonNull(request, "request");
        Record profile = dsl.select(QUALIFICATION, PROFILE_TENANT_ID, ACTIVE_FROM, ACTIVE_TO,
                        SUSPENDED_UNTIL, APPROVED_AT, DENIED_AT, DENIED_REASON, ONLINE)
                .from(table(name("errand_rider_profile")))
                .where(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(request.riderId().uuid())))
                .fetchOne();
        Instant evaluatedAt = time.now();
        LocalTime from = profile == null ? null : profile.get(ACTIVE_FROM);
        LocalTime to = profile == null ? null : profile.get(ACTIVE_TO);
        java.time.LocalDateTime suspendedUntil = profile == null ? null : profile.get(SUSPENDED_UNTIL);
        java.time.LocalDateTime deniedAt = profile == null ? null : profile.get(DENIED_AT);
        String deniedReason = profile == null ? null : profile.get(DENIED_REASON);
        boolean withinWindow = profile != null && withinServiceWindow(profile, request.tenantId(), request.serviceAt());
        int tier = profile == null || profile.get(APPROVED_AT) == null ? 0 : tierOf(profile.get(QUALIFICATION));
        Long profileTenant = profile == null ? null : profile.get(PROFILE_TENANT_ID);
        boolean belongsToTenant = profileTenant != null && profileTenant == request.tenantId();
        boolean online = profile != null && Boolean.TRUE.equals(profile.get(ONLINE));
        RiderLimits limits = limitsOf(request.tenantId());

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
        } else if (!online) {
            // P2-27：与 evaluate 同序同源——下线是主动选择，排在时段/配额之前
            decision = RiderEligibility.Decision.RIDER_OFFLINE;
            detail = "已关闭在线接单，请在骑手档案页重新开启";
        } else if (!withinWindow) {
            decision = RiderEligibility.Decision.OUT_OF_SERVICE_WINDOW;
            detail = "此刻不在可服务时段内";
        } else if (request.acceptedCountToday() >= limits.dailyAcceptedQuota()) {
            decision = RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED;
            detail = "当日已接单 " + request.acceptedCountToday() + " 单，达到配额 " + limits.dailyAcceptedQuota();
        } else {
            decision = RiderEligibility.Decision.ELIGIBLE;
            detail = null;
        }
        return new RiderStanding(request.riderId(), request.tenantId(), profile != null, decision, tier, from, to,
                withinWindow, request.acceptedCountToday(), limits.dailyAcceptedQuota(), limits.maxDistanceMeters(),
                profile == null || profile.get(APPROVED_AT) == null ? null
                        : CommerceValues.instant(profile.get(APPROVED_AT)),
                suspendedUntil == null ? null : CommerceValues.instant(suspendedUntil), deniedReason, detail,
                evaluatedAt);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 骑手可服务时段（P3-29）：判定统一走 {@link MinuteOfDayWindow}——与校园服务区域门同一把尺子
     * （半开 {@code [from, to)}、跨零点或、零宽空）。
     *
     * <p>此前这里是一把<b>私有的</b>尺子：闭区间、且 {@code from > to} 恒 false。两者差别在
     * "夜班窗口"上是要命的：运维配 22:00–06:00，校园门认为是合法夜班，骑手门认为永关，
     * 骑手永久接不了单而页面只说"此刻不在可服务时段内"。
     */
    private boolean withinServiceWindow(Record profile, long tenantId, Instant serviceAt) {
        LocalTime at = serviceAt.atZone(java.time.ZoneOffset.UTC).toLocalTime();
        return MinuteOfDayWindow.of(profile.get(ACTIVE_FROM), profile.get(ACTIVE_TO)).covers(at);
    }

    /** 校园时区缺失时回落 UTC：与校园服务区域门同一约定，避免用进程默认时区改变判定。 */
    private ZoneId campusZone(long tenantId) {
        return campusPolicies == null ? ZoneId.of("UTC") : campusPolicies.find(tenantId)
                .map(ErrandCampusPolicyRepository.PolicyRow::timeZone)
                .orElse(ZoneId.of("UTC"));
    }

    /**
     * 骑手可服务校园区域（P3-29）：{@code allowed_zone} 非空时，订单校园必须存在一条
     * <b>同名且可服务</b>的区域，且服务时刻落在该区域的开放时段内。
     *
     * <p>NULL = 不限制（历史行与绝大多数骑手就是这个值，行为与加上本判定之前完全一致）。
     * 注入缺失（{@code campusZones == null}）同样不判：与校园闸同一约定。
     */
    private boolean withinAllowedZone(String allowedZone, Request request, Instant serviceAt) {
        if (allowedZone == null || allowedZone.isBlank() || campusZones == null) {
            return true;
        }
        ZoneId campusTimeZone = campusZone(request.tenantId());
        LocalTime at = serviceAt.atZone(campusTimeZone).toLocalTime();
        return campusZones.findByCampus(request.tenantId(), request.campusId()).stream()
                .filter(row -> row.serviceable() && allowedZone.equals(row.name()))
                .anyMatch(row -> row.coversMinuteOfDay(at));
    }

    @Override
    public java.util.List<Candidate> find(com.feige.v2.commerce.domain.errand.ErrandOrder order, Instant now,
                                          String query, PublicId exact, PublicId after, int limit) {
        long tenant = order.tenantId();
        Field<String> displayName = field(name("account", "display_name"), String.class);
        var filter = PROFILE_TENANT_ID.eq(tenant).and(APPROVED_AT.isNotNull());
        if (after != null) filter = filter.and(PROFILE_ACCOUNT_ID.gt(UuidBytes.toBytes(after.uuid())));
        if (exact != null) filter = filter.and(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(exact.uuid())));
        if (query != null && !query.isBlank()) {
            var match = displayName.like("%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%", '!');
            if (query.matches("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
                match = match.or(PROFILE_ACCOUNT_ID.eq(UuidBytes.toBytes(query)));
            }
            filter = filter.and(match);
        }
        var rows = dsl.select(PROFILE_ACCOUNT_ID, displayName, QUALIFICATION, PROFILE_TENANT_ID, ACTIVE_FROM,
                        ACTIVE_TO, ALLOWED_ZONE, SUSPENDED_UNTIL, APPROVED_AT, DENIED_AT, ONLINE)
                .from(table(name("errand_rider_profile"))).join(table(name("account")))
                .on(field(name("account", "id"), byte[].class).eq(PROFILE_ACCOUNT_ID))
                .where(filter).orderBy(PROFILE_ACCOUNT_ID.asc()).limit(limit).fetch();
        if (rows.isEmpty()) return java.util.List.of();
        var limits = limitsOf(tenant);
        var day = com.feige.v2.commerce.domain.errand.RiderServiceDay.containing(now);
        var counts = JooqErrandOrderRepository.acceptedCounts(dsl, tenant,
                rows.map(row -> row.get(PROFILE_ACCOUNT_ID)), day.from(), day.to());
        var zones = campusZones == null ? java.util.List.<ErrandCampusZoneRepository.ZoneRow>of()
                : campusZones.findByCampus(tenant, order.campusId());
        var local = now.atZone(campusZone(tenant)).toLocalTime();
        var open = zones.stream().filter(zone -> zone.serviceable() && zone.coversMinuteOfDay(local))
                .map(ErrandCampusZoneRepository.ZoneRow::name).collect(java.util.stream.Collectors.toSet());
        return rows.map(row -> {
            var id = PublicId.of(UuidBytes.fromBytes(row.get(PROFILE_ACCOUNT_ID)));
            var request = new Request(id, order.orderId(), order.campusId(), tenant, order.requiredRiderTier(),
                    order.distanceMeters(), order.serviceWindowStart(), order.serviceWindowEnd(), now,
                    counts.getOrDefault(id.value(), 0));
            var decision = decide(request, row, now, limits,
                    zone -> campusZones == null || zone == null || zone.isBlank() || open.contains(zone));
            String reason = !zones.isEmpty() && open.isEmpty() ? "ZONE_NOT_ALLOWED"
                    : decision.eligible() ? null : decision.decision().name();
            return new Candidate(id.value(), row.get(displayName), row.get(QUALIFICATION), reason == null, reason);
        });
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
