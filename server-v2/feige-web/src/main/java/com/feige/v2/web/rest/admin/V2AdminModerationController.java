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
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.UnbanCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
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
 *
 * <p><b>每条动作都要落 {@code operation_audit} 并回填 {@code auditLogId}</b>（契约
 * {@code AdminActionReceipt.auditLogId} 必填）：顺序是"领域动作成功 → 写审计行 → 出回执"。
 * 反过来先写审计就会留下"记了却没做"的假事实，比少一行更糟。审计校验只到契约承诺的强度
 * （理由长度下限见 {@code AdminAuditService} javadoc），所以不存在"动作已生效、回执却因
 * 审计校验失败而 500"的中间态；真要把这一格也消掉，需要 web 层与领域共用一个事务边界，
 * 那是资金边界工程（台账 §16.2）而不是本层能顺手加的东西。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminModerationController {

    private final ContentApplicationService contents;
    private final IdentityApplicationService identity;
    private final RatingApplicationService ratings;
    private final StudentVerificationApplicationService profiles;
    private final TenantApplicationService tenants;
    private final AdminAuditService adminAudit;

    public V2AdminModerationController(ContentApplicationService contents, IdentityApplicationService identity,
                                       RatingApplicationService ratings,
                                       StudentVerificationApplicationService profiles,
                                       TenantApplicationService tenants,
                                       AdminAuditService adminAudit) {
        this.contents = contents;
        this.identity = identity;
        this.ratings = ratings;
        this.profiles = profiles;
        this.tenants = tenants;
        this.adminAudit = adminAudit;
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
        var entry = adminAudit.record(actor, auditAction(body.action()), "content", result.contentId(),
                body.reason(), null, null, contentOutcome(result), V2AdminRequests.clientIp(request),
                TraceIdFilter.of(request));
        return new ActionReceipt(result.contentId().value(), body.action().name(),
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", result.contentId()),
                entry.id().value(),
                V2Wire.tenant(actor.tenantId()),
                result.requiresReview() ? "已提交复核队列" : null, entry.occurredAt());
    }

    /** 内容动作 → 审计动作目录：一行一条，动作码必须能按 {@code GET /admin/audit-logs} 检索。 */
    private static AdminAuditService.SensitiveAction auditAction(ContentAction action) {
        return switch (action) {
            case APPROVE -> AdminAuditService.SensitiveAction.CONTENT_APPROVE;
            case REJECT -> AdminAuditService.SensitiveAction.CONTENT_REJECT;
            case TOP -> AdminAuditService.SensitiveAction.CONTENT_TOP;
            case UNTOP -> AdminAuditService.SensitiveAction.CONTENT_UNTOP;
            case FOLD -> AdminAuditService.SensitiveAction.CONTENT_FOLD;
            case UNFOLD -> AdminAuditService.SensitiveAction.CONTENT_UNFOLD;
            case DELETE -> AdminAuditService.SensitiveAction.CONTENT_FORCE_DELETE;
            case RESTORE -> AdminAuditService.SensitiveAction.CONTENT_RESTORE;
        };
    }

    /**
     * 审计摘要只写状态事实：幂等重放（{@code replay=true}，结果里没有新状态）必须与首次执行
     * 可区分，否则审计查询会把一次重放读成一次二次执行。
     */
    private static String contentOutcome(ContentOperationResult result) {
        return result.replay()
                ? "replayed=true"
                : "status=" + result.status() + " revision=" + result.revision();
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
            case DISABLE -> userReceipt(admin, body, identity.banAccount(admin, ctx,
                    new BanCommand(body.userId(), body.reason(), body.otpCode())),
                    AdminAuditService.SensitiveAction.ACCOUNT_BAN, request);
            case ENABLE -> userReceipt(admin, body, identity.unbanAccount(admin, ctx,
                    new UnbanCommand(body.userId(), body.reason(), body.otpCode())),
                    AdminAuditService.SensitiveAction.ACCOUNT_ENABLE, request);
            case REVOKE_SESSIONS -> {
                var revoked = identity.revokeAllSessionsOf(admin, ctx, new IdentityApplicationService
                        .RevokeSessionsCommand(body.userId(), body.reason(), body.otpCode()));
                yield accountReceipt(admin, body, revoked.accountId(), revoked.tenantId(),
                        "撤销会话 " + revoked.revokedSessions() + " 条",
                        AdminAuditService.SensitiveAction.ACCOUNT_SESSIONS_REVOKE, request);
            }
            case GRANT_MODERATOR -> roleReceipt(admin, body, tenants.grantMembership(admin, ctx,
                    new TenantApplicationService.GrantMembershipCommand(body.userId(), admin.tenantId(),
                            ActorRole.MODERATOR, body.reason(), body.otpCode())),
                    AdminAuditService.SensitiveAction.MODERATOR_GRANT, request);
            case REVOKE_MODERATOR -> roleReceipt(admin, body, tenants.revokeRole(admin, ctx,
                    new TenantApplicationService.RevokeRoleCommand(body.userId(), admin.tenantId(),
                            ActorRole.MODERATOR, body.reason(), body.otpCode())),
                    AdminAuditService.SensitiveAction.MODERATOR_REVOKE, request);
            case RESET_CREDENTIAL -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                    "重置密码在 V2 没有可用的凭据通道：唯一的改密入口 changePassword 要求 currentPassword"
                            + "（本人自助），而面向用户的三条投递渠道（websocket/sms/push）在 "
                            + "V2PlatformConfiguration 里全是 UnconfiguredNotificationChannelAdapter 桩——"
                            + "给管理员一个『设成新密码却没人能知道它』的动作，等于制造一个无法登录的账号");
        };
    }

    public record UserActionRequest(@NotNull PublicId userId, UserAction action,
                                    @NotBlank @Size(min = 2, max = 500) String reason,
                                    Integer durationMinutes, String otpCode) {

        public enum UserAction {
            DISABLE, ENABLE, RESET_CREDENTIAL, REVOKE_SESSIONS, GRANT_MODERATOR, REVOKE_MODERATOR
        }
    }

    private ActionReceipt userReceipt(ActiveTenant admin, UserActionRequest body,
                                      com.feige.v2.identity.domain.Account account,
                                      AdminAuditService.SensitiveAction action, HttpServletRequest request) {
        return accountReceipt(admin, body, account.accountId(), account.tenantId(),
                "status=" + account.status(), action, request);
    }

    /**
     * 回执里的 {@code tenantId} 是<b>目标账号</b>所在的学校，不是操作者的：平台管理员跨校处置时
     * 这两个不相等，写错那一格会让运营以为自己在自己学校做了一个动作。
     */
    private ActionReceipt accountReceipt(ActiveTenant admin, UserActionRequest body, PublicId targetAccountId,
                                        long targetTenantId, String afterSummary,
                                        AdminAuditService.SensitiveAction action, HttpServletRequest request) {
        var entry = adminAudit.record(admin, action, "account", targetAccountId, body.reason(), null,
                null, afterSummary, V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ActionReceipt(targetAccountId.value(), body.action().name(),
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", targetAccountId),
                entry.id().value(),
                V2Wire.tenant(targetTenantId), null, entry.occurredAt());
    }

    private ActionReceipt roleReceipt(ActiveTenant admin, UserActionRequest body, TenantMembership membership,
                                      AdminAuditService.SensitiveAction action, HttpServletRequest request) {
        return accountReceipt(admin, body, membership.accountId(), membership.schoolId(),
                "关系 " + membership.membershipId().value() + " 角色 " + membership.role()
                        + " 状态 " + membership.status(), action, request);
    }

    // ------------------------------------------------------------------ 评价裁决

    @PostMapping("/ratings")
    public RatingView moderateRating(@RequestBody @Valid RatingModerationRequest body,
                                     HttpServletRequest request) {
        // 契约 adminModerateRating 的 x-roles 只有 SCHOOL_ADMIN/PLATFORM_ADMIN；administrator() 会
        // 连带放行 MODERATOR 与 FINANCE_OPERATOR，这一档不能按四角色的并集判。
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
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

    public record ActionReceipt(String receiptId, String action, String state, String auditLogId, String tenantId,
                                String message, Instant occurredAt) {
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
        return new RatingView(rating.id().value(), V2Wire.tenant(rating.tenantId()),
                AdminStateVocabulary.requireEmitted("Rating.targetType", "COURSE", rating.id()),
                rating.courseId().value(),
                rating.accountId().value(), scoreBps(rating.score()), rating.comment(),
                AdminStateVocabulary.requireEmitted("Rating.state", rating.state(), rating.id()),
                rating.createdAt());
    }

    /** 契约口径：{@code scoreBps = 评分×1000} 的整数表示（5.0 → 5000），禁止浮点。 */
    private static Long scoreBps(BigDecimal score) {
        return score == null ? null : score.movePointRight(3).stripTrailingZeros().longValueExact();
    }
}
