package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentApplicationService.Moderation;
import com.feige.v2.content.application.ContentCommands.Review;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ReviewRecord.EvidenceType;
import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.UnbanCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.platform.rating.CourseRating;
import com.feige.v2.platform.rating.RatingApplicationService;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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
 * 管理端内容/用户/评价处置（契约 {@code POST /api/v2/admin/{contents,users,ratings}}）。
 *
 * <p>内容动作走 content 的 {@code moderate/review}：角色与板块权限由内容域按
 * {@code ViewerAccess.canInteract(MODERATE)} 裁决；构造 {@link CommandContext} 所需的认证状态
 * 由身份上下文的服务端快照（{@code snapshotFor}）提供，不读请求体。
 * 账号动作（封禁/解封）走 identity 的 {@code banAccount/unbanAccount}（内部有 MFA 门禁与审计）；
 * {@code RESET_CREDENTIAL} 走 identity 的 {@code adminResetCredential}：一次性临时密码<b>只经 SMS
 * 渠道投递一次</b>，SMS 渠道是否可用按<b>运行时渠道能力</b>判定（{@code externallyWired()}）——
 * 渠道是拒绝式桩时在触碰任何状态之前先行 503 拒绝，identity 用例零调用。
 * 评价裁决走 rating 的 hide/restore/edit：EDITED 改写正文成功后落 {@code RATING_EDIT} 审计行
 * （原文不回显也不进审计）。三类动作都收窄在本校聚合上，跨校资源在领域层得到 404/403。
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
    private final List<NotificationChannelGateway> notificationChannels;
    private final com.feige.v2.platform.notification.NotificationApplicationService notifications;
    private final NotificationPreferenceGateway notificationPreferences;
    private final ErrandApplicationService errands;
    private final SecondhandListingApplicationService secondhandListings;
    private final CommentApplicationService comments;
    private final com.feige.v2.social.application.ReportApplicationService reports;
    private final com.feige.v2.identity.application.GrowthApplicationService growth;

    public V2AdminModerationController(ContentApplicationService contents, IdentityApplicationService identity,
                                       RatingApplicationService ratings,
                                       StudentVerificationApplicationService profiles,
                                       TenantApplicationService tenants,
                                       List<NotificationChannelGateway> notificationChannels,
                                       NotificationPreferenceGateway notificationPreferences,
                                       com.feige.v2.platform.notification.NotificationApplicationService notifications,
                                       AdminAuditService adminAudit,
                                       ErrandApplicationService errands,
                                       SecondhandListingApplicationService secondhandListings,
                                       CommentApplicationService comments,
                                       com.feige.v2.social.application.ReportApplicationService reports,
                                       com.feige.v2.identity.application.GrowthApplicationService growth) {
        this.contents = contents;
        this.identity = identity;
        this.ratings = ratings;
        this.profiles = profiles;
        this.tenants = tenants;
        this.notificationChannels = List.copyOf(notificationChannels);
        this.notificationPreferences = notificationPreferences;
        this.notifications = java.util.Objects.requireNonNull(notifications, "notifications");
        this.adminAudit = adminAudit;
        this.errands = errands;
        this.secondhandListings = secondhandListings;
        this.comments = comments;
        this.reports = reports;
        this.growth = growth;
    }

    // ------------------------------------------------------------------ 内容审核

    /**
     * 审核详情（契约 {@code adminGetContent}，论坛 P1-9 盲审收口）：走
     * {@code ADMIN_REVIEW} 视角详情出口——管理员 + 校级作用域 + 服务端固定审计理由
     * 三闸在领域内裁决。查看本身不落审计行：它是处置的前置，随后的治理动作才携带
     * 可追责理由并落 operation_audit。
     */
    @GetMapping("/contents/{id}")
    public AdminContentDetail getContent(@PathVariable String id,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var snapshot = profiles.snapshotFor(admin.actorId(), admin.tenantId());
        ViewerAccess viewer = new ViewerAccess(admin.actorId(), admin.role(), admin.tenantId(),
                snapshot.status(), snapshot.verificationSchoolId(), snapshot.policyVersion(), admin.viewScope());
        com.feige.v2.content.application.ContentDetailView detail =
                contents.reviewDetail(viewer, requireContentId(id));
        if (detail.author() == null) {
            throw ErrorCode.INTERNAL_ERROR.of("Missing author presentation in moderation detail");
        }
        var authorView = authorViewOf(detail.author());
        return new AdminContentDetail(detail.contentId().value(),
                AdminStateVocabulary.requireEmitted("AdminContentDetail.kind", detail.type().name(), detail.contentId()),
                AdminStateVocabulary.requireEmitted("AdminContentDetail.moderationState", detail.status().name(), detail.contentId()),
                detail.title() == null ? "" : detail.title(),
                detail.body() == null ? "" : detail.body().text(),
                authorView,
                detail.media().stream()
                        .map(signed -> new AdminContentDetail.AdminMedia(signed.ref().mediaId().value(),
                                signed.signedUrl()))
                        .toList(),
                detail.createdAt(), detail.publishedAt(), detail.pinned(), detail.collapsed(),
                partyViewOf(detail.party()));
    }

    /**
     * 审核台揭示匿名内容作者身份（契约 {@code adminRevealContentAuthorIdentity}）。
     *
     * <p>匿名内容在公开呈现里只给稳定别名，审核详情拿不到真实 authorId；本端点走治理视角原始内容
     * （MODERATE 权限 + 治理租户范围），返回真实昵称与<b>掩码学号</b>（学号原文按设计从不落库），
     * 每次读取都落一条 {@code CONTENT_AUTHOR_REVEAL} 操作审计——PII 读取必须有追责行，不能靠
     * 前端 console 或"打开详情"冒充。
     */
    @GetMapping("/contents/{id}/author-identity")
    public AuthorIdentityView revealContentAuthorIdentity(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var snapshot = profiles.snapshotFor(admin.actorId(), admin.tenantId());
        ViewerAccess viewer = new ViewerAccess(admin.actorId(), admin.role(), admin.tenantId(),
                snapshot.status(), snapshot.verificationSchoolId(), snapshot.policyVersion(), admin.viewScope());
        ContentApplicationService.GovernanceContent content = contents.governanceContent(viewer, requireContentId(id));
        IdentityApplicationService.AccountDetail account = identity.adminAccountDetail(admin, content.authorId());
        var verification = profiles.adminLatestFor(admin, content.authorId(), content.tenantId());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.CONTENT_AUTHOR_REVEAL,
                "account", content.authorId(), "内容审核揭示匿名作者身份", null, null,
                "contentId=" + content.contentId().value(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AuthorIdentityView(content.contentId().value(), content.authorId().value(),
                account.displayName(),
                verification.map(StudentVerification::maskedStudentNumber).orElse(null),
                entry.id().value(), entry.occurredAt());
    }

    public record AuthorIdentityView(String contentId, String authorId, String displayName,
                                     String studentNumberMasked, String auditLogId, Instant revealedAt) {
    }

    /**
     * 作者署名视图恒非空（契约必发格）：领域没有作者呈现时发"匿名/未下发"占位（masked=true、
     * 标识缺席），而不是让 author 对象从响应里消失。
     */
    private static AdminContentDetail.Author authorViewOf(
            com.feige.v2.content.application.AuthorPresentation author) {
        PublicId exposed = author == null ? null : author.exposedAuthorId();
        String handle = author == null ? null : author.handle();
        boolean masked = author == null || author.masked();
        var persona = author == null ? null : author.persona();
        return new AdminContentDetail.Author(exposed == null ? null : exposed.value(), handle, masked,
                persona == null ? null : persona.alias(),
                AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.anonymousAvatar",
                        persona == null ? null : persona.avatarKey()));
    }

    /**
     * 治理视角评论列表（契约 {@code adminListContentComments}，2026-10-24）：审核台"查看全文"
     * 此前只有正文与图片，评论区里藏着的违规楼层管理员根本看不到——评论区是"内容正文的延伸"
     * （评论可见性问内容闸的同一设计），正文可审、评论必须同样可审。
     *
     * <p>与 {@code adminGetContent} 同口径：查看本身不落审计行（处置的前置读取），随后的
     * 治理动作才携带可追责理由。治理视角不过滤状态、正文给原文、作者给真实 ID（领域
     * {@code CommentApplicationService#adminThread} 裁决，这里只做形状映射）。
     */
    @GetMapping("/contents/{id}/comments")
    public AdminContentCommentsResponse getContentComments(@PathVariable String id,
                                                           @RequestParam(required = false) String cursor,
                                                           @RequestParam(defaultValue = "50") int limit,
                                                           HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var page = comments.adminThread(admin.tenantId(), requireContentId(id), blankToNull(cursor), limit);
        return new AdminContentCommentsResponse(page.items().stream()
                .map(row -> new AdminCommentRow(row.commentId().value(), row.contentId().value(),
                        row.parentId() == null ? null : row.parentId().value(),
                        // rootId 是聚合构造期必发事实（顶层指向自身，requireNonNull）：契约必发格直接取值，
                        // 值缺席 = 读模型说谎，让 NPE 响而不是静默把必发格洗成 null。
                        row.rootId().value(),
                        row.body(), row.authorId().value(), row.anonymous(),
                        AdminStateVocabulary.requireEmitted("AdminCommentRow.status", row.status(), row.contentId()),
                        row.replyCount(), row.createdAt(), row.actualReactionCount(), row.adjustment(),
                        row.reactionCount(), row.authorPinned(), row.adminPinned()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    /** 详情路径的 ID 校验：非法即 400（管理端读路径与全站口径一致）。 */
    private static PublicId requireContentId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    /** 契约 {@code AdminContentDetail}（author 与契约同形：被策略脱敏时 authorId/handle 缺席；
     *  media 为按请求签发的短时效图片地址——审核台"看得见"图片，治理盲审收口 B1.5）。 */
    public record AdminContentDetail(String id, String kind, String moderationState, String title, String body,
                                     Author author, List<AdminMedia> media, Instant createdAt, Instant publishedAt,
                                     boolean pinned, boolean collapsed,
                                     /** P0-6（2026-11-06）：组局帖的审核事实（时间/地点/容量/报名数/关闭），非组局缺席。 */
                                     AdminPartyView party) {

        /** 契约 {@code AdminPartyFactsView}：与 C 端 ContentPartyState 同事实，管理端只读无 viewerJoined/full。 */
        public record AdminPartyView(java.time.Instant partyAt, java.time.Instant signupDeadlineAt,
                                     String location, int capacity, int signedUpCount,
                                     java.time.Instant closedAt) {
        }

        public record Author(String authorId, String handle, boolean masked,
                             String anonymousName, String anonymousAvatar) {
        }

        public record AdminMedia(String mediaId, String url) {
        }
    }

    /** P0-6：领域组局态 → 管理端组局视图（非组局帖 null；只读事实，无 viewer 维度）。 */
    private static AdminContentDetail.AdminPartyView partyViewOf(
            com.feige.v2.content.application.ContentPartyState state) {
        if (state == null) {
            return null;
        }
        return new AdminContentDetail.AdminPartyView(state.facts().partyAt(), state.facts().signupDeadlineAt(),
                state.facts().location(), state.facts().capacity(), state.signedUpCount(), state.closedAt());
    }

    /** 契约 {@code AdminContentCommentsResponse}：治理视角评论行（status 是原文状态词）。 */
    public record AdminContentCommentsResponse(List<AdminCommentRow> items, String nextCursor, boolean hasMore) {

        public AdminContentCommentsResponse {
            items = List.copyOf(items);
        }
    }

    public record AdminCommentRow(String commentId, String contentId, String parentId, String rootId,
                                  String body, String authorId, boolean anonymous, String status,
                                  int replyCount, Instant createdAt, Long actualReactionCount, Long adjustment,
                                  Long reactionCount, boolean authorPinned, boolean adminPinned) {
    }

    @PostMapping("/contents")
    public ActionReceipt moderateContent(@RequestBody @Valid ContentModerationRequest body,
                                         HttpServletRequest request) {
        ActiveTenant actor = V2AdminRequests.administrator(request);
        CommandContext ctx = commandContext(actor, request);
        ContentOperationResult result;
        switch (body.action()) {
            case APPROVE, REJECT -> result = contents.review(ctx, body.contentId(),
                    new Review(actor.actorId(), body.reason(), body.action() == ContentAction.APPROVE,
                            EvidenceType.ADMIN_CONFIRMED,
                            // 契约缺省 true；显式 false 时只落审核流水、不通知作者
                            body.notifyAuthor() == null || body.notifyAuthor()));
            case TOP -> result = contents.moderate(ctx, body.contentId(), Moderation.PIN, body.reason());
            case UNTOP -> result = contents.moderate(ctx, body.contentId(), Moderation.UNPIN, body.reason());
            case FOLD -> result = contents.moderate(ctx, body.contentId(), Moderation.COLLAPSE, body.reason());
            case UNFOLD -> result = contents.moderate(ctx, body.contentId(), Moderation.EXPAND, body.reason());
            case DELETE -> result = contents.moderate(ctx, body.contentId(), Moderation.HIDE, body.reason());
            case RESTORE -> result = contents.moderate(ctx, body.contentId(), Moderation.UNHIDE, body.reason());
            case FEATURED -> result = contents.moderate(ctx, body.contentId(), Moderation.FEATURED, body.reason());
            case UNFEATURED -> result = contents.moderate(ctx, body.contentId(), Moderation.UNFEATURED, body.reason());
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
            // A6（2026-11-15）：单条 DELETE 实际执行 Moderation.HIDE（可恢复隐藏，RESTORE 可回），
            // 审计码名实相符——CONTENT_FORCE_DELETE 只留给批量 delete（真软删终态 + 媒体释放 + 积分回收）。
            case DELETE -> AdminAuditService.SensitiveAction.CONTENT_HIDE;
            case RESTORE -> AdminAuditService.SensitiveAction.CONTENT_RESTORE;
            case FEATURED -> AdminAuditService.SensitiveAction.CONTENT_FEATURED;
            case UNFEATURED -> AdminAuditService.SensitiveAction.CONTENT_UNFEATURED;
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
        APPROVE, REJECT, FOLD, UNFOLD, TOP, UNTOP, DELETE, RESTORE, FEATURED, UNFEATURED
    }

    public record ContentModerationRequest(@NotNull PublicId contentId, ContentAction action,
                                           @NotBlank @Size(min = 2, max = 500) String reason,
                                           Boolean notifyAuthor) {
    }

    // ------------------------------------------------------------------ 评论删除（治理）

    /**
     * 管理员删除评论（契约 {@code adminDeleteComment}）：走评论域
     * {@code hideByModeration}——终态同为 DELETED，但不冒充作者自删（领域侧区分
     * {@code softDelete} 与 {@code hideByModeration}）。同校由领域 {@code requireSameTenant}
     * 裁决；理由必填并落 {@code operation_audit}。
     */
    @PostMapping("/comments/{commentId}")
    public ActionReceipt deleteComment(@PathVariable String commentId,
                                       @RequestBody @Valid AdminCommentDeleteRequest body,
                                       HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        SocialCommandContext ctx = socialContext(admin, request);
        PublicId cid = requireCommentId(commentId);
        comments.hideByModeration(ctx, cid, body.reason());
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.COMMENT_DELETE, "comment",
                cid, body.reason(), null, null, "评论已由管理员删除",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ActionReceipt(cid.value(), "COMMENT_DELETE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", cid),
                entry.id().value(), V2Wire.tenant(admin.tenantId()), "评论已删除", entry.occurredAt());
    }

    public record AdminCommentDeleteRequest(@NotBlank @Size(min = 2, max = 500) String reason) {
    }

    private static PublicId requireCommentId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("commentId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    /**
     * 评论写命令的社交上下文：与内容侧 {@link #commandContext} 同源——认证状态取身份快照，
     * 幂等键取契约要求的 {@code Idempotency-Key} 头；评论域的"重放 vs 二次执行"靠它区分。
     */
    private SocialCommandContext socialContext(ActiveTenant actor, HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("评论治理必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new SocialCommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                snapshot.policyVersion(), TraceIdFilter.of(request));
    }

    // ------------------------------------------------------------------ 账号动作

    @PostMapping("/users")
    public ActionReceipt actOnUser(@RequestBody @Valid UserActionRequest body,
                                   HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        RequestContext ctx = V2Requests.context(request);
        return switch (body.action()) {
            case DISABLE -> userReceipt(admin, body, identity.banAccount(admin, ctx,
                    new BanCommand(body.userId(), body.reason(), body.otpCode(),
                            body.durationMinutes())),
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
            case RESET_CREDENTIAL -> resetCredentialReceipt(admin, ctx, body, request);
        };
    }

    // ------------------------------------------------------------------ 账号禁言/拉黑专用路径
    // 与上面 POST /users 的枚举动作同口径（MFA 二次因子 + 必填理由 + operation_audit），
    // 只是按前端契约暴露成语义路径。封禁/拉黑复用既有 DISABLED 状态机，不另设 banned 列。

    /** 禁言：durationMinutes 缺省或 0 = 永久；只压发帖/评论/点赞/私信，不压登录与浏览。 */
    @PostMapping("/users/{id}/mute")
    public ActionReceipt muteUser(@PathVariable String id, @RequestBody @Valid MuteRequest body,
                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        RequestContext ctx = V2Requests.context(request);
        PublicId userId = requireUserId(id);
        Account account = identity.muteAccount(admin, ctx,
                new IdentityApplicationService.MuteCommand(userId, body.durationMinutes(), body.reason(),
                        body.otpCode()));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ACCOUNT_MUTE, "account",
                account.accountId(), body.reason(), null, null,
                "禁言至 " + account.mutedUntil() + (account.muteReason() == null ? "" : "；原因：" + account.muteReason()),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        notifyAccountAction(admin, account.accountId(), "ACCOUNT_MUTE", "ACCOUNT_RESTRICTION",
                "账号已被禁言",
                "您的账号已被禁言至 " + account.mutedUntil()
                        + (account.muteReason() == null ? "" : "：" + account.muteReason()),
                entry.id().value(), TraceIdFilter.of(request));
        return new ActionReceipt(account.accountId().value(), "MUTE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", account.accountId()),
                entry.id().value(), V2Wire.tenant(account.tenantId()),
                "禁言至 " + account.mutedUntil(), entry.occurredAt());
    }

    @PostMapping("/users/{id}/unmute")
    public ActionReceipt unmuteUser(@PathVariable String id, @RequestBody @Valid UnmuteRequest body,
                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        RequestContext ctx = V2Requests.context(request);
        PublicId userId = requireUserId(id);
        Account account = identity.unmuteAccount(admin, ctx,
                new IdentityApplicationService.UnmuteCommand(userId, body.reason(), body.otpCode()));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ACCOUNT_UNMUTE, "account",
                account.accountId(), body.reason(), null, null, "已解禁",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        notifyAccountAction(admin, account.accountId(), "ACCOUNT_UNMUTE", "ACCOUNT_RESTRICTION",
                "禁言已解除", "您的账号禁言已解除，可以正常发言。", entry.id().value(), TraceIdFilter.of(request));
        return new ActionReceipt(account.accountId().value(), "UNMUTE",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", account.accountId()),
                entry.id().value(), V2Wire.tenant(account.tenantId()), "已解禁", entry.occurredAt());
    }

    /** 拉黑（封禁）：复用 DISABLED 状态机，登录与所有鉴权接口一律拒绝。 */
    @PostMapping("/users/{id}/ban")
    public ActionReceipt banUser(@PathVariable String id, @RequestBody @Valid BanRequest body,
                                HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        RequestContext ctx = V2Requests.context(request);
        PublicId userId = requireUserId(id);
        Account account = identity.banAccount(admin, ctx,
                new BanCommand(userId, body.reason(), body.otpCode(), body.durationMinutes()));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ACCOUNT_BAN, "account",
                account.accountId(), body.reason(), null, null, "status=" + account.status(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        notifyAccountAction(admin, account.accountId(), "ACCOUNT_BAN", "ACCOUNT_RESTRICTION",
                "账号已被拉黑",
                "您的账号已被管理员拉黑" + (body.reason() == null || body.reason().isBlank()
                        ? "" : "：" + body.reason()) + "，如有异议请联系客服申诉。",
                entry.id().value(), TraceIdFilter.of(request));
        return new ActionReceipt(account.accountId().value(), "BAN",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", account.accountId()),
                entry.id().value(), V2Wire.tenant(account.tenantId()), "已拉黑", entry.occurredAt());
    }

    @PostMapping("/users/{id}/unban")
    public ActionReceipt unbanUser(@PathVariable String id, @RequestBody @Valid UnbanRequest body,
                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        RequestContext ctx = V2Requests.context(request);
        PublicId userId = requireUserId(id);
        Account account = identity.unbanAccount(admin, ctx,
                new UnbanCommand(userId, body.reason(), body.otpCode()));
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ACCOUNT_ENABLE, "account",
                account.accountId(), body.reason(), null, null, "status=" + account.status(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        notifyAccountAction(admin, account.accountId(), "ACCOUNT_UNBAN", "ACCOUNT_RESTRICTION",
                "账号已解除拉黑", "您的账号已解除拉黑，欢迎回来。", entry.id().value(), TraceIdFilter.of(request));
        return new ActionReceipt(account.accountId().value(), "UNBAN",
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", account.accountId()),
                entry.id().value(), V2Wire.tenant(account.tenantId()), "已解除拉黑", entry.occurredAt());
    }

    /**
     * 账号详细状态：封禁/禁言标记、原因、角色、认证状态、注册与最后活跃时间。
     *
     * <p>角色与认证状态是<b>按账号补的服务端事实</b>：档案抽屉从内容审核台的作者链接等入口
     * 深链打开时，用户不一定在当前已加载的用户列表页里——此前前端只能拿列表行兜底，深链进来
     * 就看到"档案未加载"。这里补上这两格后，任何入口打开的都是同一份档案。
     *
     * <p>认证读走 {@code adminLatestFor}：只返回掩码学号的治理读，且目标校必须落在
     * 当前管理员的 viewScope 内（跨校越权在 identity 侧拒绝）。从未提交过认证时两格为
     * {@code null}，由前端显示"未认证"——服务端不编造一个 UNVERIFIED 记录。
     */
    @GetMapping("/users/{id}")
    public AdminUserDetail adminUserDetail(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId userId = requireUserId(id);
        IdentityApplicationService.AccountDetail detail = identity.adminAccountDetail(admin, userId);
        var verification = profiles.adminLatestFor(admin, userId, detail.tenantId());
        return new AdminUserDetail(detail.accountId().value(), V2Wire.tenant(detail.tenantId()),
                detail.displayName(), detail.banned(), detail.banReason(), detail.bannedUntil(),
                detail.mutedUntil(), detail.muteReason(), detail.registeredAt(), detail.lastActiveAt(),
                detail.mutedNow(), detail.role(),
                verification.map(v -> v.status().name()).orElse(null),
                verification.map(v -> v.verificationId().value()).orElse(null));
    }

    // ------------------------------------------------------------------ 手动认证

    /**
     * 管理员手动认证（契约 {@code adminGrantUserVerification}）：
     * 学生带学生证到办公室当面核验后，由校级管理员直接落一条已通过的 {@code OFFLINE_COUNTER}。
     *
     * <p>为什么不做成"先代提交再审核一次"：代提交会产生一条 PENDING，排队时限从提交那刻开始算，
     * 而线下核验的结论在录入前就已经作出——多这一步只会让审核台多一条永远不需要审的记录。
     * 因此这里一步落成 VERIFIED，同时把审核人（本管理员）与理由写进 {@code reviewedBy/reviewNote}，
     * 事后撤销仍走同一套 revoke 用例。
     */
    @PostMapping("/users/{id}/verification/grant")
    public VerificationGrantResult grantUserVerification(@PathVariable String id,
                                                         @RequestBody @Valid VerificationGrantRequest body,
                                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId userId = requireUserId(id);
        StudentVerification granted = profiles.grant(admin, V2Requests.context(request),
                new StudentVerificationApplicationService.GrantCommand(userId,
                        com.feige.v2.identity.domain.StudentNumber.of(body.studentNumber()),
                        body.reason(), body.otpCode(),
                        AdminDateOnly.endOfDay(body.expiresAt())));
        adminAudit.record(admin, AdminAuditService.SensitiveAction.VERIFICATION_GRANT, "student_verification",
                granted.verificationId(), body.reason(), null, null, "认证状态 " + granted.status(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new VerificationGrantResult(granted.verificationId().value(),
                AdminStateVocabulary.requireEmitted("AdminVerificationGrantResult.status",
                        granted.status().name(), granted.verificationId()),
                granted.maskedStudentNumber());
    }

    // ------------------------------------------------------------------ 用户行为时间线

    /**
     * 管理端用户行为时间线（契约 {@code adminUserTimeline}）：按 type 拉取该用户的帖子 / 跑腿 /
     * 二手活动，按创建时间倒序游标翻页。仅管理员可访问。
     */
    @GetMapping("/users/{id}/timeline")
    public TimelineResponse userTimeline(@PathVariable String id,
                                         @RequestParam(defaultValue = "posts") String type,
                                         @RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "20") int limit,
                                         HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId userId = requireUserId(id);
        int pageSize = Math.max(1, Math.min(limit, 100));
        String kind = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        return switch (kind) {
            case "posts" -> postsTimeline(admin.tenantId(), userId, cursor, pageSize);
            case "errand" -> errandTimeline(admin.tenantId(), userId, cursor, pageSize);
            case "secondhand" -> secondhandTimeline(admin.tenantId(), userId, cursor, pageSize);
            case "comments" -> commentsTimeline(admin.tenantId(), userId, cursor, pageSize);
            case "reports" -> reportsTimeline(admin.tenantId(), userId, cursor, pageSize);
            case "points" -> pointsTimeline(admin, userId, cursor, pageSize);
            default -> throw ErrorCode.VALIDATION_FAILED.of("未知 timeline type: " + type);
        };
    }

    private TimelineResponse postsTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        CursorPage<Content> page = contents.adminAuthorTimeline(tenantId, userId, cursor, limit);
        List<TimelineItem> items = page.items().stream()
                .map(c -> new TimelineItem(
                        c.id().value(),
                        c.summary(AccessDecision.allow(), 100),
                        c.status().name(),
                        c.createdAt(),
                        0L, 0L, null, null, null, null, null, null, null, null))
                .toList();
        return new TimelineResponse(items, page.nextCursor(), page.hasMore());
    }

    private TimelineResponse errandTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        CursorPage<ErrandOrder> page = errands.adminUserTimeline(tenantId, userId, cursor, limit);
        List<TimelineItem> items = page.items().stream()
                .map(o -> {
                    String role = o.riderId() != null && o.riderId().equals(userId) ? "RIDER" : "PUBLISHER";
                    return new TimelineItem(
                            o.orderId().value(),
                            o.itemDescription(),
                            mapErrandState(o.orderState().name()),
                            o.createdAt(),
                            null, null,
                            role,
                            o.funds().fee().minor(),
                            o.funds().fee().currency(),
                            null, null, null, null, null);
                })
                .toList();
        return new TimelineResponse(items, page.nextCursor(), page.hasMore());
    }

    private TimelineResponse secondhandTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        // 合并卖家商品 + 买家订单、按创建时刻倒序的编排收在应用服务里，这里只做呈现态映射。
        // 标题不是可选配料：商品/订单行没有标题时，档案里的二手页只剩一行"—"，
        // 管理员点进去也认不出是哪件东西（2026-11-07 补上，此前传的是 null）。
        var page = secondhandListings.adminUserTimeline(tenantId, userId, cursor, limit);
        List<TimelineItem> items = page.items().stream()
                .map(r -> new TimelineItem(r.id(), timelineExcerpt(r.title(), 100),
                        "SELLER".equals(r.role()) ? mapListingState(r.state()) : mapTradeState(r.state()),
                        r.createdAt(), null, null, r.role(), null, null, null,
                        r.price().minor(), r.price().currency(), null, null))
                .toList();
        return new TimelineResponse(items, page.nextCursor(), page.hasMore());
    }

    /** 码点安全截断（timeline 摘要口径）：超出以 … 收尾。 */
    private static String timelineExcerpt(String text, int maxCodePoints) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        int end = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, end) + "…";
    }

    /** 该用户发过的评论（治理视角：正文原文截断，含已删/被折叠楼层）。 */
    private TimelineResponse commentsTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        CursorPage<CommentApplicationService.AdminCommentView> page =
                comments.adminCommentsByAuthor(tenantId, userId, cursor, limit);
        List<TimelineItem> items = page.items().stream()
                .map(r -> new TimelineItem(
                        r.commentId().value(),
                        timelineExcerpt(r.body(), 100),
                        r.status(),
                        r.createdAt(),
                        null, null, null, null, null, null, null, null, null,
                        r.contentId() == null ? null : r.contentId().value()))
                .toList();
        return new TimelineResponse(items, page.nextCursor(), page.hasMore());
    }

    /** 该用户发起的举报（治理视角：详情截断 + 目标类型 + 目标 ID 引用）。 */
    private TimelineResponse reportsTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        CursorPage<com.feige.v2.social.application.ReportApplicationService.ReportAdminView> page =
                reports.adminReportsByReporter(tenantId, userId, cursor, limit);
        List<TimelineItem> items = page.items().stream()
                .map(r -> new TimelineItem(
                        r.reportId().value(),
                        timelineExcerpt(r.detail(), 100),
                        r.status().name(),
                        r.createdAt(),
                        null, null, r.targetType().name(), null, null, null, null, null, null,
                        r.targetId().value()))
                .toList();
        return new TimelineResponse(items, page.nextCursor(), page.hasMore());
    }

    /** 该用户的积分流水（USER_OWNED：先经账号详情做同校收窄，再按账号查流水）。 */
    private TimelineResponse pointsTimeline(ActiveTenant admin, PublicId userId, String cursor, int limit) {
        identity.adminAccountDetail(admin, userId);
        java.util.UUID pointsCursor = null;
        if (cursor != null && !cursor.isBlank()) {
            try {
                pointsCursor = java.util.UUID.fromString(cursor.trim());
            } catch (IllegalArgumentException invalid) {
                throw ErrorCode.VALIDATION_FAILED.of("积分时间线游标必须是合法 UUID");
            }
        }
        var page = growth.pointsLog(userId, pointsCursor, limit);
        List<TimelineItem> items = page.rows().stream()
                .map(r -> new TimelineItem(
                        r.id().toString(),
                        (r.delta() >= 0 ? "+" : "") + r.delta() + " " + r.reason(),
                        null,
                        r.createdAt().toInstant(java.time.ZoneOffset.UTC),
                        null, null, null, null, null, null, null, null, null, null))
                .toList();
        return new TimelineResponse(items, page.nextCursor() == null ? null : page.nextCursor().toString(),
                page.hasMore());
    }

    private static String mapErrandState(String raw) {
        return switch (raw) {
            case "UNPAID", "PAID" -> "PENDING";
            case "ACCEPTED" -> "ACCEPTED";
            case "PICKED_UP" -> "PICKED_UP";
            case "DELIVERED_AWAITING_CONFIRMATION", "COMPLETED_MANUAL", "COMPLETED_AUTO", "COMPLETED_ADMIN" -> "COMPLETED";
            case "CANCELLED" -> "CANCELLED";
            default -> raw;
        };
    }

    private static String mapListingState(String raw) {
        return switch (raw) {
            case "ON_SALE", "LOCKED", "REVIEWING", "DRAFT" -> "ON_SOLD";
            case "SOLD" -> "SOLD";
            case "REMOVED", "REJECTED" -> "DELETED";
            default -> raw;
        };
    }

    private static String mapTradeState(String raw) {
        return switch (raw) {
            case "CREATED", "PAID", "SHIPPED", "RECEIVED" -> "ON_SOLD";
            case "COMPLETED" -> "SOLD";
            case "CANCELLED", "CLOSED" -> "DELETED";
            default -> raw;
        };
    }

    // ------------------------------------------------------------------ 内容批量审核

    /**
     * 批量内容处置（契约 {@code adminContentBatchAction}）：逐个执行 delete/restore/pin/unpin，
     * 失败的 ID 收集到 failedIds；每个成功操作落一条审计行。
     */
    @PostMapping("/content/batch-action")
    public BatchActionResponse batchAction(@RequestBody @Valid BatchActionRequest body,
                                           HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        String reason = body.reason() == null || body.reason().isBlank() ? "批量操作" : body.reason().trim();
        int success = 0;
        List<String> failed = new ArrayList<>();
        for (String rawId : body.ids()) {
            try {
                PublicId contentId = PublicId.parse(rawId);
                CommandContext ctx = commandContext(admin, request);
                ContentOperationResult result = switch (body.action()) {
                    case "delete" -> contents.delete(ctx, contentId);
                    case "restore" -> contents.moderate(ctx, contentId, Moderation.UNHIDE, reason);
                    case "pin" -> contents.moderate(ctx, contentId, Moderation.PIN, reason);
                    case "unpin" -> contents.moderate(ctx, contentId, Moderation.UNPIN, reason);
                    default -> throw ErrorCode.VALIDATION_FAILED.of("未知批量动作: " + body.action());
                };
                adminAudit.record(admin, batchAuditAction(body.action()), "content", result.contentId(),
                        reason + "（批量）", null, null, null,
                        V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
                success++;
            } catch (RuntimeException ex) {
                failed.add(rawId);
            }
        }
        return new BatchActionResponse(success, failed);
    }

    private static AdminAuditService.SensitiveAction batchAuditAction(String action) {
        return switch (action) {
            case "delete" -> AdminAuditService.SensitiveAction.CONTENT_FORCE_DELETE;
            case "restore" -> AdminAuditService.SensitiveAction.CONTENT_RESTORE;
            case "pin" -> AdminAuditService.SensitiveAction.CONTENT_TOP;
            case "unpin" -> AdminAuditService.SensitiveAction.CONTENT_UNTOP;
            default -> AdminAuditService.SensitiveAction.CONTENT_FORCE_DELETE;
        };
    }

    private static PublicId requireUserId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    public record MuteRequest(@NotBlank @Size(min = 2, max = 500) String reason,
                             Integer durationMinutes, String otpCode) {
    }

    public record UnmuteRequest(@NotBlank @Size(min = 2, max = 500) String reason, String otpCode) {
    }

    public record BanRequest(@NotBlank @Size(min = 2, max = 500) String reason, String otpCode,
                             Integer durationMinutes) {
    }

    public record UnbanRequest(@NotBlank @Size(min = 2, max = 500) String reason, String otpCode) {
    }

    public record AdminUserDetail(String userId, String tenantId, String displayName,
                                  boolean banned, String banReason, Instant bannedUntil,
                                  Instant mutedUntil, String muteReason,
                                  Instant registeredAt, Instant lastActiveAt, boolean mutedNow,
                                  String role, String verification, String verificationId) {
    }

    /** 手动认证请求体：学号原文不落审计、不回显；理由必填（回答"凭什么给他过"）；expiresAt 可选（只可缩短）。 */
    public record VerificationGrantRequest(@NotBlank @Size(min = 4, max = 32) String studentNumber,
                                           @NotBlank @Size(min = 2, max = 512) String reason,
                                           String otpCode, String expiresAt) {
    }

    public record VerificationGrantResult(String verificationId, String status, String studentNumberMasked) {
    }

    /**
     * 管理员重置目标账号口令：一次性临时密码只经 SMS 渠道投递一次，HTTP 响应<b>绝不回显口令</b>。
     *
     * <p>顺序是安全设计的一部分，不是实现细节：
     * <ol>
     *   <li><b>运行时按渠道能力判定</b>（{@link NotificationChannelGateway#externallyWired()}）：
     *       SMS 渠道是拒绝式桩 → CAPABILITY_NOT_CONFIGURED，identity 用例零调用；</li>
     *   <li><b>手机号先于任何状态变更核验</b>（偏好端口从 account 的字段级加密列解密现取）：
     *       目标账号没绑手机号 → 400 拒绝，重置未执行——先旋转凭据再发现送不出去，
     *       制造的就是"设成新密码却没人能知道它"的无法登录账号；</li>
     *   <li>identity 用例（MFA 门禁 + 换写凭据 + 撤销全部会话 + 审计）成功后，
     *       组装 {@link NotificationDelivery} <b>直接经渠道网关投递</b>：不走
     *       {@code NotificationApplicationService}——那条路会把正文写进站内通知事实行
     *       （等于把一次性口令落库），且渠道失败被它吞掉（"从不因渠道异常抛出"），
     *       而本动作必须把投递失败如实上抛；</li>
     *   <li>投递失败（任意 {@code ChannelException}）→ 重置不可回滚：审计照落（动作确实发生了），
     *       再以 503 语义如实告知"密码已重置、旧密码作废、临时密码未送达"；
     *       成功 → 回执 message 只带脱敏的手机尾号。</li>
     * </ol>
     */
    /**
     * 身份处置（禁言/解禁/拉黑/解除拉黑）→ 当事人站内+WS+微信触达（2026-11-01 PM 审查补链）。
     *
     * <p>此前这四个动作只落审计行，被处置的账号毫无感知——禁言了还在发帖，被拉黑了才发现登不上。
     * 走 {@code NotificationApplicationService}：站内事实必落（幂等键 = actor:action:target + 本条
     * 审计行 ID 去重令牌，重复处置各自成事实），渠道失败被它按契约吞掉，不阻塞管理动作回执。
     */
    private void notifyAccountAction(ActiveTenant admin, PublicId accountId, String action, String kind,
                                     String title, String body, String auditEntryId, String traceId) {
        notifications.notifyRecipient(new com.feige.v2.platform.notification.NotificationApplicationService.NotificationCommand(
                admin.tenantId(), accountId, admin.actorId(), action, kind, "account", accountId,
                null, auditEntryId, title, body, "/v2/pages/settings/index", null, null,
                java.util.Set.of(NotificationDelivery.Channel.WEBSOCKET,
                        NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                        NotificationDelivery.Channel.WECHAT_OFFICIAL),
                traceId, auditEntryId));
    }

    private ActionReceipt resetCredentialReceipt(ActiveTenant admin, RequestContext ctx,
                                                 UserActionRequest body, HttpServletRequest request) {
        NotificationChannelGateway sms = requireWiredSmsChannel();
        String phoneE164 = notificationPreferences.phoneNumberForSms(body.userId())
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                        "目标账号未绑定手机号，一次性临时密码无法经短信投递，重置未执行"));
        IdentityApplicationService.AdminCredentialReset reset = identity.adminResetCredential(admin, ctx,
                new IdentityApplicationService.AdminResetCredentialCommand(body.userId(), body.reason(),
                        body.otpCode()));
        NotificationDelivery delivery = new NotificationDelivery(PublicId.random(), reset.tenantId(),
                reset.accountId(), NotificationDelivery.Channel.SMS, "ADMIN_CREDENTIAL_RESET",
                "校园账号密码重置",
                "管理员已重置您的登录密码，一次性临时密码：" + reset.temporaryPassword()
                        + "。该密码仅本次有效，请首次登录后立即修改。",
                null, false, null, phoneE164, TraceIdFilter.of(request), reset.occurredAt());
        try {
            sms.deliver(delivery);
        } catch (NotificationChannelGateway.ChannelException failure) {
            adminAudit.record(admin, AdminAuditService.SensitiveAction.ACCOUNT_CREDENTIAL_RESET, "account",
                    reset.accountId(), body.reason(), null, null,
                    "凭据已重置，旧密码作废；临时密码短信投递失败（"
                            + (failure.retryable() ? "可重试" : "不可重试") + "）",
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            throw ErrorCode.NOTIFICATION_CHANNEL_UNAVAILABLE.of(
                    "临时密码短信投递失败（目标尾号 " + phoneTail(phoneE164) + "）：目标账号密码已重置、"
                            + "旧密码已作废，请稍后重新发起重置（将生成新的临时密码）");
        }
        var entry = adminAudit.record(admin, AdminAuditService.SensitiveAction.ACCOUNT_CREDENTIAL_RESET,
                "account", reset.accountId(), body.reason(), null, null,
                "临时密码已短信投递至尾号 " + phoneTail(phoneE164) + "；撤销会话 "
                        + reset.revokedSessions() + " 条",
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new ActionReceipt(reset.accountId().value(), body.action().name(),
                AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", reset.accountId()),
                entry.id().value(),
                V2Wire.tenant(reset.tenantId()),
                "已重置并经短信投递至尾号 " + phoneTail(phoneE164), entry.occurredAt());
    }

    /**
     * SMS 渠道网关的运行时能力判定：渠道没装配、或装配的是拒绝式桩
     * （{@code externallyWired()==false}）都在触碰任何状态之前以 CAPABILITY_NOT_CONFIGURED 拒绝。
     */
    private NotificationChannelGateway requireWiredSmsChannel() {
        return notificationChannels.stream()
                .filter(gateway -> gateway.channel() == NotificationDelivery.Channel.SMS)
                .findFirst()
                .map(gateway -> {
                    if (!gateway.externallyWired()) {
                        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                                "重置凭据要求 SMS 真实渠道投递一次性临时密码；当前环境的 SMS 渠道是未配置桩"
                                        + "（运行时按渠道能力判定），重置未执行，目标账号凭据未被改动");
                    }
                    return gateway;
                })
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
                        "重置凭据要求 SMS 渠道投递一次性临时密码；当前环境没有装配任何 SMS 渠道网关，"
                                + "重置未执行，目标账号凭据未被改动"));
    }

    /** 手机号只以尾 4 位进入响应与审计：完整号码是 PII，绝不回显。 */
    private static String phoneTail(String phoneE164) {
        String digits = phoneE164.replaceAll("\\D", "");
        return digits.length() <= 4 ? digits : digits.substring(digits.length() - 4);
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
            case EDITED -> {
                CourseRating edited = ratings.editCommentByAdmin(body.ratingId(), admin, body.reason(),
                        requireNewComment(body));
                // 审计顺序与本类其它动作一致：领域动作成功 → 写审计行。原文与改写稿都不进审计
                // （评价正文属用户 PII），摘要只记"已改写"这一事实，检索靠动作码 RATING_EDIT。
                adminAudit.record(admin, AdminAuditService.SensitiveAction.RATING_EDIT, "rating",
                        body.ratingId(), body.reason(), null, null,
                        "评价正文已由管理员改写（原文不再回显）",
                        V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
                yield edited;
            }
        };
        return toView(rating);
    }

    /** verdict=EDITED 的必填分量：契约 description 承诺缺失/空白按 400 拒绝，本层兑现它。 */
    private static String requireNewComment(RatingModerationRequest body) {
        if (body.newComment() == null || body.newComment().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("verdict=EDITED 必须携带改写后的评价正文 newComment");
        }
        return body.newComment().trim();
    }

    public record RatingModerationRequest(@NotNull PublicId ratingId, Verdict verdict,
                                          @NotBlank @Size(min = 2, max = 500) String reason,
                                          @Size(max = 1000) String newComment) {

        public enum Verdict {
            UPHELD, REMOVED, EDITED
        }
    }

    public record RatingView(String id, String tenantId, String targetType, String targetId, String raterUserId,
                             Long scoreBps, String comment, String state, Instant createdAt) {
    }

    // ------------------------------------------------------------------ 时间线 / 批量审核 DTO

    /**
     * 用户行为时间线信封。hasMore 与 nextCursor 同判据（CursorPage#hasMore），
     * 与全系统列表信封 items + nextCursor + hasMore 三件套一致——缺 hasMore 会让
     * 前端只能靠 nextCursor 是否为 null 猜有没有下一页，密码字段级的约定不该各端点自定。
     */
    public record TimelineResponse(List<TimelineItem> items, String nextCursor, boolean hasMore) {
    }

    public record TimelineItem(String id, String excerpt, String state, Instant createdAt,
                                Long likeCount, Long commentCount,
                                String role, Long feeMinor, String feeCurrency,
                                String title, Long priceMinor, String priceCurrency,
                                String status, String refId) {
    }

    public record BatchActionRequest(@NotBlank String action,
                                     @NotEmpty @Size(max = 100) List<String> ids,
                                     @Size(max = 500) String reason) {
    }

    public record BatchActionResponse(int successCount, List<String> failedIds) {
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
                rating.accountId().value(),
                // course_rating.score 是 NOT NULL：折算不出值只能说明领域对象没带上这一格，不能省键
                AdminStateVocabulary.requirePresent("Rating.scoreBps",
                        V2Wire.scoreBps(rating.score()), rating.id()),
                rating.comment(),
                AdminStateVocabulary.requireEmitted("Rating.state", rating.state(), rating.id()),
                rating.createdAt());
    }
}
