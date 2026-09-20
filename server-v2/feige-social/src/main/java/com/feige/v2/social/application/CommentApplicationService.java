package com.feige.v2.social.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.config.SocialOperationSettings;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.SocialActorQueryPort;

/**
 * 评论与楼中楼用例。
 *
 * <p>评论内容是"内容正文的延伸"，因此它的可见性与写权限都问 {@link ContentAccessQueryPort}：
 * 未认证用户既读不到认证用户内容下的评论，也发不出评论、回复不出通知正文。
 * 社交侧不复制一份判定逻辑（也不允许 import feige-content），这是跨上下文唯一的协作方式。
 */
public final class CommentApplicationService {

    private final CommentRepository comments;
    private final ContentAccessQueryPort contentAccess;
    private final SocialActorQueryPort actors;
    private final IdempotentCommandRepository idempotency;
    private final NotificationApplicationService notifications;
    private final SocialOperationSettings settings;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public CommentApplicationService(CommentRepository comments, ContentAccessQueryPort contentAccess,
                                     SocialActorQueryPort actors, IdempotentCommandRepository idempotency,
                                     NotificationApplicationService notifications,
                                     SocialOperationSettings settings, TimeProvider time,
                                     UnitOfWork unitOfWork) {
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /**
     * 评论视图。
     *
     * @param body 已按"内容决策 + 评论状态"三层语义处理过的文本
     * @param denied 该条评论是否因内容策略被丢弃（列表里通常整条不出现）
     */
    public record CommentView(PublicId commentId, PublicId contentId, PublicId parentId, PublicId rootId,
                              String body, PublicId exposedAuthorId, String authorHandle, boolean maskedAuthor,
                              CommentStatus status, boolean denied, ErrorCode denial, int replyCount,
                              java.time.Instant createdAt) {

        public CommentView {
            if (!denied && body == null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "评论视图缺少正文文本");
            }
            if (denied && exposedAuthorId != null) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "被拒评论不得披露作者标识");
            }
        }
    }

    // ------------------------------------------------------------------ 发表

    public CommentView post(SocialCommandContext ctx, PublicId contentId, String body, boolean anonymous) {
        return write(ctx, contentId, null, body, anonymous, ContentInteractionVerb.COMMENT);
    }

    public CommentView reply(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId, String body,
                             boolean anonymous) {
        if (parentCommentId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("回复必须指定被回复的评论");
        }
        return write(ctx, contentId, parentCommentId, body, anonymous, ContentInteractionVerb.REPLY);
    }

    /**
     * 楼中楼回复的 REST 入口（契约 {@code POST /api/v2/comments/{id}/replies}）：
     * 路径里只有父评论 ID，内容 ID 由父评论事实反查——由客户端提交内容 ID 会引入
     * "评论挂在 A 内容下、父评论属于 B 内容"的伪造面。
     */
    public CommentView replyTo(SocialCommandContext ctx, PublicId parentCommentId, String body, boolean anonymous) {
        Comment parent = load(parentCommentId);
        return reply(ctx, parent.contentId(), parent.id(), body, anonymous);
    }

    private CommentView write(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId, String body,
                              boolean anonymous, ContentInteractionVerb verb) {
        return unitOfWork.inTransaction(
                () -> writeInTx(ctx, contentId, parentCommentId, body, anonymous, verb));
    }

    /**
     * 发表/回复整链（幂等占有 + 评论 + 父评论计数 + 通知镜像）一个工作单元：
     * 异常时整体回滚，占有行随之消失——原先的 catch+abandon 手工补偿被回滚取代。
     */
    private CommentView writeInTx(SocialCommandContext ctx, PublicId contentId, PublicId parentCommentId,
                                  String body, boolean anonymous, ContentInteractionVerb verb) {
        long contentTenant = contentAccess.tenantOf(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论内容不存在或已删除"));
        // 评论只能落在当前安全租户的内容下：跨校评论会让"哪所学校的策略生效"变成二义问题。
        ctx.tenant().requireSameTenant(contentTenant);
        AccessDecision decision = contentAccess.decideInteract(ctx.viewerAccess(), contentId, verb);
        if (!decision.allowed()) {
            // 读不到正文的人不允许评论：否则评论区变成"绕过闸门看内容是否存在"的探针。
            throw new V2Exception(decision.errorCodeOrDefault(), "当前身份不能在该内容下发言");
        }
        if (contentAccess.deleted(contentId)) {
            throw ErrorCode.CONTENT_DELETED.of("内容已删除，不能再评论");
        }
        AuthorSnapshot author = actors.findActor(ctx.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论者不存在"));
        if (!author.active()) {
            throw new V2Exception(ErrorCode.ACCOUNT_DISABLED, "账号已停用，不能发表评论");
        }

        String action = "comment." + verb.name().toLowerCase() + ":" + contentId.value();
        String scope = ctx.scopedKey(action);
        CommentView replayed = replayOf(scope, ctx);
        if (replayed != null) {
            return replayed;
        }
        idempotency.requireProceed(idempotency.start(scope, ctx.actorId(), action));
        PublicId pseudonym = anonymous ? actors.pseudonymFor(ctx.actorId(), ctx.tenantId()) : null;
        VerificationStatus frozen = ctx.verification();
        Comment comment;
        if (parentCommentId == null) {
            comment = Comment.post(PublicId.random(), contentId, ctx.tenantId(), ctx.actorId(), anonymous,
                    pseudonym, frozen, body, time.now());
            comments.insert(comment);
        } else {
            Comment parent = load(parentCommentId);
            if (!parent.contentId().equals(contentId)) {
                throw ErrorCode.VALIDATION_FAILED.of("被回复的评论不属于该内容");
            }
            comment = Comment.reply(parent, PublicId.random(), ctx.actorId(), anonymous, pseudonym, frozen, body,
                    time.now());
            comments.insert(comment);
            long expectedParentLock = parent.lockVersion();
            parent.recordReply(time.now());
            comments.update(parent, expectedParentLock);
        }
        idempotency.complete(scope, comment.id().value());
        notifyAuthors(ctx, contentId, comment);
        return view(comment, decision, author);
    }

    // ------------------------------------------------------------------ 读取

    /**
     * 评论线（顶层 + 楼中楼预览）。
     *
     * <p>无权时整线丢弃且<b>不返回游标</b>：返回游标等于告诉调用方"下面还有内容"，
     * 那本身就是被保护的信息。
     */
    public CursorPage<CommentView> thread(ViewerAccess viewer, PublicId contentId, String cursor, int limit) {
        AccessDecision decision = contentAccess.decideRead(viewer, contentId);
        if (!decision.allowed()) {
            return CursorPage.empty();
        }
        CursorPage<Comment> page = comments.topLevelOf(contentId, cursor,
                settings.clamp(limit, settings.commentPageSize()));
        List<CommentView> views = new ArrayList<>(page.items().size());
        for (Comment comment : page.items()) {
            views.add(view(comment, decision, null));
        }
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    /** 楼中楼分页：与顶层同一决策，一次判定后逐条只处理评论自身状态。 */
    public CursorPage<CommentView> replies(ViewerAccess viewer, PublicId contentId, PublicId rootCommentId,
                                           String cursor, int limit) {
        AccessDecision decision = contentAccess.decideRead(viewer, contentId);
        if (!decision.allowed()) {
            return CursorPage.empty();
        }
        CursorPage<Comment> page = comments.repliesOf(rootCommentId, cursor,
                settings.clamp(limit, settings.replyPageSize()));
        List<CommentView> views = new ArrayList<>(page.items().size());
        for (Comment comment : page.items()) {
            views.add(view(comment, decision, null));
        }
        return new CursorPage<>(List.copyOf(views), page.nextCursor(), page.hasMore());
    }

    public CommentView single(ViewerAccess viewer, PublicId commentId) {
        Comment comment = load(commentId);
        AccessDecision decision = contentAccess.decideRead(viewer, comment.contentId());
        return view(comment, decision, null);
    }

    // ------------------------------------------------------------------ 治理

    public void delete(SocialCommandContext ctx, PublicId commentId) {
        Comment comment = load(commentId);
        ctx.tenant().requireSameTenant(comment.tenantId());
        AccessDecision decision = contentAccess.decideRead(ctx.viewerAccess(), comment.contentId());
        if (!decision.allowed() && !ctx.actorId().equals(comment.authorId())) {
            throw new V2Exception(decision.errorCodeOrDefault(), "无权处理该评论");
        }
        long expected = comment.lockVersion();
        comment.softDelete(ctx.actorId(), time.now());
        comments.update(comment, expected);
    }

    /** 版主删除：不要求"能读正文"，但必须同校，避免跨校治理。 */
    public void hideByModeration(SocialCommandContext ctx, PublicId commentId, String reason) {
        if (!ctx.administrative()) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "需要管理权限");
        }
        if (reason == null || reason.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("治理动作必须记录理由");
        }
        Comment comment = load(commentId);
        ctx.tenant().requireSameTenant(comment.tenantId());
        long expected = comment.lockVersion();
        comment.hideByModeration(time.now());
        comments.update(comment, expected);
    }

    /**
     * 举报联动折叠：只改可见性，事实与原文都保留，供申诉与审计。
     *
     * <p>与 {@link #hideByModeration} 同样要求同校——治理动作（含被举报阈值顺带触发的这一次）
     * 不能跨校改写别人的评论。
     */
    public void foldByReport(SocialCommandContext ctx, PublicId commentId) {
        Comment comment = load(commentId);
        ctx.tenant().requireSameTenant(comment.tenantId());
        if (!comment.readableByReaders()) {
            return;
        }
        long expected = comment.lockVersion();
        comment.hideByReport(time.now());
        comments.update(comment, expected);
    }

    /** 解除举报折叠：同样把住同校，否则一条别校的举报 ID 就能把别人被折叠的评论放出来。 */
    public void unfold(SocialCommandContext ctx, PublicId commentId) {
        Comment comment = load(commentId);
        ctx.tenant().requireSameTenant(comment.tenantId());
        if (comment.status() != CommentStatus.HIDDEN_BY_REPORT) {
            return;
        }
        long expected = comment.lockVersion();
        comment.restoreVisibility(time.now());
        comments.update(comment, expected);
    }

    public long countOf(PublicId contentId) {
        return comments.countOf(contentId);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 通知内容作者与被回复者。
     *
     * <p>这里<b>不传正文</b>：通知里能出现什么文本，由收件人自己的权限在渲染时决定
     * （见 {@code NotificationApplicationService#render}）。
     */
    private void notifyAuthors(SocialCommandContext ctx, PublicId contentId, Comment comment) {
        contentAccess.ownerForNotification(contentId).ifPresent(owner -> notifications.issue(new NotificationApplicationService.Issuance(
                owner, ctx.actorId(), comment.isTopLevel() ? Notification.NotificationAction.COMMENT
                        : Notification.NotificationAction.REPLY,
                comment.isTopLevel() ? Notification.NotificationTargetType.CONTENT
                        : Notification.NotificationTargetType.COMMENT,
                comment.isTopLevel() ? contentId : comment.parentId(), contentId, ctx.tenantId(),
                comment.id().value(), comment.exposedAuthorId())));
        if (comment.parentId() != null) {
            // 被回复者单独通知：与"内容作者收到评论通知"是两条事实，幂等键里的 targetId 不同，不会互相吞掉。
            comments.findById(comment.parentId()).ifPresent(parent -> notifications.issue(
                    new NotificationApplicationService.Issuance(parent.authorId(), ctx.actorId(),
                            Notification.NotificationAction.REPLY, Notification.NotificationTargetType.COMMENT,
                            comment.id(), contentId, ctx.tenantId(), comment.id().value() + ":reply",
                            comment.exposedAuthorId())));
        }
    }

    private CommentView view(Comment comment, AccessDecision decision, AuthorSnapshot snapshot) {
        if (!decision.allowed()) {
            return new CommentView(comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                    AccessDecision.MASKED_EXCERPT, null, null, true, comment.status(), true,
                    decision.errorCodeOrDefault(), comment.replyCount(), comment.createdAt());
        }
        boolean masked = comment.anonymous() || decision.maskAuthor();
        PublicId exposed = masked ? comment.exposedAuthorId() : comment.authorId();
        String handle = masked ? "认证用户"
                : (snapshot != null ? snapshot.handle() : comment.exposedAuthorId().value().substring(0, 8));
        return new CommentView(comment.id(), comment.contentId(), comment.parentId(), comment.rootId(),
                comment.visibleBody(decision), exposed, handle, masked, comment.status(), false, null,
                comment.replyCount(), comment.createdAt());
    }

    private Comment load(PublicId commentId) {
        return comments.findById(commentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在: " + commentId));
    }

    private CommentView replayOf(String scope, SocialCommandContext ctx) {
        return idempotency.existingResult(scope)
                .map(ref -> {
                    Comment comment = load(PublicId.parse(ref));
                    if (!comment.authorId().equals(ctx.actorId())) {
                        throw new V2Exception(ErrorCode.IDEMPOTENT_KEY_REUSED, "幂等键被复用于其他评论");
                    }
                    AccessDecision decision = contentAccess.decideRead(ctx.viewerAccess(), comment.contentId());
                    return view(comment, decision, null);
                })
                .orElse(null);
    }
}
