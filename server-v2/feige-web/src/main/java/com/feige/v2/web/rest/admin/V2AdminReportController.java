package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.DirectMessageReportEvidenceService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.Report;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端举报治理（契约 {@code adminListReports} / {@code adminDecideReport}）。
 *
 * <p>这是折叠评论的<b>唯一解封通道</b>：举报达到阈值自动折叠（FOLDED）后，只有走到
 * {@code ReportApplicationService.decide(REJECTED)}（误报裁决）才会联动恢复可见——
 * 此前该用例没有任何 REST 入口，被误伤折叠的评论永远无法解除（论坛 P1-7）。
 * 队列固定返回待裁决两态（PENDING + FOLDED），历史裁决经审计日志按 REPORT_UPHELD/
 * REPORT_REJECTED 检索，不在本队列重复承载。
 *
 * <p>交付面口径与全站一致：领域裁决角色（{@code ctx.administrative()}）与租户归属
 * （跨校举报 404）都在领域层裁决；出参枚举格一律过 {@link AdminStateVocabulary} 闸。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminReportController {

    /** 队列固定承载"待裁决"两态（见类注释）。 */
    private static final List<Report.Status> QUEUE_STATES =
            List.of(Report.Status.PENDING, Report.Status.FOLDED);

    private final ReportApplicationService reports;
    private final StudentVerificationApplicationService profiles;
    private final AdminAuditService adminAudit;
    private final DirectMessageReportEvidenceService dmEvidence;

    public V2AdminReportController(ReportApplicationService reports,
                                   StudentVerificationApplicationService profiles,
                                   AdminAuditService adminAudit,
                                   DirectMessageReportEvidenceService dmEvidence) {
        this.reports = reports;
        this.profiles = profiles;
        this.adminAudit = adminAudit;
        this.dmEvidence = dmEvidence;
    }

    @GetMapping("/reports")
    public ReportListView list(@RequestParam(required = false) String cursor,
                               @RequestParam(defaultValue = "20") int limit,
                               HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        CursorPage<ReportApplicationService.ReportAdminView> page =
                reports.queue(ctx, QUEUE_STATES, blankToNull(cursor), limit);
        return new ReportListView(page.items().stream().map(V2AdminReportController::toView).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 举报目标预览（契约 {@code adminGetComment}，论坛 B1.5 盲裁收口）：裁决前必须看到被举报评论本体。 */
    @GetMapping("/comments/{commentId}")
    public AdminCommentDetail getComment(@PathVariable String commentId, HttpServletRequest request) {
        SocialCommandContext ctx = readContext(request);
        ReportApplicationService.CommentPreview preview =
                reports.commentPreview(ctx, requireCommentId(commentId));
        // 配图引用（V64）随聚合事实下发：裁决人经 GET /admin/media/{id}/download-url 逐张预览。
        List<String> mediaIds = preview.mediaIds() == null || preview.mediaIds().isEmpty() ? null
                : preview.mediaIds().stream().map(PublicId::value).toList();
        return new AdminCommentDetail(preview.commentId().value(), preview.contentId().value(),
                preview.body(),
                AdminStateVocabulary.requireEmitted("AdminCommentDetail.state", preview.status().name(),
                        preview.commentId()),
                preview.anonymous(), mediaIds, preview.createdAt());
    }

    /** 精确举报案件的单条私信证据；users.dm-view + 理由 + 每次查看审计。 */
    @GetMapping("/reports/{id}/dm-evidence")
    public AdminDmReportEvidence getDirectMessageEvidence(@PathVariable String id,
                                                           @RequestParam(name = "reason") String reason,
                                                           HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId reportId = requireId(id);
        requireReason(reason);
        var message = dmEvidence.messageOf(admin.tenantId(), reportId);
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.DM_CHAT_VIEW,
                "report", reportId, reason.strip(), null, null,
                "message=" + message.id().value() + " state=" + message.contentState(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminDmReportEvidence(message.id().value(), message.senderId().value(), message.body(),
                message.sentAt(), AdminStateVocabulary.requireEmitted("AdminDmReportEvidence.contentState",
                        message.contentState(), reportId), message.attachmentPresent(), message.destroyedAt(),
                entry.id().value());
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record AdminDmReportEvidence(String messageId, String senderId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
            String body, Instant sentAt, String contentState, boolean attachmentPresent, Instant destroyedAt,
            String auditLogId) { }

    /** 契约 {@code AdminCommentDetail}（评论目标预览：正文对裁决人解密，状态过值域闸）。 */
    public record AdminCommentDetail(String commentId, String contentId, String body, String state,
                                     boolean anonymous, List<String> mediaIds, Instant createdAt) {
    }

    @PostMapping("/reports/{id}/decision")
    public ActionReceipt decide(@PathVariable String id,
                                @RequestBody @Valid ReportDecisionRequest body,
                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        SocialCommandContext ctx = commandContext(request);
        Report decided = reports.decide(ctx, requireId(id), statusOf(body.outcome()), body.reason());
        var entry = adminAudit.record(admin, auditAction(body.outcome()), "report", decided.reportId(),
                body.reason(), null, null, "status=" + decided.status() + " targetType=" + decided.targetType(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ActionReceipt(decided.reportId().value(), "REPORT_" + body.outcome().name(),
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", decided.reportId()),
                entry.id().value(), V2Wire.tenant(decided.tenantId()), null, entry.occurredAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code AdminReport}：detail/decidedAt/decidedBy 可选（待裁决行为 null，non_null 省略）。 */
    public record AdminReport(String id, String targetType, String targetId, String reporterId, String reason,
                              String detail, String status, Instant createdAt, Instant decidedAt, String decidedBy) {
    }

    /** 契约 {@code AdminReportListResponse}。 */
    public record ReportListView(List<AdminReport> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code AdminReportDecisionRequest}。 */
    public record ReportDecisionRequest(@NotNull Outcome outcome,
                                        @NotBlank @Size(min = 2, max = 500) String reason) {

        /** 契约裁决枚举（裁决只能二选一）；领域 {@code Report.Status} 另有待处理/折叠两态，不在裁决入口。 */
        public enum Outcome {
            UPHELD, REJECTED
        }
    }

    /** 契约 {@code AdminActionReceipt}（与本包其它治理回执同形）。 */
    public record ActionReceipt(String receiptId, String action, String state, String auditLogId, String tenantId,
                                String message, Instant occurredAt) {
    }

    // ------------------------------------------------------------------ 私有

    private static AdminReport toView(ReportApplicationService.ReportAdminView row) {
        return new AdminReport(row.reportId().value(),
                AdminStateVocabulary.requireEmitted("AdminReport.targetType", row.targetType().name(), row.reportId()),
                row.targetId().value(),
                row.reporterId().value(),
                AdminStateVocabulary.requireEmitted("AdminReport.reason", row.reason().name(), row.reportId()),
                row.detail(),
                AdminStateVocabulary.requireEmitted("AdminReport.status", row.status().name(), row.reportId()),
                row.createdAt(), row.decidedAt(),
                row.decidedBy() == null ? null : row.decidedBy().value());
    }

    private static AdminAuditService.SensitiveAction auditAction(ReportDecisionRequest.Outcome outcome) {
        return switch (outcome) {
            case UPHELD -> AdminAuditService.SensitiveAction.REPORT_UPHELD;
            case REJECTED -> AdminAuditService.SensitiveAction.REPORT_REJECTED;
        };
    }

    /**
     * 领域裁决入参：契约枚举是 UPHELD/REJECTED（裁决只能二选一），领域 {@code Report.Status}
     * 另有 PENDING/FOLDED 两态——在交付面收窄，不让"把举报裁回待处理"这种词进领域。
     */
    private static Report.Status statusOf(ReportDecisionRequest.Outcome outcome) {
        return switch (outcome) {
            case UPHELD -> Report.Status.UPHELD;
            case REJECTED -> Report.Status.REJECTED;
        };
    }

    private SocialCommandContext commandContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("举报治理必须携带 Idempotency-Key 头");
        }
        return context(request, key);
    }

    /** 队列是读路径：领域上下文结构上要求幂等键，读侧用现造的每请求键补位（照通知读先例）。 */
    private SocialCommandContext readContext(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        return context(request, key == null ? IdempotencyKey.of(PublicId.random().value()) : key);
    }

    private SocialCommandContext context(HttpServletRequest request, IdempotencyKey key) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(admin.actorId(), admin.tenantId());
        return new SocialCommandContext(admin, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("举报不存在");
        }
        return PublicId.parse(raw);
    }

    private static PublicId requireCommentId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("被举报评论不存在");
        }
        return PublicId.parse(raw);
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.strip().length() < 2) {
            throw ErrorCode.VALIDATION_FAILED.of("查看私信证据的理由必填（至少 2 字）");
        }
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
