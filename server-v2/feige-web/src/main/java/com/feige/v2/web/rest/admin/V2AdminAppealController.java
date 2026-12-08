package com.feige.v2.web.rest.admin;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.AppealApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端申诉裁决（W2-I-P1-002 收口）：契约 GET /api/v2/admin/appeals、POST /api/v2/admin/appeals/{id}/decision。
 * 权限键 forum.appeals（细闸注册表 + 目录 + 角色键集，与 coverage 测试自动对账）；
 * 成立反转经内容/评论治理用例编排（Web 层跨界编排，与批量 restore 同口径）。
 */
@RestController
@RequestMapping("/api/v2/admin/appeals")
public class V2AdminAppealController {

    private final AppealApplicationService appeals;
    private final com.feige.v2.social.application.CommentApplicationService comments;
    private final com.feige.v2.content.application.ContentApplicationService contents;
    private final com.feige.v2.platform.operation.AdminAuditService adminAudit;
    private final StudentVerificationApplicationService profiles;

    public V2AdminAppealController(AppealApplicationService appeals,
                                   com.feige.v2.social.application.CommentApplicationService comments,
                                   com.feige.v2.content.application.ContentApplicationService contents,
                                   com.feige.v2.platform.operation.AdminAuditService adminAudit,
                                   StudentVerificationApplicationService profiles) {
        this.appeals = Objects.requireNonNull(appeals, "appeals");
        this.comments = comments;
        this.contents = contents;
        this.adminAudit = adminAudit;
        this.profiles = profiles;
    }

    /** 申诉队列（OPEN，due_at 升序）：契约 {@code adminListAppeals}。 */
    @GetMapping
    public AppealListResponse queue(@RequestParam(required = false) String cursor,
                                    @RequestParam(defaultValue = "20") int limit,
                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        // 读端点（2026-11-19 修复）：GET 无幂等键，不再收"命令上下文"（此前 NPE→500）。
        CursorPage<AppealApplicationService.AppealView> page =
                appeals.adminQueue(admin.tenantId(), blankToNull(cursor), limit);
        return new AppealListResponse(page.items().stream()
                .map(V2AdminAppealController::toWire).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 申诉单条（裁决前查看目标上下文）：契约 {@code adminGetAppeal}。读语义签名（同 queue 修复）。 */
    @GetMapping("/{id}")
    public AppealView get(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return appeals.adminGet(admin.tenantId(), requireId(id))
                .map(V2AdminAppealController::toWire)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("申诉不存在"));
    }

    /** 裁决（契约 {@code adminDecideAppeal}）：成立时按 originalState 编排反转动作，全链落审计。 */
    @PostMapping("/{id}/decision")
    public DecisionReceipt decide(@PathVariable String id,
                                  @RequestBody @Valid AppealDecisionRequest body,
                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        SocialCommandContext ctx = socialContext(admin, request);
        var decision = appeals.decide(ctx, requireId(id), body.upheld(), body.reason());
        if (decision.reversal().isPresent()) {
            executeReversal(ctx, decision.appeal(), decision.reversal().get(), body.reason());
        }
        var entry = adminAudit.record(admin,
                com.feige.v2.platform.operation.AdminAuditService.SensitiveAction.CONTENT_APPEAL_DECIDE,
                "appeal", decision.appeal().id(), body.reason(), null, null,
                "upheld=" + body.upheld() + ";target=" + decision.appeal().targetId().value()
                        + (decision.reversal().isPresent()
                                ? ";reversal=" + decision.reversal().get().name() : ""),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new DecisionReceipt(decision.appeal().id().value(),
                AdminStateVocabulary.requireEmitted("AdminAppealDecisionReceipt.status",
                        decision.appeal().status().name(), decision.appeal().id()),
                entry.id().value(), entry.occurredAt());
    }

    /** 成立反转的 Web 层编排：内容走 moderate（UNHIDE/EXPAND，与批量 restore 同轨），评论走 unfold。 */
    private void executeReversal(SocialCommandContext ctx,
                                 com.feige.v2.social.domain.Appeal appeal,
                                 com.feige.v2.social.application.AppealApplicationService.Reversal reversal,
                                 String reason) {
        switch (reversal) {
            case UNHIDE_CONTENT -> contents.moderate(contentContext(ctx), appeal.targetId(),
                    com.feige.v2.content.application.ContentApplicationService.Moderation.UNHIDE,
                    "申诉成立，恢复展示：" + reason);
            case EXPAND_CONTENT -> contents.moderate(contentContext(ctx), appeal.targetId(),
                    com.feige.v2.content.application.ContentApplicationService.Moderation.EXPAND,
                    "申诉成立，解除折叠：" + reason);
            case UNFOLD_COMMENT -> comments.unfold(ctx, appeal.targetId());
        }
    }

    /** 社交命令上下文 → 内容命令上下文（同一份服务端事实：租户/认证/幂等键/trace）。 */
    private static com.feige.v2.content.application.CommandContext contentContext(SocialCommandContext ctx) {
        return new com.feige.v2.content.application.CommandContext(ctx.tenant(), ctx.verification(),
                ctx.verificationSchoolId(), ctx.idempotencyKey(), ctx.traceId());
    }

    // ---------------------------------------------------------------- 契约形状

    /** 契约 {@code AdminAppealDecisionRequest}：upheld + 理由（2~500）。 */
    public record AppealDecisionRequest(boolean upheld,
                                        @NotBlank @Size(min = 2, max = 500) String reason) {
    }

    /** 契约 {@code AdminAppealRow}。 */
    public record AppealView(String id, String targetType, String targetId, String appellantId,
                             String originalState, String reason, String status,
                             java.time.Instant decidedAt, String decisionReason,
                             java.time.Instant dueAt, java.time.Instant createdAt) {
    }

    /** 契约 {@code AdminAppealListResponse}。 */
    public record AppealListResponse(java.util.List<AppealView> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code AdminAppealDecisionReceipt}。 */
    public record DecisionReceipt(String id, String status, String auditLogId, java.time.Instant occurredAt) {
    }

    // ---------------------------------------------------------------- 私有

    private static AppealView toWire(AppealApplicationService.AppealView view) {
        return new AppealView(view.appealId().value(),
                AdminStateVocabulary.requireEmitted("AdminAppeal.targetType", view.targetType(), view.appealId()),
                view.targetId().value(),
                view.appellantId().value(), view.originalState(), view.reason(),
                AdminStateVocabulary.requireEmitted("AdminAppeal.status", view.status(), view.appealId()),
                view.decidedAt().orElse(null), view.decisionReason().orElse(null),
                view.dueAt(), view.createdAt());
    }

    private SocialCommandContext socialContext(ActiveTenant admin, HttpServletRequest request) {
        com.feige.v2.contracts.idempotency.IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("申诉治理必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(admin.actorId(), admin.tenantId());
        return new SocialCommandContext(admin, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("appealId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
