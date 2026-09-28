package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.money.Money;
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
 * <p>契约请求体的 {@code location} 与 {@code coverMediaId} 在 activity 表上没有列：
 * 非空值在这里响亮拒绝（400），不静默吞。
 */
public class ActivityApplicationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final ActivityRepository activities;
    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public ActivityApplicationService(ActivityRepository activities, OperationAuditGateway audit,
                                      TimeProvider time) {
        this.activities = Objects.requireNonNull(activities, "activities");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 建单命令：字段与契约 {@code ActivityCreateRequest} 一一对应。 */
    public record CreateActivity(String title, String description, String location, Integer capacity,
                                 Long ticketAmountMinor, String currency, Instant startsAt, Instant endsAt,
                                 Instant signupDeadlineAt, PublicId coverMediaId) {
    }

    public Activity create(ActiveTenant tenant, CreateActivity command) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(command, "command");
        requireAdmin(tenant, "创建活动");
        require(command.title() != null && !command.title().isBlank(), ErrorCode.VALIDATION_FAILED, "活动标题缺失");
        require(command.title().trim().length() <= 120, ErrorCode.VALIDATION_FAILED, "活动标题超长（契约上限 120）");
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
        if (command.location() != null && !command.location().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "activity 表没有 location 列：契约该字段当前没有落点，请先登记迁移再传");
        }
        if (command.coverMediaId() != null) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "activity 表没有封面列：契约 coverMediaId 当前没有落点，请先登记迁移再传");
        }
        Instant now = time.now();
        require(command.startsAt().isAfter(now), ErrorCode.VALIDATION_FAILED,
                "活动开始时间必须在未来：已开始的活动不能再开放报名");
        Money fee = Money.ofMinor(command.ticketAmountMinor() == null ? 0L : command.ticketAmountMinor(),
                command.currency() == null || command.currency().isBlank() ? "CNY" : command.currency());
        Activity activity = Activity.create(PublicId.random(), tenant.tenantId(), command.title().trim(),
                command.description() == null || command.description().isBlank() ? null
                        : command.description().trim(),
                command.capacity() == null ? 0 : command.capacity(), 0, fee,
                command.startsAt(), command.endsAt(), command.signupDeadlineAt(), now);
        if (!activities.insert(activity)) {
            throw ErrorCode.CONFLICT.of("活动写入失败，请重试");
        }
        audit(AdminAuditService.SensitiveAction.ACTIVITY_CREATE, "activity", tenant, activity.id(), null,
                "title=" + activity.title() + " state=" + activity.state()
                        + " capacity=" + activity.capacity() + " fee=" + activity.fee().minor(), null);
        return activity;
    }

    /** 详情：跨租户 id 一律 404——不泄露别的学校有这个活动。 */
    public Activity byId(ActiveTenant tenant, PublicId id) {
        Activity activity = activities.findById(id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + id));
        tenant.requireSameTenant(activity.tenantId());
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
