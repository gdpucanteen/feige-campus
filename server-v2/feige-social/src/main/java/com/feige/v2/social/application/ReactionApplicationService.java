package com.feige.v2.social.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.domain.Comment;
import com.feige.v2.social.domain.ContentInteractionVerb;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ReactionRepository;
import com.feige.v2.social.port.SecondhandListingVisibilityPort;

/**
 * 反应（点赞/收藏/转发/感谢）用例。
 *
 * <p>计数只由事实表推导：一次动作 = 一条事实，幂等键唯一索引挡住并发重复，
 * 所以"点两下加两个"在数据层就不成立。取消反应追加一条 revoked 事实，历史仍可回放。
 *
 * <p>反应必须"读得到才做得到"：允许对被策略隐藏的内容点赞，等于把计数当内容存在性探针。
 */
public final class ReactionApplicationService {
    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort decisions) {
        actionDecisions = java.util.Objects.requireNonNull(decisions);
    }

    private final ReactionRepository reactions;
    private final CommentRepository comments;
    private final ContentAccessQueryPort contentAccess;
    private final com.feige.v2.social.port.SocialActorQueryPort actors;
    private final SecondhandListingVisibilityPort listingVisibility;
    private final NotificationApplicationService notifications;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    // 可选（表态结果埋点）：默认 noop，纯社交单测环境零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配期由 bootstrap 在 compose 后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    // 可选（成长体系积分接线 2026-10-25）：点赞 +1（给出）/ 被点赞 +1（收到）。默认 noop。
    private volatile com.feige.v2.kernel.growth.GrowthEventPort growth =
            com.feige.v2.kernel.growth.GrowthEventPort.NOOP;

    /** 成长体系接线端口：装配期由 bootstrap 注入。 */
    public void setGrowthEventPort(com.feige.v2.kernel.growth.GrowthEventPort growth) {
        this.growth = growth == null ? com.feige.v2.kernel.growth.GrowthEventPort.NOOP : growth;
    }

    /** kind 标签只分 like / bookmark 两桶，其余档位（REPOST/AGREE 等）归 other。 */
    private static String metricKind(ReactionKind kind) {
        return switch (kind) {
            case LIKE -> "like";
            case FAVORITE -> "bookmark";
            default -> "other";
        };
    }

    public ReactionApplicationService(ReactionRepository reactions, CommentRepository comments,
                                      ContentAccessQueryPort contentAccess,
                                      com.feige.v2.social.port.SocialActorQueryPort actors,
                                      SecondhandListingVisibilityPort listingVisibility,
                                      NotificationApplicationService notifications,
                                      TimeProvider time, UnitOfWork unitOfWork) {
        this.reactions = Objects.requireNonNull(reactions, "reactions");
        this.comments = Objects.requireNonNull(comments, "comments");
        this.contentAccess = Objects.requireNonNull(contentAccess, "contentAccess");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.listingVisibility = Objects.requireNonNull(listingVisibility, "listingVisibility");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** @param created false 表示幂等重放（已有生效事实），此时计数不变 */
    public record Result(boolean created, ReactionKind kind, PublicId targetId, long tally,
                         String scopedIdempotencyKey) {
    }

    /**
     * 契约 {@code Reaction} 视图（POST /api/v2/reactions 的响应面）：
     * {@link Result} 只带业务结果不带事实 ID，而契约要求返回表态事实本身（id/createdAt），
     * 因此 REST 出口用本视图，内部协作继续用 {@link Result}。
     *
     * @param created false = 幂等重放：返回的是既有事实，计数与首次一致
     */
    public record ReactionFactView(PublicId reactionId, ReactionTargetType targetType, PublicId targetId,
                                   ReactionKind kind, long totalCounter, java.time.Instant createdAt,
                                   boolean created) {
    }

    /**
     * @param folderId 仅 {@link ReactionKind#FAVORITE} 需要；其余类型必须为 null（由 Reaction 构造期校验）
     */
    public Result react(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                        ReactionKind kind, PublicId folderId) {
        if (actionDecisions != null && (targetType == ReactionTargetType.CONTENT || targetType == ReactionTargetType.COMMENT)) {
            actionDecisions.require(ctx.tenant(), targetId, null, kind == ReactionKind.FAVORITE
                    ? com.feige.v2.contracts.access.BusinessAction.FORUM_FAVORITE
                    : com.feige.v2.contracts.access.BusinessAction.FORUM_REACT);
        }
        return unitOfWork.inTransaction(() -> reactInTx(ctx, targetId, targetType, kind, folderId));
    }

    private Result reactInTx(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                             ReactionKind kind, PublicId folderId) {
        AuthorSnapshot actor = actors.findActor(ctx.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("操作者不存在"));
        if (!actor.active()) {
            throw new V2Exception(ErrorCode.ACCOUNT_DISABLED, "账号已停用，不能操作");
        }
        if (actor.mutedNow(time.now())) {
            throw new V2Exception(ErrorCode.ACCOUNT_MUTED, actor.mutedMessage(time.now()));
        }
        if (targetType == ReactionTargetType.CONTENT || targetType == ReactionTargetType.COMMENT) {
            Comment comment = targetType == ReactionTargetType.COMMENT ? comments.findById(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在")) : null;
            if (comment != null && (!comment.status().visibleToReaders() || comment.anonymous()
                    || comment.parentId() != null && comments.findById(comment.rootId())
                            .filter(root -> root.status() != com.feige.v2.social.domain.CommentStatus.DELETED
                                    && !root.anonymous()).isEmpty())) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("评论不可见");
            }
            requireReadTarget(readerFor(ctx.viewerAccess()), comment == null ? targetId : comment.contentId(), comment);
        }
        Facts facts = resolve(ctx, targetId, targetType, kind);
        facts.requireAllowed("当前身份不能对该目标作出反应");
        ctx.tenant().requireSameTenant(facts.tenantId());
        String scope = ctx.scopedKey("react:" + kind.name().toLowerCase() + ":" + targetId.value());
        Optional<Reaction> inserted = reactions.insertIfNew(Reaction.apply(PublicId.random(), targetId, targetType,
                ctx.tenant(), facts.tenantId(), ctx.actorId(), kind, folderId, scope, time.now()));
        if (inserted.isEmpty()) {
            // 重复提交：不新增事实、不累加计数，但按首次结果返回成功，客户端可安全重试。
            metrics.reaction(metricKind(kind), "success");
            return new Result(false, kind, targetId, reactions.tally(targetId, targetType, kind), scope);
        }
        notifyOwner(ctx, facts, kind, targetId, targetType);
        // 成长体系：点赞事实首次落库才加分（inserted.isPresent() 即新事实；重复点赞走上面空分支）。
        // 取消点赞不回扣积分（与"点赞是一次性事实"口径一致，避免刷分/反刷分对冲）。
        if (kind == ReactionKind.LIKE) {
            growth.awardPoints(ctx.actorId(), "LIKE_GIVEN", "reaction:" + targetId.value());
            if (facts.ownerId() != null && !facts.ownerId().equals(ctx.actorId())) {
                growth.awardPoints(facts.ownerId(), "LIKE_RECEIVED", "reaction:" + targetId.value());
            }
        }
        metrics.reaction(metricKind(kind), "success");
        return new Result(true, kind, targetId, reactions.tally(targetId, targetType, kind), scope);
    }

    /** 取消反应：没有生效记录时返回 false，不产生负数计数。 */
    public boolean cancel(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                          ReactionKind kind) {
        return unitOfWork.inTransaction(() -> cancelInTx(ctx, targetId, targetType, kind));
    }

    private boolean cancelInTx(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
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

    /**
     * 取消收藏<b>不需要</b>在这里回扣收藏夹计数——别再补回来（论坛审查 2026-10-12 P2-3 更正）。
     *
     * <p>夹内计数不是存在 {@code favorite_folder} 上的冗余副本：该表<b>没有 item_count 列</b>
     * （V1 建表即如此），jOOQ 仓储的 {@code ITEM_COUNT} 是对 {@code favorite_item} 的
     * <b>实时子查询</b>。取消收藏时 {@code JooqReactionRepository.revoke} 会连带清掉
     * {@code favorite_item} 行（条目随事实撤销），计数因此自动回退——
     * 这是"计数只由事实派生"这条不变式在收藏夹上的体现。
     *
     * <p>曾在此处按 {@code FavoriteFolder.removeItem} + {@code update} 回扣过一次，实测为
     * <b>空操作</b>：{@code JooqFavoriteFolderRepository.update} 只写 name/visibility/version，
     * 聚合上的 itemCount 增量根本不落库；副作用是每次取消收藏多一条 UPDATE 并推进乐观锁版本，
     * 与并发改名撞车时会给出假的 409。故回退，并在这里留档防止后人照旧结论重加。
     */

    /**
     * 按事实 ID 撤回表态（契约 {@code DELETE /api/v2/reactions/{id}}）。
     *
     * <p>只能撤回<b>自己</b>的生效事实：按 (actorId, tenantId) 定位，别人的事实 ID 与不存在同样 404，
     * 不给探测者区分"存在但不属于你"的信号。撤回前的访问判定复用 {@link #cancel}。
     */
    public boolean cancelById(SocialCommandContext ctx, PublicId reactionId) {
        Reaction reaction = reactions.findActiveById(ctx.actorId(), ctx.tenantId(), reactionId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("表态不存在或已撤回"));
        return cancel(ctx, reaction.targetId(), reaction.targetType(), reaction.kind());
    }

    /**
     * 表态并返回契约视图（POST /api/v2/reactions）。
     *
     * <p>幂等重放时按首次事实返回：事实槽位（actor + target + kind）唯一，
     * {@code created=false} 也回填同一 id 与 createdAt，客户端重试拿到稳定结果。
     */
    public ReactionFactView apply(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                                  ReactionKind kind) {
        Result result = react(ctx, targetId, targetType, kind, null);
        Reaction fact = reactions.findByTargetAndActor(targetId, targetType, ctx.actorId(), kind)
                .orElseThrow(() -> ErrorCode.CONFLICT.of("表态事实在写入后不可追溯"));
        return new ReactionFactView(fact.reactionId(), targetType, targetId, kind, result.tally(),
                fact.createdAt(), result.created());
    }

    /** 目标的公开表态总数（{@code Comment.reactionCount} 等列表口径）：只累计公开计数型档位。 */
    public long totalCountOf(PublicId targetId, ReactionTargetType targetType) {
        long total = 0;
        for (ReactionKind kind : ReactionKind.values()) {
            if (kind.publicCountable()) {
                total += reactions.tally(targetId, targetType, kind);
            }
        }
        return total;
    }

    public long tally(PublicId targetId, ReactionTargetType targetType, ReactionKind kind) {
        return reactions.tally(targetId, targetType, kind);
    }

    public boolean hasReacted(PublicId targetId, ReactionTargetType targetType, PublicId actorId, ReactionKind kind) {
        return reactions.findByTargetAndActor(targetId, targetType, actorId, kind).isPresent();
    }

    // ------------------------------------------------------------------ 互动明细（作者可见）

    /** 互动明细行（契约 {@code ReactionActor}）：档位 + 操作者 + 时刻；handle 为注销/缺失时的 null。 */
    public record ReactionActorView(PublicId actorId, ReactionKind kind, String handle,
                                    java.time.Instant createdAt) {
    }

    /**
     * 目标的生效表态明细（Threads 式"谁赞过"）：<b>只有目标作者可读</b>。
     *
     * <p>表态计数是公开事实，但明细是社交图谱——对非作者开放等于把"谁在看/赞这篇内容"
     * 变成可枚举名单。目标不存在 404、存在而非作者 403，两个口径分开收口；
     * 租户口径与写入路径一致（跨租户一律拒绝）。
     */
    public com.feige.v2.kernel.pagination.CursorPage<ReactionActorView> pageOfActors(
            SocialCommandContext ctx, ReactionTargetType targetType, PublicId targetId,
            ReactionKind kind, String cursor, int limit) {
        long tenantId = tenantOf(targetType, targetId);
        ctx.tenant().requireSameTenant(tenantId);
        if (!ownerOf(targetType, targetId).equals(ctx.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("只有作者可以查看互动明细");
        }
        com.feige.v2.kernel.pagination.CursorPage<Reaction> page =
                reactions.pageOfTarget(targetId, targetType, kind, cursor, limit);
        List<ReactionActorView> items = page.items().stream().map(this::toActorView).toList();
        return new com.feige.v2.kernel.pagination.CursorPage<>(items, page.nextCursor(), page.hasMore());
    }

    private long tenantOf(ReactionTargetType targetType, PublicId targetId) {
        return switch (targetType) {
            case CONTENT -> contentAccess.tenantOf(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在或已删除"));
            case COMMENT -> comments.findById(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在")).tenantId();
            // LISTING/COURSE/USER 目标不提供互动明细（契约路径值域已限 CONTENT/COMMENT）；此处防御性收口
            case LISTING, COURSE, USER, DIRECT_MESSAGE -> throw ErrorCode.VALIDATION_FAILED.of("该目标类型不提供互动明细");
        };
    }

    private PublicId ownerOf(ReactionTargetType targetType, PublicId targetId) {
        return switch (targetType) {
            case CONTENT -> contentAccess.ownerForNotification(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在或已删除"));
            case COMMENT -> comments.findById(targetId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("评论不存在")).authorId();
            case LISTING, COURSE, USER, DIRECT_MESSAGE -> throw ErrorCode.VALIDATION_FAILED.of("该目标类型不提供互动明细");
        };
    }

    /** handle 用身份快照<b>当时</b>值：注销/缺失如实 null，不伪装成"认证用户"。 */
    private ReactionActorView toActorView(Reaction reaction) {
        String handle = actors.findActor(reaction.actorId())
                .map(com.feige.v2.contracts.identity.AuthorSnapshot::handle).orElse(null);
        return new ReactionActorView(reaction.actorId(), reaction.kind(), handle, reaction.createdAt());
    }

    // ------------------------------------------------------------------ 内部

    private Facts resolve(SocialCommandContext ctx, PublicId targetId, ReactionTargetType targetType,
                          ReactionKind kind) {
        return switch (targetType) {
            case CONTENT -> contentFacts(ctx, targetId, kind);
            case COMMENT -> commentFacts(ctx, targetId, kind);
            // 二手商品（V65 批次）：收藏 LISTING 目标的"读得到才做得到"——同租户 + ON_SALE + 未软删
            // 不可见即 404（目标不存在/不可见与收藏 CONTENT 的闸门同语义）。收藏不通知作者
            // （notifyOwner 对 FAVORITE 先行返回）， Facts 不携带卖家身份。
            case LISTING -> {
                if (!listingVisibility.visibleInTenant(ctx.tenantId(), targetId)) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在或已不可见");
                }
                yield new Facts(ctx.tenantId(), true, null, null, null);
            }
            // 用户主页的"点赞 TA"不指向任何正文，因此没有内容闸门可言；租户由会话上下文决定。
            // 但目标必须真实存在（B2）：零校验会让人给任意 UUID 点赞并给不存在的"作者"落通知。
            case USER -> {
                if (actors.findActor(targetId).isEmpty()) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("用户不存在");
                }
                yield new Facts(ctx.tenantId(), true, null, targetId, null);
            }
            // 课程目标（收藏目录值域）：课程域尚未落地，fail-closed 拒绝而不是零校验放行。
            case COURSE -> throw ErrorCode.VALIDATION_FAILED.of("该目标类型不提供互动明细");
            case DIRECT_MESSAGE -> throw ErrorCode.VALIDATION_FAILED.of("私信消息不能点赞、收藏或举报为普通内容");
        };
    }

    private Facts contentFacts(SocialCommandContext ctx, PublicId contentId, ReactionKind kind) {
        long tenantId = contentAccess.tenantOf(contentId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("内容不存在或已删除"));
        AccessDecision decision = contentAccess.decideInteract(ctx.viewerAccess(), contentId, verbOf(kind));
        return new Facts(tenantId, decision.allowed(), decision.errorCodeOrDefault(),
                decision.allowed() ? contentAccess.ownerForNotification(contentId).orElse(null) : null, contentId);
    }

    com.feige.v2.contracts.access.ActionDecisionPort.Reader readerFor(com.feige.v2.contracts.access.ViewerAccess viewer) {
        return actionDecisions == null ? (object, peer, actions) -> {} : actionDecisions.forReadPage(viewer.actionActor());
    }

    static void requireReadTarget(com.feige.v2.contracts.access.ActionDecisionPort.Reader reader,
                                  PublicId contentId, Comment comment) {
        reader.require(contentId, null, com.feige.v2.contracts.access.BusinessAction.FORUM_DETAIL);
        if (comment == null) return;
        reader.require(comment.rootId(), null, com.feige.v2.contracts.access.BusinessAction.FORUM_COMMENTS_READ);
        if (comment.parentId() != null) {
            reader.require(comment.id(), null, com.feige.v2.contracts.access.BusinessAction.FORUM_REPLIES_READ);
        }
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
        if (kind == ReactionKind.FAVORITE) {
            // 收藏不通知作者（口径见 actionOf 的注释）。这里必须**先跳过再算 action**：
            // actionOf 对 FAVORITE 是"抛错"而不是"返回 null"，先算就会让"收藏别人的内容"
            // 整笔事务回滚并对外报 400——收藏自己的能成、收藏别人的必失败，正是这个顺序错误。
            return;
        }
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
            case LIKE, AGREE, INSIGHTFUL, FUNNY, SAD, THANKS -> Notification.NotificationAction.LIKE;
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
