package com.feige.v2.web.rest.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentApplicationService.Moderation;
import com.feige.v2.content.application.ContentCommands.Review;
import com.feige.v2.content.application.ContentOperationResult;
import com.feige.v2.content.domain.ReviewRecord.EvidenceType;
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
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
    private final NotificationPreferenceGateway notificationPreferences;

    public V2AdminModerationController(ContentApplicationService contents, IdentityApplicationService identity,
                                       RatingApplicationService ratings,
                                       StudentVerificationApplicationService profiles,
                                       TenantApplicationService tenants,
                                       List<NotificationChannelGateway> notificationChannels,
                                       NotificationPreferenceGateway notificationPreferences,
                                       AdminAuditService adminAudit) {
        this.contents = contents;
        this.identity = identity;
        this.ratings = ratings;
        this.profiles = profiles;
        this.tenants = tenants;
        this.notificationChannels = List.copyOf(notificationChannels);
        this.notificationPreferences = notificationPreferences;
        this.adminAudit = adminAudit;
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
                detail.createdAt(), detail.publishedAt(), detail.pinned(), detail.collapsed());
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
        return new AdminContentDetail.Author(exposed == null ? null : exposed.value(), handle, masked);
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
                                     boolean pinned, boolean collapsed) {

        public record Author(String authorId, String handle, boolean masked) {
        }

        public record AdminMedia(String mediaId, String url) {
        }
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
            case RESET_CREDENTIAL -> resetCredentialReceipt(admin, ctx, body, request);
        };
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
                false, null, phoneE164, TraceIdFilter.of(request), reset.occurredAt());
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
