package com.feige.v2.web.rest.admin;

import java.util.Objects;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.social.application.CommentPinApplicationService;
import com.feige.v2.social.application.ReactionDisplayAdjustmentApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.web.application.admin.AdminEngagementCommandExecutor;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 校级帖子/评论展示互动治理；所有写入与审计留在同一 UnitOfWork。 */
@RestController
@RequestMapping("/api/v2/admin")
public final class V2AdminCommentEngagementController {
    private final ReactionDisplayAdjustmentApplicationService adjustments;
    private final CommentPinApplicationService pins;
    private final StudentVerificationApplicationService profiles;
    private final AdminAuditService audit;
    private final AdminEngagementCommandExecutor commands;

    public V2AdminCommentEngagementController(ReactionDisplayAdjustmentApplicationService adjustments,
            CommentPinApplicationService pins, StudentVerificationApplicationService profiles,
            AdminAuditService audit, AdminEngagementCommandExecutor commands) {
        this.adjustments = Objects.requireNonNull(adjustments); this.pins = Objects.requireNonNull(pins);
        this.profiles = Objects.requireNonNull(profiles); this.audit = Objects.requireNonNull(audit);
        this.commands = Objects.requireNonNull(commands);
    }

    @GetMapping("/contents/{id}/reaction-adjustment")
    public ReactionAdjustmentView getContentAdjustment(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return view("CONTENT", requireId(id), adjustments.get(admin.tenantId(), ReactionTargetType.CONTENT, requireId(id)));
    }
    @PutMapping("/contents/{id}/reaction-adjustment")
    public ReactionAdjustmentView setContentAdjustment(@PathVariable String id, @RequestBody @Valid AdjustmentRequest body,
                                                        HttpServletRequest request) {
        return adjust(V2AdminRequests.administrator(request), "CONTENT", requireId(id), body, request);
    }
    @GetMapping("/comments/{id}/reaction-adjustment")
    public ReactionAdjustmentView getCommentAdjustment(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        return view("COMMENT", requireId(id), adjustments.get(admin.tenantId(), ReactionTargetType.COMMENT, requireId(id)));
    }
    @PutMapping("/comments/{id}/reaction-adjustment")
    public ReactionAdjustmentView setCommentAdjustment(@PathVariable String id, @RequestBody @Valid AdjustmentRequest body,
                                                        HttpServletRequest request) {
        return adjust(V2AdminRequests.administrator(request), "COMMENT", requireId(id), body, request);
    }

    @PostMapping("/comments/{id}/pin")
    public CommentPinReceipt pinComment(@PathVariable String id, @RequestBody @Valid PinRequest body,
                                        HttpServletRequest request) {
        return pin(V2AdminRequests.administrator(request), requireId(id), body, request, true);
    }
    @PostMapping("/comments/{id}/unpin")
    public CommentPinReceipt unpinComment(@PathVariable String id, @RequestBody @Valid PinRequest body,
                                          HttpServletRequest request) {
        return pin(V2AdminRequests.administrator(request), requireId(id), body, request, false);
    }

    private ReactionAdjustmentView adjust(ActiveTenant admin, String type, PublicId target, AdjustmentRequest body,
                                          HttpServletRequest request) {
        SocialCommandContext ctx = context(admin, request);
        return commands.execute(ctx, "adjust:" + type + ':' + target.value(), body, ReactionAdjustmentView.class, () -> {
            var before = adjustments.get(admin.tenantId(), ReactionTargetType.valueOf(type), target);
            var after = adjustments.adjust(ctx, ReactionTargetType.valueOf(type), target,
                    body.adjustment(), body.expectedRevision());
            var entry = audit.record(admin, AdminAuditService.SensitiveAction.REACTION_DISPLAY_ADJUST,
                    type.equals("CONTENT") ? "content" : "comment", target, body.reason(), null,
                    "actual=" + before.actualReactionCount() + ";adjustment=" + before.adjustment()
                            + ";display=" + before.reactionCount(),
                    "actual=" + after.actualReactionCount() + ";adjustment=" + after.adjustment()
                            + ";display=" + after.reactionCount(), V2AdminRequests.clientIp(request),
                    TraceIdFilter.of(request));
            return new ReactionAdjustmentView(target.value(), after.actualReactionCount(), after.adjustment(),
                    after.reactionCount(), after.revision(), entry.id().value());
        });
    }

    private CommentPinReceipt pin(ActiveTenant admin, PublicId commentId, PinRequest body,
                                  HttpServletRequest request, boolean pin) {
        SocialCommandContext ctx = context(admin, request);
        return commands.execute(ctx, (pin ? "pin:" : "unpin:") + commentId.value(), body, CommentPinReceipt.class, () -> {
            var command = pin ? pins.pinByAdmin(ctx, requireId(body.contentId()), commentId)
                    : pins.unpinByAdmin(ctx, requireId(body.contentId()), commentId);
            String auditLogId = null;
            if (!command.replayed()) {
                var entry = audit.record(admin, pin ? AdminAuditService.SensitiveAction.COMMENT_PIN
                                : AdminAuditService.SensitiveAction.COMMENT_UNPIN,
                        "comment", commentId, body.reason(), null, null,
                        "contentId=" + body.contentId() + ";source=ADMIN;active=" + pin,
                        V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
                auditLogId = entry.id().value();
            }
            var state = command.pin().orElse(null);
            String source = state == null ? "NONE" : state.source().name();
            return new CommentPinReceipt(commentId.value(), body.contentId(),
                    AdminStateVocabulary.requireEmitted("CommentPinReceipt.source", source, commentId),
                    state == null ? 0 : state.revision(), pin, auditLogId);
        });
    }

    private SocialCommandContext context(ActiveTenant admin, HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("评论治理操作必须携带 Idempotency-Key");
        var snapshot = profiles.snapshotFor(admin.actorId(), admin.tenantId());
        return new SocialCommandContext(admin, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }
    private static ReactionAdjustmentView view(String type, PublicId id,
            ReactionDisplayAdjustmentApplicationService.AdjustmentView value) {
        return new ReactionAdjustmentView(id.value(), value.actualReactionCount(), value.adjustment(),
                value.reactionCount(), value.revision(), null);
    }
    private static PublicId requireId(String value) {
        if (!PublicId.isValid(value)) throw ErrorCode.VALIDATION_FAILED.of("UUIDv7 标识格式无效");
        return PublicId.parse(value);
    }
    public record AdjustmentRequest(@NotNull Long adjustment, @NotNull @Min(0) Long expectedRevision,
            @NotBlank @Size(min = 2, max = 500) String reason) { }
    public record PinRequest(@NotNull String contentId, @NotBlank @Size(min = 2, max = 500) String reason) { }
    public record ReactionAdjustmentView(String targetId, long actualReactionCount, long adjustment,
            long reactionCount, long revision, String auditLogId) { }
    public record CommentPinReceipt(String commentId, String contentId, String source, long revision,
            boolean pinned, String auditLogId) { }
}
