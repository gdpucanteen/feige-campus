package com.feige.v2.platform.push;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AdminPushTargetGateway;
import com.feige.v2.platform.port.AdminPushTaskRepository;

/**
 * 运营推送应用服务（管理后台"消息推送"页）：创建推送（含预览）、历史列表。
 *
 * <p>创建即落 PENDING 任务行，实际分发由 {@link AdminPushTaskWorker} 异步完成——
 * 全校可能上万收件人，HTTP 请求绝不等逐人投递。预览（dryRun）只估算目标数、不落库。
 *
 * <p>范围裁决全部来自服务端 {@link ActiveTenant}：
 * <ul>
 *   <li>校级管理员的任何目标类型都被收窄到本校（SCHOOLS 提交他校即 403）；</li>
 *   <li>平台管理员的 ALL = 跨校全部；SCHOOLS 逐校过 viewScope。</li>
 * </ul>
 */
public final class AdminPushApplicationService {

    private final AdminPushTaskRepository tasks;
    private final AdminPushTargetGateway targets;
    private final TimeProvider time;

    public AdminPushApplicationService(AdminPushTaskRepository tasks,
                                       AdminPushTargetGateway targets,
                                       TimeProvider time) {
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.targets = Objects.requireNonNull(targets, "targets");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 创建/预览推送。dryRun=true 只估算目标数，不落库。 */
    public View create(ActiveTenant actor, CreateRequest request, boolean dryRun) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(request, "request");
        String title = request.title() == null ? "" : request.title().trim();
        String body = request.body() == null ? "" : request.body().trim();
        if (title.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("推送标题不能为空");
        }
        if (title.length() > AdminPushTask.MAX_TITLE_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("推送标题不能超过 "
                    + AdminPushTask.MAX_TITLE_LENGTH + " 字符");
        }
        if (body.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("推送正文不能为空");
        }
        if (body.length() > AdminPushTask.MAX_BODY_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("推送正文不能超过 "
                    + AdminPushTask.MAX_BODY_LENGTH + " 字符");
        }
        String targetType = normalizeTargetType(request.targetType());
        AdminPushTargetGateway.Filter filter = resolveFilter(actor, targetType, request.schoolIds(),
                request.tiers());
        String scopeJson = scopeJson(targetType, filter);
        long estimated = targets.estimate(filter);

        if (dryRun) {
            return View.preview(title, body, targetType, scopeJson, estimated);
        }
        Instant now = time.now();
        AdminPushTask task = new AdminPushTask(PublicId.random(),
                actor.isPlatformAdmin() ? null : actor.tenantId(),
                actor.actorId(), title, body, targetType, scopeJson,
                AdminPushTask.STATE_PENDING, null, estimated, 0, 0, 0, null, null, null,
                null, null, now);
        if (!tasks.insert(task)) {
            throw ErrorCode.INTERNAL_ERROR.of("推送任务落库失败");
        }
        return View.from(task);
    }

    /** 历史推送列表：校级管理员只看本校，平台管理员看全部（创建时间倒序）。 */
    public List<View> list(ActiveTenant actor, int limit) {
        int cap = Math.max(1, Math.min(limit, 100));
        Long tenantScope = actor.isPlatformAdmin() ? null : actor.tenantId();
        return tasks.listRecent(tenantScope, cap).stream().map(View::from).toList();
    }

    /** 单任务详情（送达统计）：跨校任务只有平台管理员可取。 */
    public View get(ActiveTenant actor, PublicId taskId) {
        AdminPushTask task = tasks.findById(taskId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("推送任务不存在: " + taskId));
        if (task.tenantId() != null && !actor.viewScopeAllowed(task.tenantId())) {
            throw ErrorCode.TENANT_MISMATCH.of("推送任务不属于当前学校");
        }
        return View.from(task);
    }

    // ---------------------------------------------------------------- 内部

    private static String normalizeTargetType(String raw) {
        if (raw == null || raw.isBlank()) {
            return AdminPushTask.TYPE_ALL;
        }
        String type = raw.trim().toUpperCase();
        return switch (type) {
            case AdminPushTask.TYPE_ALL, AdminPushTask.TYPE_SCHOOLS, AdminPushTask.TYPE_TIER -> type;
            default -> throw ErrorCode.VALIDATION_FAILED.of("未知目标范围类型: " + raw
                    + "（ALL/SCHOOLS/TIER）");
        };
    }

