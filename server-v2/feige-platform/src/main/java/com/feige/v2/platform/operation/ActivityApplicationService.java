package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 活动管理用例（契约 {@code POST /api/v2/admin/activities}）。
 *
 * <p>建活动 = 档期 + 容量 + 票价的一次写入，落一行 {@code operation_audit}（ACTIVITY_CREATE）。
 * 报名/候补/签到事实归 {@code activity_signup} 的用例所有（本期未装配），本类只负责活动主档——
 * 建出来的活动如果起期在未来即为 OPEN（报名型活动"建单即开报"；没有独立的开报路由，
 * 造成 DRAFT 等于造一个永远开不了口的空壳），已开始的时点建单落 DRAFT 并拒绝——
 * 对一个已经开始了的活动开放"报名"没有意义。
 *
 * <p>契约请求体的 {@code location} 自 V155 起、{@code coverMediaId} 自 V158 起是真实落点（均可空）；
 * 封面在落库前必须通过媒体门禁（本租户、已过审、未隔离、未删除），指向别校或未过审的媒体是 4xx，
 * 绝不把"存得进去但 C 端签不出 URL"的坏引用写进活动行。
 */
public class ActivityApplicationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final ActivityRepository activities;
    private final OperationAuditGateway audit;
    private final TimeProvider time;
    private final MediaApplicationService media;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    public ActivityApplicationService(ActivityRepository activities, OperationAuditGateway audit,
                                      TimeProvider time, MediaApplicationService media) {
        this.activities = Objects.requireNonNull(activities, "activities");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
        this.media = Objects.requireNonNull(media, "media");
    }

    /** 建单命令：字段与契约 {@code ActivityCreateRequest} 一一对应。 */
    public record CreateActivity(String title, String description, String location, Integer capacity,
                                 Long ticketAmountMinor, String currency, Instant startsAt, Instant endsAt,
                                 Instant signupDeadlineAt, PublicId coverMediaId) {
    }

    /** 编辑命令（V158/V161）：文案三格 + 封面；时间/容量/票价刻意不在请求体里。 */
    public record UpdateActivityCopy(String title, String description, String location, PublicId coverMediaId) {
    }

    public Activity create(ActiveTenant tenant, CreateActivity command) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(command, "command");
        requireAdmin(tenant, "创建活动");
        require(command.title() != null && !command.title().isBlank(), ErrorCode.VALIDATION_FAILED, "活动标题缺失");
        require(command.title().trim().length() <= 120, ErrorCode.VALIDATION_FAILED, "活动标题超长（契约上限 120）");
        require(command.location() == null || command.location().length() <= Activity.MAX_LOCATION_CHARS,
                ErrorCode.VALIDATION_FAILED, "活动地点超长（契约上限 " + Activity.MAX_LOCATION_CHARS + "）");
        require(command.description() == null || command.description().length() <= Activity.MAX_DESCRIPTION_CHARS,
                ErrorCode.VALIDATION_FAILED, "活动正文超长（契约上限 " + Activity.MAX_DESCRIPTION_CHARS + "）");
        require(command.startsAt() != null && command.endsAt() != null, ErrorCode.VALIDATION_FAILED,
                "活动必须携带起止时间");
        require(command.endsAt().isAfter(command.startsAt()), ErrorCode.VALIDATION_FAILED,
                "活动结束时间必须晚于开始时间");
        require(command.signupDeadlineAt() == null || !command.signupDeadlineAt().isAfter(command.endsAt()),
                ErrorCode.VALIDATION_FAILED, "报名截止不能晚于活动结束");
        // 以下三格必须在构造 Money/Activity 之前判：聚合与 Money 的构造期不变量抛的是
        // IllegalArgumentException（500），而这里的取值全部来自请求体——非法取值是 400 的请求错误，
        // 不能让它冒成服务端故障
        require(command.capacity() == null || (command.capacity() >= 0 && command.capacity() <= 100_000),
                ErrorCode.VALIDATION_FAILED, "capacity 必须落在 0~100000: " + command.capacity());
        require(command.ticketAmountMinor() == null || command.ticketAmountMinor() >= 0,
                ErrorCode.VALIDATION_FAILED, "票价不得为负: " + command.ticketAmountMinor());
        require(command.currency() == null || command.currency().isBlank()
                        || command.currency().matches("[A-Z]{3}"),
                ErrorCode.VALIDATION_FAILED, "币种必须是 ISO-4217 三字母大写代码: " + command.currency());
        if (command.coverMediaId() != null) {
            // 写入门禁：别校媒体/未过审/已进回收的封面一律当场拒绝，不能落进 activity 行
            media.requireAdminApprovedMedia(tenant, command.coverMediaId());
        }
        Instant now = time.now();
        require(command.startsAt().isAfter(now), ErrorCode.VALIDATION_FAILED,
                "活动开始时间必须在未来：已开始的活动不能再开放报名");
        Money fee = Money.ofMinor(command.ticketAmountMinor() == null ? 0L : command.ticketAmountMinor(),
                command.currency() == null || command.currency().isBlank() ? "CNY" : command.currency());
        Activity activity = Activity.create(PublicId.random(), tenant.tenantId(), command.title().trim(),
                command.description() == null || command.description().isBlank() ? null
                        : command.description().trim(),
                command.location(), command.capacity() == null ? 0 : command.capacity(), 0, fee,
                command.startsAt(), command.endsAt(), command.signupDeadlineAt(), now, command.coverMediaId());
        if (!activities.insert(activity)) {
            throw ErrorCode.CONFLICT.of("活动写入失败，请重试");
        }
        audit(AdminAuditService.SensitiveAction.ACTIVITY_CREATE, "activity", tenant, activity.id(), null,
                "title=" + activity.title() + " state=" + activity.state()
                        + " capacity=" + activity.capacity() + " fee=" + activity.fee().minor()
                        + " cover=" + activity.coverMediaId(), null);
        return activity;
    }

    /**
     * 编辑活动文案（契约 {@code PUT /api/v2/admin/activities/{activityId}}，V158）。
     *
     * <p>错别字、补充说明、把地点写清楚——这些不改变用户已经据此报名的承诺条件，因此随时可改；
     * 时间/容量/票价不在编辑语义内（单方面变更已成立的报名关系需要变更通知与退款链路，本迭代没有）。
     * 版本乐观锁，并发编辑 409；改动落 {@code operation_audit}（ACTIVITY_UPDATE）。
     */
    public Activity updateCopy(ActiveTenant tenant, PublicId id, UpdateActivityCopy command) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(command, "command");
        requireAdmin(tenant, "编辑活动");
        Activity current = byId(tenant, id);
        require(!Activity.STATE_SETTLED.equals(current.state()), ErrorCode.CONFLICT,
                "活动已结算，文案与封面已封账，不能再编辑");
        require(command.title() != null && !command.title().isBlank(), ErrorCode.VALIDATION_FAILED, "活动标题缺失");
        require(command.title().trim().length() <= Activity.MAX_TITLE_CHARS, ErrorCode.VALIDATION_FAILED,
                "活动标题超长（契约上限 " + Activity.MAX_TITLE_CHARS + "）");
        require(command.description() == null || command.description().length() <= Activity.MAX_DESCRIPTION_CHARS,
                ErrorCode.VALIDATION_FAILED, "活动正文超长（契约上限 " + Activity.MAX_DESCRIPTION_CHARS + "）");
        require(command.location() == null || command.location().length() <= Activity.MAX_LOCATION_CHARS,
                ErrorCode.VALIDATION_FAILED, "活动地点超长（契约上限 " + Activity.MAX_LOCATION_CHARS + "）");
        if (command.coverMediaId() != null) {
            media.requireAdminApprovedMedia(tenant, command.coverMediaId());
        }
        String description = command.description() == null || command.description().isBlank()
                ? null : command.description().trim();
        Activity next = current.withCopy(command.title().trim(), description, command.location(),
                command.coverMediaId());
        if (!activities.updateCopy(next, current.version())) {
            throw ErrorCode.CONFLICT.of("活动已被他人修改，请刷新后重试");
        }
        audit(AdminAuditService.SensitiveAction.ACTIVITY_UPDATE, "activity", tenant, next.id(),
                "title=" + current.title() + " location=" + current.location()
                        + " desc=" + current.description() + " cover=" + current.coverMediaId(),
                "title=" + next.title() + " location=" + next.location() + " desc=" + next.description()
                        + " cover=" + next.coverMediaId(), null);
        return next.withVersion(current.version() + 1);
    }

    /**
     * 管理端取消活动（V159）：开场前把 OPEN/FULL 落到 CANCELLED。
     *
     * <p>取消不是"把状态改掉就算完"——同一事务里还要把该活动所有有效报名落 CANCELLED、释放座位、
     * 对已支付报名登记原路退款（见 {@link ActivitySignupApplicationService#cancelAllForActivity}）；
     * 只改活动状态会把"活动取消了但名单还显示报名成功、钱还在平台"留在库里。
     *
     * <p>幂等：已是 CANCELLED 直接返回现状，不报错（重试/双击不该把管理员卡住）。
     */
    public Activity cancel(ActiveTenant tenant, PublicId id) {
        Objects.requireNonNull(tenant, "tenant");
        requireAdmin(tenant, "取消活动");
        Activity current = byId(tenant, id);
        if (Activity.STATE_CANCELLED.equals(current.state())) {
            return current;
        }
        require(Activity.STATE_OPEN.equals(current.state()) || Activity.STATE_FULL.equals(current.state()),
                ErrorCode.CONFLICT, "只有报名中/已满员的活动可以取消，当前 state=" + current.state());
        require(time.now().isBefore(current.startsAt()), ErrorCode.CONFLICT,
                "活动已开始，不能再取消（开场时刻 " + current.startsAt() + " 之后名单与服务已进入履约）");
        Activity next = current.cancelled();
        if (!activities.updateState(next, current.version())) {
            throw ErrorCode.CONFLICT.of("活动已被他人修改，请刷新后重试");
        }
        audit(AdminAuditService.SensitiveAction.ACTIVITY_CANCEL, "activity", tenant, next.id(),
                "state=" + current.state() + " signedUp=" + current.signedUpCount(),
                "state=" + next.state() + "（报名与退款由 ActivitySignupApplicationService 在同一事务处理）", null);
        return next.withVersion(current.version() + 1);
    }

    /** 详情：跨租户 id 一律 404——不泄露别的学校有这个活动。 */
    public Activity byId(ActiveTenant tenant, PublicId id) {
        Activity activity = activities.findById(id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + id));
        tenant.requireSameTenant(activity.tenantId());
        if (actionDecisions != null) actionDecisions.require(tenant, activity.id(), null,
                com.feige.v2.contracts.access.BusinessAction.CAMPUS_ACTIVITY_READ);
        return activity;
    }

    /**
     * 用户侧活动列表（契约 {@code GET /api/v2/activities}）：租户内的可见状态集合
     * （OPEN/FULL/CLOSED/SETTLED），DRAFT/CANCELLED 永远不出现在客户端。
     * schoolId 取服务端签发的租户，请求参数里没有它的位置。
     */
    public CursorPage<Activity> visibleActivities(long tenantId, PublicId cursor, int limit) {
        require(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "租户缺失");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        return activities.listVisible(tenantId, cursor, limit);
    }

    /** 带操作者上下文的用户侧读入口，供学校动作决定覆盖所有读取调用者。 */
    public CursorPage<Activity> visibleActivities(ActiveTenant actor, PublicId cursor, int limit) {
        Objects.requireNonNull(actor, "actor");
        if (actionDecisions != null) actionDecisions.require(actor, null, null,
                com.feige.v2.contracts.access.BusinessAction.CAMPUS_ACTIVITY_READ);
        return visibleActivities(actor.tenantId(), cursor, limit);
    }

    private static void requireAdmin(ActiveTenant tenant, String action) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("执行 " + action + " 需要管理员角色");
        }
    }

    private void audit(AdminAuditService.SensitiveAction action, String targetType, ActiveTenant tenant,
                       PublicId targetId, String before, String after, String reason) {
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), action.actionCode(), targetType, targetId, before, after, reason,
                null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }
}
