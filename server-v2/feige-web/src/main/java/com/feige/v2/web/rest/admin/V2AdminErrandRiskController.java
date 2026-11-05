package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 风控/救援子域（R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载风险与救援处置端点：分层 SLA 救援任务、风险误判申诉、待确认期/售后期争议裁决、
 * 风险等级登记、骑手违约回退。URL、HTTP method、权限路由、审计动作码、请求/响应契约与异常码
 * 全部与拆分前一致；事务边界仍在应用服务用例内，交付层只透传筛选值并拒绝词表外取值。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandRiskController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ErrandApplicationService errands;
    private final com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks;
    private final AdminAuditService adminAudit;
    /** P1-03/04：两个真实出资金的跑腿动作（争议裁决/违约回退）经审批中心校验并消费审批单。 */
    private final com.feige.v2.platform.operation.ApprovalApplicationService approvals;

    public V2AdminErrandRiskController(ErrandApplicationService errands,
                                       com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks,
                                       AdminAuditService adminAudit,
                                       com.feige.v2.platform.operation.ApprovalApplicationService approvals) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.slaTasks = Objects.requireNonNull(slaTasks, "slaTasks");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
    }

    /** 资金类跑腿动作的审批要求：动作码与 SensitiveAction 同源，目标固定为订单表，金额由领域派生（不预填）。 */
    private static com.feige.v2.platform.operation.ApprovalApplicationService.ApprovalRequirement
            orderApproval(String action, PublicId orderId) {
        return new com.feige.v2.platform.operation.ApprovalApplicationService.ApprovalRequirement(
                action, "errand_order", orderId, null, null);
    }

    // ------------------------------------------------------------------ 分层 SLA 救援任务（6.2）

    /**
     * 建救援任务：同单同类型幂等——重复告警原样返回既有 OPEN 任务（deduped=true），
     * 不覆盖别人刚升上去的层级/截止/处理人。
     */
    @PostMapping("/orders/{id}/sla-tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminErrandSlaTaskRow createErrandSlaTask(@PathVariable String id,
                                                     @RequestBody @Valid ErrandSlaTaskCreateRequest body,
                                                     jakarta.servlet.http.HttpServletResponse response,
                                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        var opened = slaTasks.openTask(admin.tenantId(), requireId(id),
                requireEnumValue("kind", body.kind(), com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.class),
                requireEnumValue("layer", body.layer(), com.feige.v2.commerce.domain.errand.ErrandSlaLayer.class),
                body.dueAt(), body.owner(), admin.actorId());
        // 幂等判定走响应头：响应体与列表行逐字同形（无派生形状 → 无歧义/漂移面）。
        response.setHeader("X-Errand-Task-Deduped", String.valueOf(opened.deduped()));
        var task = opened.task();
        return new AdminErrandSlaTaskRow(task.id().uuid(), task.orderId().uuid(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.kind", task.kind().name(), task.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.layer", task.layer().name(), task.id()),
                task.owner() == null ? null : task.owner().uuid(), task.dueAt(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.status", task.status().name(),
                        task.id()),
                task.result(), task.createdBy().uuid(), task.createdAt(), task.updatedAt(), task.rowVersion());
    }

    /** 救援队列翻页：status?/layer?/kind? 三把词表锁，按 due_at 升序 NULL 最后。 */
    @GetMapping("/sla-tasks")
    public ErrandSlaTaskPage listErrandSlaTasks(@RequestParam(required = false) String status,
                                                     @RequestParam(required = false) String layer,
                                                     @RequestParam(required = false) String kind,
                                                     @RequestParam(required = false) String cursor,
                                                     @RequestParam(defaultValue = "20") int limit,
                                                     HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        CursorPage<com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow> page =
                slaTasks.list(actor.tenantId(),
                        optionalEnum("status", status,
                                com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus.class),
                        optionalEnum("layer", layer,
                                com.feige.v2.commerce.domain.errand.ErrandSlaLayer.class),
                        optionalEnum("kind", kind,
                                com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.class),
                        requireSlaCursor(cursor), limit);
        return new ErrandSlaTaskPage(page.items().stream().map(V2AdminErrandRiskController::slaRowOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 关单：OPEN→DONE + 处置结论；结论即审计理由，SLA_TASK_CLOSE 一行审计。 */
    @PostMapping("/sla-tasks/{id}/close")
    public AdminActionReceipt closeErrandSlaTask(@PathVariable String id,
                                                       @RequestBody @Valid ErrandSlaTaskCloseRequest body,
                                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId taskId = requireId(id);
        var closed = slaTasks.close(admin.tenantId(), taskId, body.result(), admin.actorId());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.SLA_TASK_CLOSE,
                "errand_sla_task", taskId, body.result(), null,
                "order=" + closed.orderId().value() + " kind=" + closed.kind() + " layer=" + closed.layer(),
                "status=DONE", V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(taskId.value(), "SLA_TASK_CLOSE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", taskId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()), "SLA 任务已关闭，处置结论已入审计",
                entry.occurredAt());
    }

    // ------------------------------------------------------------------ 风险误判申诉（6.4）

    /** 提交申诉：一单一申诉；同单已有申诉行（含已裁决）→ 409。 */
    @PostMapping("/orders/{id}/risk-appeals")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminErrandRiskAppealRow fileErrandRiskAppeal(@PathVariable String id,
                                                     @RequestBody @Valid ErrandRiskAppealFileRequest body,
                                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        return appealRowOf(slaTasks.fileAppeal(admin.tenantId(), requireId(id), admin.actorId(),
                body.reason()));
    }

    /** 申诉台账：status? 词表收窄（缺省全部），提交时间升序。 */
    @GetMapping("/risk-appeals")
    public ErrandRiskAppealListResponse listErrandRiskAppeals(
            @RequestParam(required = false) String status, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        return new ErrandRiskAppealListResponse(slaTasks.listAppeals(actor.tenantId(),
                optionalEnum("status", status,
                        com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus.class))
                .stream().map(V2AdminErrandRiskController::appealRowOf).toList());
    }

    /** 裁决：UPHELD=维持高风险 / OVERTURNED=误判翻案；结论即审计理由，并发裁决单胜。 */
    @PostMapping("/risk-appeals/{id}/resolve")
    public AdminActionReceipt resolveErrandRiskAppeal(@PathVariable String id,
                                                        @RequestBody @Valid ErrandRiskAppealResolveRequest body,
                                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId appealId = requireId(id);
        var resolved = slaTasks.resolveAppeal(admin.tenantId(), appealId, body.uphold(), body.resolution(),
                admin.actorId());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.RISK_APPEAL_RESOLVE,
                "errand_risk_appeal", appealId, body.resolution(), null,
                "order=" + resolved.orderId().value(),
                "status=" + resolved.status(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(appealId.value(), "RISK_APPEAL_RESOLVE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", appealId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                body.uphold() ? "维持高风险判定" : "误判翻案，结论已记录", entry.occurredAt());
    }

    // ------------------------------------------------------------------ 争议裁决 / 风险标记 / 违约回退（P0-2）

    /**
     * 裁决**待确认期异议**：{@code upholdUser=true} 支持用户（订单终止为已取消并派生全额退款），
     * {@code false} 维持原判（继续自动完结）。并发裁决由服务端 CAS 单胜，败方 409。
     * 理由 + 审批引用 + 审计强制。
     *
     * <p>这是争议资金死结的裁决侧入口：此前只有 C 端 {@code openErrandDispute} 的发起侧，
     * 应用层 {@code resolveDispute} 实现完整却零 HTTP 入口（见审查报告 P0-2）；
     * 支持用户不退款（钱流向骑手）的 ER-1 缺口已在此收口。
     */
    @PostMapping("/orders/{id}/dispute/resolve")
    public AdminActionReceipt resolveErrandDispute(@PathVariable String id,
                                                   @RequestBody @Valid ErrandDisputeResolveRequest body,
                                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        // P1-04：审批单必须真实存在、已复核、动作/目标匹配且未被使用；执行与消费同事务。
        return approvals.execute(admin, body.approvalId(), orderApproval("ERRAND_DISPUTE_RESOLVE", orderId), () -> {
            errands.resolveDispute(new ErrandApplicationService.ResolveDispute(admin.tenantId(), orderId,
                    body.upholdUser(), body.resolutionNote(), approvalRef, body.reason(),
                    TraceIdFilter.of(request)), admin);
            var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_DISPUTE_RESOLVE,
                    "errand_order", orderId, body.reason(), approvalRef, null,
                    "kind=AWAITING_CONFIRMATION upholdUser=" + body.upholdUser(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new AdminActionReceipt(orderId.value(), "ERRAND_DISPUTE_RESOLVE",
                    AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                    entry.id().value(), V2Wire.tenant(admin.tenantId()),
                    body.upholdUser() ? "已支持用户，订单终止并派生全额退款" : "已维持原判，订单继续自动完结",
                    entry.occurredAt());
        });
    }

    /**
     * 裁决**售后期争议**：还原到原完成态，完成方式不可改写。与待确认期裁决同一形状，
     * 只是落在另一条明细行（{@code kind=POST_SALE}）。
     */
    @PostMapping("/orders/{id}/post-completion-dispute/resolve")
    public AdminActionReceipt resolveErrandPostCompletionDispute(
            @PathVariable String id, @RequestBody @Valid ErrandDisputeResolveRequest body,
            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        return approvals.execute(admin, body.approvalId(), orderApproval("ERRAND_DISPUTE_RESOLVE", orderId), () -> {
            errands.resolvePostCompletionDispute(new ErrandApplicationService.ResolveDispute(admin.tenantId(),
                    orderId, body.upholdUser(), body.resolutionNote(), approvalRef, body.reason(),
                    TraceIdFilter.of(request)), admin);
            var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_DISPUTE_RESOLVE,
                    "errand_order", orderId, body.reason(), approvalRef, null,
                    "kind=POST_SALE upholdUser=" + body.upholdUser(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new AdminActionReceipt(orderId.value(), "ERRAND_DISPUTE_RESOLVE",
                    AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                    entry.id().value(), V2Wire.tenant(admin.tenantId()),
                    body.upholdUser() ? "已支持用户，派生全额退款" : "已维持原判", entry.occurredAt());
        });
    }

    /**
     * 登记风险等级：中高风险直接阻断自动完结（{@code blocksAutoCompletion} 单一真源）。
     * 这也是申诉"翻案后解除风险"的唯一通道——翻案本身不改写风险等级（见报告 §886）。
     */
    @PostMapping("/orders/{id}/risk")
    public AdminActionReceipt markErrandRisk(@PathVariable String id,
                                             @RequestBody @Valid ErrandRiskMarkRequest body,
                                             HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        // D2：风险标记是非资金动作，不再要求审批引用；权限 + 理由 + 审计即可，approvalId 仅作可选备注。
        String approvalRef = body.approvalId() == null ? null : body.approvalId().value();
        ErrandRiskLevel risk = requireEnumValue("risk", body.risk(), ErrandRiskLevel.class);
        errands.markRisk(new ErrandApplicationService.MarkRisk(admin.tenantId(), orderId, risk, approvalRef,
                body.reason(), TraceIdFilter.of(request)), admin);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RISK_MARK,
                "errand_order", orderId, body.reason(), approvalRef, null, "risk=" + risk,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminActionReceipt(orderId.value(), "ERRAND_RISK_MARK",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                entry.id().value(), V2Wire.tenant(admin.tenantId()),
                risk.blocksAutoCompletion() ? "风险等级已登记（中高风险将阻断自动完结）" : "风险等级已登记",
                entry.occurredAt());
    }

    /**
     * 骑手违约回退：订单过期、用户全额退款、对骑手投递 {@code RIDER_DEBIT} 扣款命令。
     * 罚金由履约策略派生（不信任调用方传数）。资金动作最重，审批引用 + 审计强制。
     */
    @PostMapping("/orders/{id}/rider-default")
    public AdminActionReceipt declareErrandRiderDefault(
            @PathVariable String id, @RequestBody @Valid ErrandRiderDefaultRequest body,
            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        PublicId orderId = requireId(id);
        String approvalRef = requireApprovalRef(body.approvalId());
        return approvals.execute(admin, body.approvalId(), orderApproval("ERRAND_RIDER_DEFAULT", orderId), () -> {
            errands.declareRiderDefault(new ErrandApplicationService.DeclareRiderDefault(admin.tenantId(), orderId,
                    approvalRef, body.reason(), TraceIdFilter.of(request)), admin);
            var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_RIDER_DEFAULT,
                    "errand_order", orderId, body.reason(), approvalRef, null, "action=RIDER_DEFAULT",
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new AdminActionReceipt(orderId.value(), "ERRAND_RIDER_DEFAULT",
                    AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", orderId),
                    entry.id().value(), V2Wire.tenant(admin.tenantId()),
                    "骑手违约已判定，退款与扣款命令已投递", entry.occurredAt());
        });
    }

    // ------------------------------------------------------------------ 6.2/6.4 契约形状（请求）
    /** 契约 {@code ErrandSlaTaskCreateRequest}。 */
    public record ErrandSlaTaskCreateRequest(@NotBlank @Size(max = 32) String kind,
                                             @NotBlank @Size(max = 16) String layer,
                                             Instant dueAt, PublicId owner) {
    }

    /** 契约 {@code ErrandSlaTaskCloseRequest}。 */
    public record ErrandSlaTaskCloseRequest(@NotBlank @Size(min = 2, max = 500) String result) {
    }

    /** 契约 {@code ErrandRiskAppealFileRequest}。 */
    public record ErrandRiskAppealFileRequest(@NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandRiskAppealResolveRequest}。 */
    public record ErrandRiskAppealResolveRequest(@NotNull Boolean uphold,
                                                 @NotBlank @Size(min = 2, max = 500) String resolution) {
    }

    /** 契约 {@code ErrandDisputeResolveRequest}：待确认期 / 售后期裁决共用一形。 */
    public record ErrandDisputeResolveRequest(@NotNull Boolean upholdUser,
                                              @NotBlank @Size(min = 2, max = 500) String resolutionNote,
                                              PublicId approvalId,
                                              @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandRiskMarkRequest}：risk 取 {@code ErrandRiskLevel} 词表（域外 400）。 */
    public record ErrandRiskMarkRequest(@NotBlank String risk, PublicId approvalId,
                                        @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code ErrandRiderDefaultRequest}：罚金由服务端策略派生，不接受调用方传数。 */
    public record ErrandRiderDefaultRequest(PublicId approvalId,
                                            @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    // ------------------------------------------------------------------ 6.2/6.4 契约形状（响应）

    /** 契约 {@code AdminErrandSlaTaskRow}（列表行）。 */
    public record AdminErrandSlaTaskRow(java.util.UUID id, java.util.UUID orderId, String kind, String layer,
                                        java.util.UUID owner, Instant dueAt, String status, String result,
                                        java.util.UUID createdBy, Instant createdAt, Instant updatedAt,
                                        long version) {
    }

    /** 建任务回执 = 列表行全字段 + deduped（幂等判定格）。 */

    /** 契约 {@code AdminErrandSlaTaskPage}（与订单列表同一信封形状）。 */
    public record ErrandSlaTaskPage(List<AdminErrandSlaTaskRow> items, String nextCursor,
                                         boolean hasMore) {
    }

    /** 契约 {@code AdminErrandRiskAppealRow}。 */
    /** 契约 {@code ErrandRiskAppealListResponse}：有界清单信封（≤200，非游标）。 */
    public record ErrandRiskAppealListResponse(java.util.List<AdminErrandRiskAppealRow> items) {
    }

    public record AdminErrandRiskAppealRow(java.util.UUID id, java.util.UUID orderId,
                                       java.util.UUID appealedBy, String reason, String status,
                                       String resolution, java.util.UUID resolvedBy, Instant resolvedAt,
                                       Instant createdAt, Instant updatedAt, long version) {
    }

    /** 契约 {@code AdminErrandActionReceipt}（沿用管理端强操作回执形状）。 */
    public record AdminActionReceipt(String receiptId, String action, String state, String auditLogId,
                                           String tenantId, String message, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 6.2/6.4 映射

    private static AdminErrandSlaTaskRow slaRowOf(
            com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow row) {
        // 出参枚举格过词表闸（必发格域外 500）；闸长在构造实参里（H 段探针口径）。
        return new AdminErrandSlaTaskRow(row.id().uuid(), row.orderId().uuid(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.kind", row.kind().name(), row.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.layer", row.layer().name(), row.id()),
                row.owner() == null ? null : row.owner().uuid(), row.dueAt(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.status", row.status().name(),
                        row.id()),
                row.result(), row.createdBy().uuid(), row.createdAt(), row.updatedAt(), row.rowVersion());
    }



    private static AdminErrandRiskAppealRow appealRowOf(
            com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow row) {
        return new AdminErrandRiskAppealRow(row.id().uuid(), row.orderId().uuid(), row.appealedBy().uuid(),
                row.reason(),
                AdminStateVocabulary.requireEmitted("AdminErrandRiskAppealRow.status", row.status().name(),
                        row.id()),
                row.resolution(), row.resolvedBy() == null ? null : row.resolvedBy().uuid(),
                row.resolvedAt(), row.createdAt(), row.updatedAt(), row.rowVersion());
    }

    // ------------------------------------------------------------------ 6.2/6.4 私有

    /** 必填词表参数：空白与域外都是 400（建任务的两个枚举格没有缺省语义）。 */
    private static <T extends Enum<T>> T requireEnumValue(String name, String raw, Class<T> type) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 必填");
        }
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 取值非法: " + raw);
        }
    }

    /** 可选词表参数：空白按"未筛选"处理，域外 400（与 requireEnum 同口径，返回解析后的枚举）。 */
    private static <T extends Enum<T>> T optionalEnum(String name, String raw, Class<T> type) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 取值非法: " + raw);
        }
    }

    /** SLA 队列游标形状闸：{@code <dueEpochMillis>|<id>} 或 {@code n|<id>}；数值合法性在仓储 keyset 还原处兜。 */
    private static String requireSlaCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int separator = raw.indexOf('|');
        if (separator <= 0 || !PublicId.isValid(raw.substring(separator + 1))) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        return raw;
    }

    // ------------------------------------------------------------------ 共享参数校验
    // 逐字复制自原 V2AdminErrandController：异常码与文案不变（requireIdempotency 的
    // 既有提示文案也照原样保留，避免可观测面的行为变化）。

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String requireApprovalRef(PublicId approvalId) {
        if (approvalId == null) {
            throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                    "重置收货码必须携带审批单 approvalId，二次确认缺位不得执行");
        }
        return approvalId.value();
    }

    private static void requireIdempotency(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("配置写操作必须携带 Idempotency-Key 头");
        }
    }
}
