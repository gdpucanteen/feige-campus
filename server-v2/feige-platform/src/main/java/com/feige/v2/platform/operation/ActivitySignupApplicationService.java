package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.ActivitySignupRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 活动报名用例（V94 / CT-A1）：报名、取消、候补递补、签到、名单。
 *
 * <p><b>这个类存在的理由</b>：在 V94 之前，活动域只有"建单"和"列表"两条路，报名事实表连表都没有
 * （V7 建过、孤儿表清零时删了），于是活动状态恒为 OPEN、名额永不递减、过期仍显示"报名中"——
 * 建出来的活动是一张海报，不是一场可以报名、可以核验签到的活动。
 *
 * <p><b>两条纪律，改这个类之前先读</b>：
 * <ol>
 *   <li><b>名额裁决权只在 SQL</b>（{@link ActivitySignupRepository#claimSeat}）。本类里所有
 *       {@code activity.full()} / {@code signupOpenAt(now)} 的预读<b>只用来生成错误消息</b>，
 *       不能当裁决依据——把预读当裁决就是 TOCTOU：两个请求同时读到"还剩 1 个座位"，
 *       然后都放行，名额被击穿。真正的裁决是那条条件 UPDATE 的 affected rows。</li>
 *   <li><b>占座与报名行必须同一事务</b>。顺序是"先落报名行（WAITLISTED）→ 再占座 → 占到了提升为
 *       SIGNED_UP"，不是"先占座再落行"：后者一旦落行失败（并发重复提交撞唯一键），座位已经加过 1，
 *       只能靠手写补偿还回去，而补偿写漏一处就是永久漏座。现在任何一步抛异常都由
 *       {@link UnitOfWork} 回滚把计数一起撤销，不需要补偿代码。</li>
 * </ol>
 */
public class ActivitySignupApplicationService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int PROMOTION_ATTEMPTS = 3;

    private final ActivityRepository activities;
    private final ActivitySignupRepository signups;
    private final OperationAuditGateway audit;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public ActivitySignupApplicationService(ActivityRepository activities, ActivitySignupRepository signups,
                                            OperationAuditGateway audit, UnitOfWork unitOfWork, TimeProvider time) {
        this.activities = Objects.requireNonNull(activities, "activities");
        this.signups = Objects.requireNonNull(signups, "signups");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 报名回执：状态可能是 SIGNED_UP（抢到座）或 WAITLISTED（满员进候补）。
     *
     * <p>{@code created = false} 表示"这次没有新建事实，返回的是已存在的报名"——
     * 报名是幂等的（目标状态就是"我报上了"），重复提交不该报错。
     */
    public record SignupReceipt(ActivitySignup signup, Activity activity, boolean created) {
    }

    /** 取消回执：{@code promoted} 非空表示这次取消把一位候补递补上了座。 */
    public record CancelReceipt(ActivitySignup cancelled, Optional<ActivitySignup> promoted, Activity activity) {
    }

    // ------------------------------------------------------------------ 用户侧

    public SignupReceipt signup(ActiveTenant tenant, PublicId activityId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(activityId, "activityId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Activity activity = requireVisibleActivity(tenant, activityId);
            // 预读只为消息：真裁决在 claimSeat 的 SQL 谓词上
            require(activity.signupOpenAt(now), ErrorCode.CONFLICT,
                    "活动当前不可报名（state=" + activity.state() + "，报名截止 " + activity.signupClosesAt()
                            + "）——已截止或已结束的活动不再接受报名");
            PublicId accountId = tenant.actorId();
            Optional<ActivitySignup> existing = signups.find(activityId, accountId);
            if (existing.isPresent() && existing.get().active()) {
                // 报名是幂等的：目标状态就是"我报上了"。重复提交（弱网重试、手抖双击）
                // 返回现状而不是 409——把重试判成冲突会让用户以为没报上，然后再点一次。
                // 这里也是"取消后重新报名"与"重复提交"的分界线：CANCELLED 不算 active。
                return new SignupReceipt(existing.get(), activity, false);
            }
            ActivitySignup row = existing
                    .map(cancelled -> cancelled.revived(now))
                    .orElseGet(() -> ActivitySignup.waitlisted(PublicId.random(), tenant.tenantId(), activityId,
                            accountId, now));
            if (existing.isPresent()) {
                require(signups.updateState(row, existing.get().version()), ErrorCode.CONFLICT,
                        "报名状态已被并发修改，请重试");
            } else {
                require(signups.insert(row), ErrorCode.CONFLICT, "已报名，请勿重复提交");
            }
            if (signups.claimSeat(activityId, tenant.tenantId(), now)) {
                ActivitySignup seated = row.promoted(now);
                require(signups.updateState(seated, row.version()), ErrorCode.CONFLICT,
                        "占座成功但报名状态被并发修改，请重试（座位已由事务回滚释放）");
                row = seated;
            }
            return new SignupReceipt(row, activities.findById(activityId).orElse(activity), true);
        });
    }

    /** 取消报名；若释放了座位且有候补，按报名先后自动递补一位。 */
    public CancelReceipt cancel(ActiveTenant tenant, PublicId activityId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(activityId, "activityId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Activity activity = requireVisibleActivity(tenant, activityId);
            ActivitySignup row = signups.find(activityId, tenant.actorId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("尚未报名该活动"));
            if (ActivitySignup.CANCELLED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("报名已是取消态，无需重复取消");
            }
            // 领域方法对 CHECKED_IN 会抛 IllegalStateException（500）；请求与事实冲突应是 409，
            // 所以这里先判一次，领域守卫留作第二道防线（同 CT-A4 的 restoreRating 做法）
            if (ActivitySignup.CHECKED_IN.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("已签到的报名不能取消（已到场）");
            }
            boolean released = row.occupiesSeat() && signups.releaseSeat(activityId, tenant.tenantId());
            ActivitySignup cancelled = row.cancelled(now);
            require(signups.updateState(cancelled, row.version()), ErrorCode.CONFLICT,
                    "报名状态已被并发修改，请重试");
            Optional<ActivitySignup> promoted = released ? promoteNext(activityId, tenant.tenantId(), now)
                    : Optional.empty();
            return new CancelReceipt(cancelled, promoted, activities.findById(activityId).orElse(activity));
        });
    }

    /**
     * 候补递补：取队列最早的一位，占座成功后提升。
     *
     * <p>为什么失败时只是"这次没递补"而不是抛错：递补是取消的**附带效果**，
     * 不能让"某位候补恰好同时取消"把用户的取消请求打回 409。座位已经释放，
     * 下一次取消/清扫还会再尝试——宁可晚一位递补，也不能让取消本身失败。
     */
    private Optional<ActivitySignup> promoteNext(PublicId activityId, long tenantId, Instant now) {
        for (int attempt = 0; attempt < PROMOTION_ATTEMPTS; attempt++) {
            Optional<ActivitySignup> next = signups.nextWaitlisted(activityId);
            if (next.isEmpty()) {
                return Optional.empty();
            }
            ActivitySignup candidate = next.get();
            // 座位刚由本事务释放，activity 行锁持有到提交，因此这里的占座不会被别人抢走；
            // 仍可能失败的唯一成因是"报名已截止"——那种情况下本来就不该递补
            if (!signups.claimSeat(activityId, tenantId, now)) {
                return Optional.empty();
            }
            ActivitySignup seated = candidate.promoted(now);
            if (signups.updateState(seated, candidate.version())) {
                return Optional.of(seated);
            }
            // 该候补行被并发改过（多半是他自己同时取消了）：先把刚占的座还回去，再重读队首重试。
            // 不还座就直接重试会让 signed_up_count 随每次 CAS 失败永久 +1：活动越用越"满"、
            // 真实座位丢失；占座数越过容量后 Activity 构造期不变量直接抛错——读活动变成 500。
            if (!signups.releaseSeat(activityId, tenantId)) {
                // 还座失败说明活动行已不可还（例如被并发关停）：宁可本轮不递补，也不留假占座。
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** 我对某活动的报名事实；没有报名则 404（不返回"空壳 200"，前端不必猜）。 */
    public ActivitySignup mySignup(ActiveTenant tenant, PublicId activityId) {
        Objects.requireNonNull(tenant, "tenant");
        requireVisibleActivity(tenant, activityId);
        return signups.find(activityId, tenant.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("尚未报名该活动"));
    }

    /** 我的报名列表（含已取消，让用户能看见自己取消过什么）。 */
    public CursorPage<ActivitySignup> listMine(ActiveTenant tenant, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        requirePageSize(limit);
        return signups.listMine(tenant.tenantId(), tenant.actorId(), cursor, limit);
    }

    // ------------------------------------------------------------------ 管理侧

    /** 报名名单（核验签到用），按报名先后排序。 */
    public CursorPage<ActivitySignup> roster(ActiveTenant tenant, PublicId activityId, PublicId cursor, int limit) {
        requireAdmin(tenant, "查看活动报名名单");
        requirePageSize(limit);
        Activity activity = activities.findById(activityId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + activityId));
        tenant.requireSameTenant(activity.tenantId());
        return signups.listOfActivity(tenant.tenantId(), activityId, cursor, limit);
    }

    /**
     * 签到核验：只有占着座的报名可以核销，重复扫码幂等（返回当前事实，不重复记账）。
     *
     * <p>幂等是刻意的：现场扫码必然有重试（网络抖动、手抖连点），把重试判成 409 会让
     * 检票口卡住一个人。而"候补/已取消来签到"是真实的状态冲突，必须 409 说清原因。
     */
    public ActivitySignup checkIn(ActiveTenant tenant, PublicId signupId) {
        requireAdmin(tenant, "核验活动签到");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            ActivitySignup row = signups.findById(signupId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("报名记录不存在: " + signupId));
            tenant.requireSameTenant(row.tenantId());
            if (ActivitySignup.CHECKED_IN.equals(row.state())) {
                return row;
            }
            if (ActivitySignup.WAITLISTED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("该用户处于候补队列、未占座，不能签到");
            }
            if (ActivitySignup.CANCELLED.equals(row.state())) {
                throw ErrorCode.CONFLICT.of("该报名已取消，不能签到");
            }
            ActivitySignup checkedIn = row.checkedIn(now);
            require(signups.updateState(checkedIn, row.version()), ErrorCode.CONFLICT,
                    "报名状态已被并发修改，请重新扫码");
            audit(AdminAuditService.SensitiveAction.ACTIVITY_CHECK_IN, tenant, checkedIn.activityId(),
                    "signup=" + signupId.value() + " account=" + checkedIn.accountId().value());
            return checkedIn;
        });
    }

    // ------------------------------------------------------------------ 状态清扫

    /**
     * 把"报名已截止"的活动从 OPEN/FULL 落到 CLOSED。由清扫器周期调用。
     *
     * <p>这是"过期仍显示报名中"的正面修法：只拦写侧（报名入口）时，读侧看到的仍是 OPEN。
     *
     * @return 本次真正收敛的行数
     */
    public int closeExpired(int limit) {
        int batch = Math.max(1, Math.min(limit, 500));
        return activities.closeExpired(time.now(), batch);
    }

    // ------------------------------------------------------------------ 内部

    /** 跨租户 id 一律 404（不泄露别校有这个活动），与 {@code ActivityApplicationService#byId} 同口径。 */
    private Activity requireVisibleActivity(ActiveTenant tenant, PublicId activityId) {
        Activity activity = activities.findById(activityId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + activityId));
        tenant.requireSameTenant(activity.tenantId());
        return activity;
    }

    private static void requireAdmin(ActiveTenant tenant, String action) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("执行 " + action + " 需要管理员角色");
        }
    }

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
    }

    private void audit(AdminAuditService.SensitiveAction action, ActiveTenant tenant, PublicId targetId,
                       String detail) {
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), action.actionCode(), "activity", targetId, null, detail, null,
                null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }
}