    private AdminPushTargetGateway.Filter resolveFilter(ActiveTenant actor, String targetType,
                                                       Set<Long> rawSchoolIds, Set<String> rawTiers) {
        if (AdminPushTask.TYPE_ALL.equals(targetType)) {
            // 校级管理员的"全部"=本校全部；平台管理员不限学校
            return new AdminPushTargetGateway.Filter(targetType,
                    actor.isPlatformAdmin() ? null : actor.tenantId(), Set.of(), Set.of());
        }
        if (AdminPushTask.TYPE_SCHOOLS.equals(targetType)) {
            Set<Long> schoolIds = rawSchoolIds == null ? Set.of() : new LinkedHashSet<>(rawSchoolIds);
            if (schoolIds.isEmpty()) {
                throw ErrorCode.VALIDATION_FAILED.of("按校区推送必须选择至少一个学校");
            }
            if (!actor.isPlatformAdmin()) {
                // 校级管理员不允许选校区：一律收窄到本校
                if (schoolIds.size() > 1 || !schoolIds.contains(actor.tenantId())) {
                    throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能向本校推送");
                }
                return new AdminPushTargetGateway.Filter(targetType, actor.tenantId(), Set.of(), Set.of());
            }
            for (long schoolId : schoolIds) {
                if (!actor.viewScopeAllowed(schoolId)) {
                    throw ErrorCode.TENANT_MISMATCH.of("学校 " + schoolId + " 不在当前管理员可视范围内");
                }
            }
            return new AdminPushTargetGateway.Filter(targetType, null, schoolIds, Set.of());
        }
        // TIER：活跃度分层。校级管理员同样收窄到本校。
        Set<String> tiers = rawTiers == null ? Set.of() : new LinkedHashSet<>(rawTiers);
        if (tiers.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("按用户分层推送必须选择至少一个分层");
        }
        for (String tier : tiers) {
            if (!AdminPushTargetGateway.TIERS.contains(tier)) {
                throw ErrorCode.VALIDATION_FAILED.of("未知用户分层: " + tier
                        + "（NEW/ACTIVE/LOYAL）");
            }
        }
        return new AdminPushTargetGateway.Filter(targetType,
                actor.isPlatformAdmin() ? null : actor.tenantId(), Set.of(), tiers);
    }

    private static String scopeJson(String targetType, AdminPushTargetGateway.Filter filter) {
        if (AdminPushTask.TYPE_SCHOOLS.equals(targetType)) {
            return "{\"schoolIds\":[" + filter.schoolIds().stream().map(String::valueOf)
                    .reduce((a, b) -> a + "," + b).orElse("") + "]}";
        }
        if (AdminPushTask.TYPE_TIER.equals(targetType)) {
            StringBuilder sb = new StringBuilder("{\"tiers\":[");
            boolean first = true;
            for (String tier : filter.tiers()) {
                if (!first) {
                    sb.append(',');
                }
                sb.append('"').append(tier).append('"');
                first = false;
            }
            return sb.append("]}").toString();
        }
        return "{}";
    }

    /** 创建请求体（web 层 record 的直接投影）。 */
    public record CreateRequest(String title, String body, String targetType,
                                Set<Long> schoolIds, Set<String> tiers) {
        public CreateRequest {
            schoolIds = schoolIds == null ? java.util.Set.of() : java.util.Set.copyOf(schoolIds);
            tiers = tiers == null ? java.util.Set.of() : java.util.Set.copyOf(tiers);
        }
    }

    /**
     * 推送任务视图（创建回执 / 历史行 / 详情统计共用）。
     * dryRun 预览行没有 id（不落库）。
     */
    public record View(
            PublicId id,
            Long tenantId,
            boolean dryRun,
            String title,
            String body,
            String targetType,
            String targetScope,
            String state,
            long totalTargets,
            long deliveredCount,
            long skippedCount,
            long failedCount,
            String failureReason,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt) {

        public static View preview(String title, String body, String targetType,
                                   String targetScope, long estimated) {
            return new View(null, null, true, title, body, targetType, targetScope,
                    "PREVIEW", estimated, 0, 0, 0, null, null, null, null);
        }

        public static View from(AdminPushTask task) {
            return new View(task.id(), task.tenantId(), false, task.title(), task.body(),
                    task.targetType(), task.targetScopeJson(), task.state(),
                    task.totalTargets(), task.deliveredCount(), task.skippedCount(), task.failedCount(),
                    task.failureReason(), task.createdAt(), task.startedAt(), task.finishedAt());
        }
    }
}
