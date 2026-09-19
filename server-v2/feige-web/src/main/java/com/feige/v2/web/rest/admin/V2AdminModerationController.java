package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.time.Instant;

import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentApplicationService.Moderation;
import com.feige.v2.content.application.ContentCommands.Review;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.ReviewRecord.EvidenceType;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.UnbanCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingApplicationService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端内容/用户/评价处置（契约 {@code POST /api/v2/admin/{contents,users,ratings}}）。
 *
 * <p>内容动作走 content 的 {@code moderate/review}：角色与板块权限由内容域按
 * {@code ViewerAccess.canInteract(MODERATE)} 裁决；构造 {@link CommandContext} 所需的认证状态
 * 由身份上下文的服务端快照（{@code snapshotFor}）提供，不读请求体。
 * 账号动作（封禁/解封）走 identity 的 {@code banAccount/unbanAccount}（内部有 MFA 门禁与审计）；
 * 评价裁决走 rating 的 hide/restore。三类动作都收窄在本校聚合上，跨校资源在领域层得到 404/403。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminModerationController {

    private final ContentApplicationService contents;
    private final IdentityApplicationService identity;
    private final RatingApplicationService ratings;
    private final StudentVerificationApplicationService profiles;

    public V2AdminModerationController(ContentApplicationService contents, IdentityApplicationService identity,
                                       RatingApplicationService ratings,
                                       StudentVerificationApplicationService profiles) {
        this.contents = contents;
        this.identity = identity;
        this.ratings = ratings;
        this.profiles = profiles;
    }

    // ------------------------------------------------------------------ 内容审核

    @PostMapping("/contents")
    public ActionReceipt moderateContent(@RequestBody @Valid ContentModerationRequest body,
                                         HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CommandContext ctx = commandContext(actor, request);
        ContentOperationResult result;
        switch (body.action()) {
            case APPROVE, REJECT -> result = contents.review(ctx, body.contentId(),
                    new Review(actor.actorId(), body.reason(), body.action() == ContentAction.APPROVE,
                            EvidenceType.ADMIN_CONFIRMED));
            case TOP -> result = contents.moderate(ctx, body.contentId(), Moderation.PIN, body.reason());
            case UNTOP -> result = contents.moderate(ctx, body.contentId(), Moderation.UNPIN, body.reason());
            case FOLD -> result = contents.moderate(ctx, body.contentId(), Moderation.COLLAPSE, body.reason());
            case UNFOLD -> result = contents.moderate(ctx, body.contentId(), Moderation.EXPAND, body.reason());
            case DELETE -> result = contents.moderate(ctx, body.contentId(), Moderation.HIDE, body.reason());
            case RESTORE -> result = contents.moderate(ctx, body.contentId(), Moderation.UNHIDE, body.reason());
            default -> throw ErrorCode.VALIDATION_FAILED.of("未知内容动作: " + body.action());
        }
        return new ActionReceipt(result.contentId().value(), body.action().name(), "APPLIED", V2Wire.tenant(actor.tenantId()),
                result.requiresReview() ? "已提交复核队列" : null, null);
    }

    public enum ContentAction {
        APPROVE, REJECT, FOLD, UNFOLD, TOP, UNTOP, DELETE, RESTORE
    }

    public record ContentModerationRequest(@NotNull PublicId contentId, ContentAction action,
                                           @NotBlank @Size(min = 2, max = 500) String reason,
                                           Boolean notifyAuthor) {
    }

    // ------------------------------------------------------------------ 账号动作

    @PostMapping("/users")
    public ActionReceipt actOnUser(@RequestBody @Valid UserActionRequest body,
                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        RequestContext ctx = V2Requests.context(request);
        return switch (body.action()) {
            case DISABLE -> toReceipt(identity.banAccount(admin, ctx,
                    new BanCommand(body.userId(), body.reason(), body.otpCode())), body);
            case ENABLE -> toReceipt(identity.unbanAccount(admin, ctx,
                    new UnbanCommand(body.userId(), body.reason(), body.otpCode())), body);
            case RESET_CREDENTIAL, REVOKE_SESSIONS, GRANT_MODERATOR, REVOKE_MODERATOR ->
                    throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                            "账号动作 " + body.action() + " 的用例尚未装配（identity 仅有封禁/解封入口）");
        };
    }

    public record UserActionRequest(@NotNull PublicId userId, UserAction action,
                                    @NotBlank @Size(min = 2, max = 500) String reason,
                                    Integer durationMinutes, String otpCode) {

        public enum UserAction {
            DISABLE, ENABLE, RESET_CREDENTIAL, REVOKE_SESSIONS, GRANT_MODERATOR, REVOKE_MODERATOR
        }
    }

    private static ActionReceipt toReceipt(com.feige.v2.identity.domain.Account account, UserActionRequest body) {
        return new ActionReceipt(account.accountId().value(), body.action().name(), "APPLIED", V2Wire.tenant(account.tenantId()),
                null, account.updatedAt());
    }

    // ------------------------------------------------------------------ 评价裁决

    @PostMapping("/ratings")
    public RatingView moderateRating(@RequestBody @Valid RatingModerationRequest body,
                                     HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        CourseRating rating = switch (body.verdict()) {
            case REMOVED -> ratings.hideRating(body.ratingId(), admin, body.reason());
            case UPHELD -> ratings.restoreRating(body.ratingId(), admin);
            case EDITED -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "评价改写用例尚未装配（评价正文不可由管理员编辑，仅支持隐藏/恢复）");
        };
        return toView(rating);
    }

    public record RatingModerationRequest(@NotNull PublicId ratingId, Verdict verdict,
                                          @NotBlank @Size(min = 2, max = 500) String reason) {

        public enum Verdict {
            UPHELD, REMOVED, EDITED
        }
    }

    public record RatingView(String id, String tenantId, String targetType, String targetId, String raterUserId,
                             Long scoreBps, String comment, String state, Instant createdAt) {
    }

    // ------------------------------------------------------------------ 私有

    public record ActionReceipt(String receiptId, String action, String state, String tenantId, String message,
                                Instant occurredAt) {
    }

    /**
     * 内容写命令的服务端上下文：认证状态取身份快照（不是客户端字段），幂等键取契约要求的
     * {@code Idempotency-Key} 头——内容域的幂等仓储靠它区分"重放"与"二次执行"。
     */
    private CommandContext commandContext(ActiveTenant actor, HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("内容处置必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new CommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                TraceIdFilter.of(request));
    }

    private static RatingView toView(CourseRating rating) {
        return new RatingView(rating.id().value(), V2Wire.tenant(rating.tenantId()), "COURSE", rating.courseId().value(),
                rating.accountId().value(), scoreBps(rating.score()), rating.comment(), rating.state(),
                rating.createdAt());
    }

    /** 契约口径：{@code scoreBps = 评分×1000} 的整数表示（5.0 → 5000），禁止浮点。 */
    private static Long scoreBps(BigDecimal score) {
        return score == null ? null : score.movePointRight(3).stripTrailingZeros().longValueExact();
    }
}
