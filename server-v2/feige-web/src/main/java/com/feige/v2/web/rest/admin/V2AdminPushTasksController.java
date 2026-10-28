package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.push.AdminPushApplicationService;
import com.feige.v2.platform.push.AdminPushTask;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运营推送（管理后台"消息推送"页，V126）。
 *
 * <p>新建推送：内容（标题+正文）+ 目标范围（ALL/SCHOOLS/TIER），dryRun 只预览估算不落库；
 * 创建即落 PENDING 任务行，异步 worker 逐收件人分发。
 *
 * <p>送达统计如实三列：delivered=站内信事实已落库（必达出口）；skipped=用户退订/当日超频/
 * 幂等重复；failed=异常未落库。订阅/服务号是 best-effort 投影，不计失败。
 *
 * <p>权限走粗闸 {@link V2AdminRequests#administrator}（管理角色即可）；范围裁决在
 * {@link AdminPushApplicationService}：校级管理员只能推本校，平台管理员可跨校。
 */
@RestController
@RequestMapping("/api/v2/admin/push-tasks")
public class V2AdminPushTasksController {

    private final AdminPushApplicationService pushes;

    public V2AdminPushTasksController(AdminPushApplicationService pushes) {
        this.pushes = Objects.requireNonNull(pushes, "pushes");
    }

    /** 新建推送（dryRun=true 只预览：返回目标估算数，不落库、不发送）。 */
    @PostMapping
    public PushTaskRow create(@RequestBody @Valid CreateRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        AdminPushApplicationService.View view = pushes.create(actor,
                new AdminPushApplicationService.CreateRequest(body.title(), body.body(), body.targetType(),
                        body.schoolIds() == null ? Set.of() : new LinkedHashSet<>(body.schoolIds()),
                        body.tiers() == null ? Set.of() : new LinkedHashSet<>(body.tiers())),
                Boolean.TRUE.equals(body.dryRun()));
        return PushTaskRow.of(view);
    }

    /** 历史推送列表（创建时间倒序，含送达统计三列）。 */
    @GetMapping
    public PushTaskList list(HttpServletRequest request,
                             @RequestParam(name = "limit", required = false) Integer limit) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        List<PushTaskRow> items = pushes.list(actor, limit == null ? 20 : limit).stream()
                .map(PushTaskRow::of).toList();
        return new PushTaskList(items, items.size());
    }

    /** 单任务详情（送达统计）。 */
    @GetMapping("/{id}")
    public PushTaskRow detail(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        PublicId taskId = parseTaskId(id);
        return PushTaskRow.of(pushes.get(actor, taskId));
    }

    private static PublicId parseTaskId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (RuntimeException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("推送任务 id 非法: " + raw);
        }
    }

    /**
     * 契约 {@code AdminPushTaskView} 行：分量集即契约属性集（H 段出参闸按分量名反查）。
     *
     * <p>两枚枚举格（targetType / pushState）必须走 {@link AdminStateVocabulary#requireEmitted}
     * 发射——值域闸登记在册而出口没有调用点，H 段按"闸门是空的"驳回。pushState 命名与二手商品行
     * {id,title,state,createdAt} 形状消歧。tenantId 一律十进制字符串（契约 TenantId 口径）。
     */
    public record PushTaskRow(
            String id,
            String tenantId,
            boolean dryRun,
            String title,
            String body,
            String targetType,
            String targetScope,
            String pushState,
            long totalTargets,
            long deliveredCount,
            long skippedCount,
            long failedCount,
            String failureReason,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt) {

        static PushTaskRow of(AdminPushApplicationService.View view) {
            return new PushTaskRow(
                    view.id() == null ? null : view.id().value(),
                    view.tenantId() == null ? null : String.valueOf(view.tenantId()),
                    view.dryRun(),
                    view.title(),
                    view.body(),
                    AdminStateVocabulary.requireEmitted("AdminPushTaskView.targetType", view.targetType()),
                    view.targetScope(),
                    AdminStateVocabulary.requireEmitted("AdminPushTaskView.pushState", view.state()),
                    view.totalTargets(),
                    view.deliveredCount(),
                    view.skippedCount(),
                    view.failedCount(),
                    view.failureReason(),
                    view.createdAt(),
                    view.startedAt(),
                    view.finishedAt());
        }
    }

    /** 契约 {@code AdminPushTaskListResponse} 行：items + count。 */
    public record PushTaskList(List<PushTaskRow> items, int count) {
    }

    /** 写请求体：长度限制与服务端常量一致（标题 120 / 正文 2000）。 */
    public record CreateRequest(
            @Size(max = AdminPushTask.MAX_TITLE_LENGTH) String title,
            @Size(max = AdminPushTask.MAX_BODY_LENGTH) String body,
            String targetType,
            Set<Long> schoolIds,
            Set<String> tiers,
            Boolean dryRun) {
    }
}
