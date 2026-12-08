package com.feige.v2.web.rest.admin;

import com.feige.v2.commerce.application.ErrandSlaTaskService.Handling;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.kernel.tx.UnitOfWork;
import jakarta.validation.constraints.Positive;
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
    private final ErrandFundsGuard funds;

    private final AdminPermissionService permissions;
    private final UnitOfWork unitOfWork;

    public V2AdminErrandRiskController(ErrandApplicationService errands,
                                       com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks,
                                       AdminAuditService adminAudit,
                                       ErrandFundsGuard funds,
                                       AdminPermissionService permissions, UnitOfWork unitOfWork) {
        this.permissions = permissions;
        this.unitOfWork = unitOfWork;
        this.errands = Objects.requireNonNull(errands, "errands");
        this.slaTasks = Objects.requireNonNull(slaTasks, "slaTasks");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.funds = Objects.requireNonNull(funds, "funds");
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
        errands.adminSummary(admin.tenantId(), requireId(id));
        if (body.owner() != null) requireEligibleOwner(admin, body.owner());
        var opened = errands.openSlaTaskFromAdmin(admin.tenantId(), requireId(id),
                requireEnumValue("kind", body.kind(), com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.class),
                requireEnumValue("layer", body.layer(), com.feige.v2.commerce.domain.errand.ErrandSlaLayer.class),
                body.dueAt(), body.owner(), admin.actorId(), V2Requests.idempotencyKey(request));
        // 幂等判定走响应头：响应体与列表行逐字同形（无派生形状 → 无歧义/漂移面）。
        response.setHeader("X-Errand-Task-Deduped", String.valueOf(opened.deduped()));
        return slaRowOf(opened.task(), fulfillmentText(admin, opened.task().orderId(), request));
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
                        requireSlaCursor(cursor), limit, canReadFulfillment(request));
        return new ErrandSlaTaskPage(page.items().stream().map(row -> slaRowOf(row,
                fulfillmentText(actor, row.orderId(), request))).toList(),
                page.nextCursor(), page.hasMore());
    }

    @PostMapping("/sla-tasks/{id}/claim")
    public AdminActionReceipt claimErrandSlaTask(@PathVariable String id,
            @RequestBody @Valid ErrandSlaTaskClaimRequest body, HttpServletRequest request) {
        return handleTask(requireId(id), Handling.CLAIM, body.expectedVersion(), body.reason(),
                null, null, request);
    }

    @PostMapping("/sla-tasks/{id}/transfer")
    public AdminActionReceipt transferErrandSlaTask(@PathVariable String id,
            @RequestBody @Valid ErrandSlaTaskTransferRequest body, HttpServletRequest request) {
        return handleTask(requireId(id), Handling.TRANSFER, body.expectedVersion(), body.reason(),
                body.targetOwner(), null, request);
    }

    @PostMapping("/sla-tasks/{id}/follow-up")
    public AdminActionReceipt followUpErrandSlaTask(@PathVariable String id,
            @RequestBody @Valid ErrandSlaTaskFollowUpRequest body, HttpServletRequest request) {
        return handleTask(requireId(id), Handling.FOLLOW_UP, body.expectedVersion(), body.reason(),
                null, body.nextFollowUpAt(), request);
    }

    @PostMapping("/sla-tasks/{id}/close")
    public AdminActionReceipt closeErrandSlaTask(@PathVariable String id,
            @RequestBody @Valid ErrandSlaTaskCloseRequest body, HttpServletRequest request) {
        return handleTask(requireId(id), Handling.CLOSE, body.expectedVersion(), body.result(),
                null, null, request);
    }

    @PostMapping("/sla-tasks/{id}/cancel")
    public AdminActionReceipt cancelErrandSlaTask(@PathVariable String id,
            @RequestBody @Valid ErrandSlaTaskCancelRequest body, HttpServletRequest request) {
        return handleTask(requireId(id), Handling.CANCEL, body.expectedVersion(), body.reason(),
                null, null, request);
    }

    private AdminActionReceipt handleTask(PublicId id, Handling action, long version, String reason,
                                          PublicId target, Instant followUp, HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        requireIdempotency(request);
        return unitOfWork.inTransaction(() -> {
            var current = slaTasks.requireTask(admin.tenantId(), id);
            errands.adminSummary(admin.tenantId(), current.orderId());
            if (action == Handling.TRANSFER) requireEligibleOwner(admin, target);
            var next = slaTasks.handle(admin.tenantId(), id, admin.actorId(), version, action, reason, target, followUp);
            var auditAction = AdminAuditService.SensitiveAction.valueOf("SLA_TASK_" + action.name());
            var entry = adminAudit.record(admin, auditAction, "errand_sla_task", id, "处置跑腿救援任务", null,
                    "order=" + current.orderId() + " owner=" + current.owner() + " version=" + version,
                    "status=" + next.status() + " owner=" + next.owner() + " nextFollowUpAt=" + next.nextFollowUpAt(),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            return new AdminActionReceipt(id.value(), auditAction.name(),
                    AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", id), entry.id().value(),
                    V2Wire.tenant(admin.tenantId()), "救援任务处置已记录", entry.occurredAt());
        });
    }

    private void requireEligibleOwner(ActiveTenant actor, PublicId id) {
        if (permissions.eligibleDispatchers(actor.tenantId(), "", null, id, 1).isEmpty())
            throw ErrorCode.ACCESS_DENIED.of("目标不是本校有效调度员");
    }

    public record ErrandOwnerCandidatePage(List<com.feige.v2.identity.port.AdminRoleRepository.Candidate> items,
                                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) String nextCursor, boolean hasMore) { }

    public record ErrandSlaHistoryPage(List<AdminErrandSlaTaskRow> items,
                                     @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) String nextCursor,
                                       boolean hasMore, String blockReason) { }

    @GetMapping("/sla-tasks/{id}/history")
    public ErrandSlaHistoryPage listErrandSlaHistory(@PathVariable String id, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
        var actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        var anchor = slaTasks.requireTaskSummary(actor.tenantId(), requireId(id));
        var order = errands.adminSummary(actor.tenantId(), anchor.orderId());
        var page = slaTasks.history(anchor, cursor == null ? null : requireId(cursor), limit, canReadFulfillment(request));
        boolean includeText = fulfillmentText(actor, anchor.orderId(), request);
        return new ErrandSlaHistoryPage(page.items().stream().map(row -> slaRowOf(row, includeText)).toList(),
                page.nextCursor(), page.hasMore(), AdminStateVocabulary.requireEmitted("AdminErrandOrderRow.blockReason",
                        order.blockReason(), order.id()));
    }

    @GetMapping("/sla-owner-candidates")
    public ErrandOwnerCandidatePage listErrandSlaOwnerCandidates(@RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        var actor = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        if (q.length() > 80) throw ErrorCode.VALIDATION_FAILED.of("搜索词过长");
        var rows = permissions.eligibleDispatchers(actor.tenantId(), q.strip(), cursor == null ? null : requireId(cursor), null, limit + 1);
        boolean more = rows.size() > limit;
        return new ErrandOwnerCandidatePage(more ? rows.subList(0, limit) : rows,
                more ? rows.get(limit - 1).id() : null, more);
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
        var row = slaTasks.fileAppeal(admin.tenantId(), requireId(id), admin.actorId(), body.reason());
        return appealRowOf(row, fulfillmentText(admin, row.orderId(), request));
    }

    /** 申诉台账：status? 词表收窄（缺省全部），提交时间升序。 */
    @GetMapping("/risk-appeals")
    public ErrandRiskAppealListResponse listErrandRiskAppeals(
            @RequestParam(required = false) String status, HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        var state = optionalEnum("status", status, com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus.class);
        if (!canReadFulfillment(request)) {
            return new ErrandRiskAppealListResponse(slaTasks.appealSummaries(actor.tenantId(), state).stream()
                    .map(row -> new AdminErrandRiskAppealRow(row.id().uuid(), row.orderId().uuid(),
                            row.appealedBy().uuid(), null, AdminStateVocabulary.requireEmitted("AdminErrandRiskAppealRow.status",
                            row.status().name(), row.id()), null, row.resolvedBy() == null ? null : row.resolvedBy().uuid(),
                            row.resolvedAt(), row.createdAt(), row.updatedAt(), row.rowVersion())).toList());
        }
        return new ErrandRiskAppealListResponse(slaTasks.listAppeals(actor.tenantId(), state)
                .stream().map(row -> appealRowOf(row, fulfillmentText(actor, row.orderId(), request))).toList());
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
                "errand_risk_appeal", appealId, "裁决跑腿风险申诉", null,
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
        return funds.execute(admin, request, body.approvalId(), body.reason(), orderApproval(body.upholdUser() ? "ERRAND_CONFIRM_DISPUTE_UPHOLD" : "ERRAND_CONFIRM_DISPUTE_REJECT", orderId), body, AdminActionReceipt.class, () -> {
            String approvalRef = body.approvalId().value();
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
        return funds.execute(admin, request, body.approvalId(), body.reason(), orderApproval(body.upholdUser() ? "ERRAND_POSTSALE_DISPUTE_UPHOLD" : "ERRAND_POSTSALE_DISPUTE_REJECT", orderId), body, AdminActionReceipt.class, () -> {
            String approvalRef = body.approvalId().value();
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
        return funds.execute(admin, request, body.approvalId(), body.reason(), orderApproval("ERRAND_RIDER_DEFAULT", orderId), body, AdminActionReceipt.class, () -> {
            String approvalRef = body.approvalId().value();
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
    public record ErrandSlaTaskClaimRequest(@NotNull @Positive Long expectedVersion,
            @NotBlank @Size(min = 2, max = 500) String reason) { }

    public record ErrandSlaTaskTransferRequest(@NotNull @Positive Long expectedVersion,
            @NotBlank @Size(min = 2, max = 500) String reason, @NotNull PublicId targetOwner) { }

    public record ErrandSlaTaskFollowUpRequest(@NotNull @Positive Long expectedVersion,
            @NotBlank @Size(min = 2, max = 500) String reason, @NotNull Instant nextFollowUpAt) { }

    public record ErrandSlaTaskCloseRequest(@NotNull @Positive Long expectedVersion,
            @NotBlank @Size(min = 2, max = 500) String result) { }

    public record ErrandSlaTaskCancelRequest(@NotNull @Positive Long expectedVersion,
            @NotBlank @Size(min = 2, max = 500) String reason) { }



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
                                        java.util.UUID owner, String ownerDisplayName, Instant dueAt, Instant firstRespondedAt, Instant nextFollowUpAt, String status, String result,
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

    static AdminErrandSlaTaskRow slaRowOf(
            com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow row) {
        return slaRowOf(row, false);
    }

    private boolean fulfillmentText(ActiveTenant admin, PublicId order, HttpServletRequest request) {
        if (!canReadFulfillment(request)) return false;
        adminAudit.record(admin, AdminAuditService.SensitiveAction.ERRAND_SENSITIVE_ORDER_VIEW,
                "errand_order", order, "查看跑腿履约处理记录", null, null, "fulfillment",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return true;
    }

    private static boolean canReadFulfillment(HttpServletRequest request) {
        return com.feige.v2.web.security.AdminPermissionInterceptor.hasPermission(request,
                com.feige.v2.identity.application.AdminPermissionCatalog.ERRAND_FULFILLMENT);
    }

    private static AdminErrandSlaTaskRow slaRowOf(
            com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow row, boolean includeText) {
        // 出参枚举格过词表闸（必发格域外 500）；闸长在构造实参里（H 段探针口径）。
        return new AdminErrandSlaTaskRow(row.id().uuid(), row.orderId().uuid(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.kind", row.kind().name(), row.id()),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.layer", row.layer().name(), row.id()),
                row.owner() == null ? null : row.owner().uuid(), row.ownerDisplayName(), row.dueAt(), row.firstRespondedAt(), row.nextFollowUpAt(),
                AdminStateVocabulary.requireEmitted("AdminErrandSlaTaskRow.status", row.status().name(),
                        row.id()),
                includeText ? row.result() : null, row.createdBy().uuid(), row.createdAt(), row.updatedAt(), row.rowVersion());
    }



    private static AdminErrandRiskAppealRow appealRowOf(
            com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow row, boolean includeText) {
        return new AdminErrandRiskAppealRow(row.id().uuid(), row.orderId().uuid(), row.appealedBy().uuid(),
                includeText ? row.reason() : null,
                AdminStateVocabulary.requireEmitted("AdminErrandRiskAppealRow.status", row.status().name(),
                        row.id()),
                includeText ? row.resolution() : null, row.resolvedBy() == null ? null : row.resolvedBy().uuid(),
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

    private static void requireIdempotency(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("配置写操作必须携带 Idempotency-Key 头");
        }
    }
}
