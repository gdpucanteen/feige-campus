package com.feige.v2.social.application;

import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ReactionRepository;

/**
 * 反应（点赞/收藏/转发/感谢）用例。
 *
 * <p>计数只由事实表推导：一次动作 = 一条事实，幂等键唯一索引挡住并发重复，
 * 所以"点两下加两个"在数据层就不成立。取消反应追加一条 revoked 事实，历史仍可回放。
 *
 * <p>反应必须"读得到才做得到"：允许对被策略隐藏的内容点赞，等于把计数当内容存在性探针。
 */
public final class ReactionApplicationService {

    private final ReactionRepository reactions;
    private final CommentRepository comments;
    private final ContentAccessQueryPort contentAccess;
    private final NotificationApplicationService notifications;
    private final TimeProvider time;

    public ReactionApplicationService(ReactionRepository reactions, CommentRepository comments,
                                      ContentAccessQueryPort contentAccess,
                                      NotificationApplicationService notifications, TimeProvider time) {
        this.reactions = Objects.requireNonNull(reactions, "reactions");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** @param created false 表示幂等重放（已有生效事实），此时计数不变 */
    public record Result(boolean created, ReactionKind kind, PublicId targetId, long tally,
                         String scopedIdempotencyKey) {
    }

    /**
     * @param folderId 仅 {@link ReactionKind#FAVORITE} 需要；其余类型必须为 null（由 Reaction 构造期校验）
     */
    public Result react(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                        ReactionKind kind, PublicId folderId) {
        Facts facts = resolve(ctx, targetId, targetType, kind);
        facts.requireAllowed("当前身份不能对该目标作出反应");
        ctx.tenant().requireSameTenant(facts.tenantId());
        String scope = ctx.scopedKey("react:" + kind.name().toLowerCase() + ":" + targetId.value());
        Optional<Reaction> inserted = reactions.insertIfNew(Reaction.apply(PublicId.random(), targetId, targetType,
                ctx.tenant(), facts.tenantId(), ctx.actorId(), kind, folderId, scope, time.now()));
        if (inserted.isEmpty()) {
            // 重复提交：不新增事实、不累加计数，但按首次结果返回成功，客户端可安全重试。
            return new Result(false, kind, targetId, reactions.tally(targetId, targetType, kind), scope);
        }
        notifyOwner(ctx, facts, kind, targetId, targetType);
        return new Result(true, kind, targetId, reactions.tally(targetId, targetType, kind), scope);
    }

    /** 取消反应：没有生效记录时返回 false，不产生负数计数。 */
    public boolean cancel(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                          ReactionKind kind) {
        Facts facts = resolve(ctx, targetId, targetType, kind);
        facts.requireAllowed("当前身份不能撤销该反应");
        ctx.tenant().requireSameTenant(facts.tenantId());
        Optional<Reaction> active = reactions.findByTargetAndActor(targetId, targetType, ctx.actorId(), kind);
        if (active.isEmpty()) {
            return false;
        }
        return reactions.revoke(targetId, targetType, ctx.actorId(), kind, active.get().revoked(time.now()));
    }

    public long tally(PublicId targetId, ReactionTargetType targetType, ReactionKind kind) {
        return reactions.tally(targetId, targetType, kind);
    }

    public boolean hasReacted(PublicId targetId, ReactionTargetType targetType, PublicId actorId, ReactionKind kind) {
        return reactions.findByTargetAndActor(targetId, targetType, actorId, kind).isPresent();
    }

    // ------------------------------------------------------------------ 内部

    private Facts resolve(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                          ReactionKind kind) {
        return switch (targetType) {
            case CONTENT -> contentFacts(ctx, targetId, kind);
            case COMMENT -> commentFacts(ctx, targetId, kind);
            // 用户主页的"点赞 TA"不指向任何正文，因此没有内容闸门可言；租户由会话上下文决定。
            case USER -> new Facts(ctx.tenantId(), true, null, targetId, null);
        };
    }

    private Facts contentFacts(SocialCommandContext ctx, PublicId contentId, ReactionKind kind) {
        long tenantId = contentAccess.tenantOf(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在或已删除"));
        AccessDecision decision = contentAccess.decideInteract(ctx.viewerAccess(), contentId, verbOf(kind));
        return new Facts(tenantId, decision.allowed(), decision.errorCodeOrDefault(),
                decision.allowed() ? contentAccess.ownerForNotification(contentId).orElse(null) : null, contentId);
    }

    private Facts commentFacts(SocialCommandContext ctx, PublicId commentId, ReactionKind kind) {
        Comment comment = comments.findById(commentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在"));
        AccessDecision decision = contentAccess.decideInteract(ctx.viewerAccess(), comment.contentId(),
                verbOf(kind));
        return new Facts(comment.tenantId(), decision.allowed(), decision.errorCodeOrDefault(),
                decision.allowed() ? comment.authorId() : null, comment.contentId());
    }

    private static ContentInteractionVerb verbOf(ReactionKind kind) {
        return switch (kind) {
            case FAVORITE -> ContentInteractionVerb.COLLECT;
            case REPOST -> ContentInteractionVerb.REPOST;
            case REPORT -> ContentInteractionVerb.REPORT;
            default -> ContentInteractionVerb.REACT;
        };
    }

    private void notifyOwner(SocialCommandContext ctx, Facts facts, ReactionKind kind, PublicId targetId,
                             ReactionTargetType targetType) {
        if (facts.ownerId() == null || facts.ownerId().equals(ctx.actorId())) {
            return;
        }
        notifications.issue(new NotificationApplicationService.Issuance(facts.ownerId(), ctx.actorId(),
                actionOf(kind),
                targetType == ReactionTargetType.CONTENT ? Notification.NotificationTargetType.CONTENT
                        : Notification.NotificationTargetType.COMMENT,
                targetId, facts.contentId(), facts.tenantId(),
                "react:" + ctx.actorId().value() + ":" + kind + ":" + targetId.value(), ctx.actorId()));
    }

    /** 收藏与转发是私人动作，不通知作者，避免"谁收藏了我"成为隐私泄漏。 */
    private static Notification.NotificationAction actionOf(ReactionKind kind) {
        return switch (kind) {
            case LIKE -> Notification.NotificationAction.LIKE;
            case THANKS -> Notification.NotificationAction.LIKE;
            case REPOST -> Notification.NotificationAction.REPOST;
            default -> throw new V2Exception(ErrorCode.VALIDATION_FAILED, kind + " 不产生通知");
        };
    }

    /** @param ownerId 被反应对象的作者，仅服务端路由使用，不进入任何视图 */
    private record Facts(long tenantId, boolean allowed, ErrorCode denial, PublicId ownerId, PublicId contentId) {

        Facts {
            if (!allowed && ownerId != null) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "无权判定的结果里不得携带作者标识");
            }
        }

        void requireAllowed(String detail) {
            if (!allowed) {
                throw new V2Exception(denial == null ? ErrorCode.ACCESS_DENIED : denial, detail);
            }
        }
    }
}
