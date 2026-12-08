package com.feige.v2.social.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.domain.FollowFact;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.ProfileAccess;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.social.port.UserProfilePrivacyPort;

/**
 * 关注用例。
 *
 * <p>主页可见性、在线状态、历史足迹的判定全部经 {@link UserProfilePrivacyPort} 在服务端完成：
 * 列表接口先按目标用户的隐私取一次结论，再对"每个被展示的人"各取一次结论——
 * 关注列表会披露"谁关注了谁"，因此 follower 自己的隐私也必须参与过滤。
 */
public final class FollowApplicationService {
    private com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort decisions) {
        actionDecisions = java.util.Objects.requireNonNull(decisions);
    }

    private final FollowRepository follows;
    private final UserProfilePrivacyPort privacy;
    private final ProfilePrivacySettingsPort privacySettings;
    private final SocialActorQueryPort actors;
    private final NotificationApplicationService notifications;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    // 可选（关注/取关埋点）：默认 noop，纯社交单测环境零感知；生产装配期由 bootstrap 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配期由 bootstrap 在 compose 后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    public FollowApplicationService(FollowRepository follows, UserProfilePrivacyPort privacy,
                                    ProfilePrivacySettingsPort privacySettings, SocialActorQueryPort actors,
                                    NotificationApplicationService notifications,
TimeProvider time, UnitOfWork unitOfWork) {
        this.follows = Objects.requireNonNull(follows, "follows");
        this.privacy = Objects.requireNonNull(privacy, "privacy");
        this.privacySettings = Objects.requireNonNull(privacySettings, "privacySettings");
        this.actors = Objects.requireNonNull(actors, "actors");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** @param replay 已存在生效关系：不重复计数、不重复通知 */
    public record FollowResult(boolean created, boolean replay, PublicId followerId, PublicId followeeId) {
    }

    /**
     * 契约 {@code Follow} 条目：对方公开标识 + 关系发生时间 + 查看者关注态，
     * 隐私过滤后再补充展示信息。{@code viewerFollows} 供粉丝列表显示真实的
     * 「回关/已关注」初始状态（走查 2026-11-27：此前契约不带该字段，前端只能会话内本地标记，
     * 重进页面已回关的粉丝又显示「回关」——旧实现失真场景）。
     */
    public record FollowEntry(PublicId userId, String handle, VerificationStatus verification,
                              java.time.Instant followedAt, boolean viewerFollows) {
    }

    /** 契约 {@code FollowState}：当前关系结论，{@code followedAt} 仅在生效关系存在时非空。 */
    public record FollowStateView(PublicId targetUserId, boolean following, java.time.Instant followedAt) {
    }

    public FollowResult follow(SocialCommandContext ctx, PublicId followeeId, String source) {
        if (actionDecisions != null) actionDecisions.require(ctx.tenant(), null, followeeId,
                com.feige.v2.contracts.access.BusinessAction.FORUM_FOLLOW_AUTHOR);
        return unitOfWork.inTransaction(() -> followInTx(ctx, followeeId, source));
    }

    private FollowResult followInTx(SocialCommandContext ctx, PublicId followeeId, String source) {
        if (ctx.actorId().equals(followeeId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能关注自己");
        }
        ProfileAccess access = privacy.accessOf(ctx.viewerAccess(), followeeId);
        if (!access.followAllowed()) {
            throw new V2Exception(access.denial() == null ? ErrorCode.ACCESS_DENIED : access.denial(),
                    "不允许关注该用户");
        }
        FollowFact candidate = FollowFact.follow(PublicId.random(), ctx.actorId(), followeeId, ctx.tenantId(),
                time.now(), source);
        Optional<FollowFact> inserted = follows.insertIfNew(candidate);
        if (inserted.isEmpty()) {
            // 幂等重放：关系已存在，同样是一次成功的关注请求。
            metrics.followAction("follow", "success");
            return new FollowResult(false, true, ctx.actorId(), followeeId);
        }
        notifications.issue(new NotificationApplicationService.Issuance(followeeId, ctx.actorId(),
                Notification.NotificationAction.FOLLOW, Notification.NotificationTargetType.USER, ctx.actorId(),
                null, ctx.tenantId(), "follow:" + ctx.actorId().value() + ":" + followeeId.value(), ctx.actorId()));
        metrics.followAction("follow", "success");
        return new FollowResult(true, false, ctx.actorId(), followeeId);
    }

    /** 取关写历史事实而不是删除：FRIENDS_ONLY 的可见集合必须能回溯到某一刻是谁构成的。 */
    public boolean unfollow(SocialCommandContext ctx, PublicId followeeId) {
        return unitOfWork.inTransaction(() -> unfollowInTx(ctx, followeeId));
    }

    private boolean unfollowInTx(SocialCommandContext ctx, PublicId followeeId) {
        FollowFact active = follows.findActive(ctx.actorId(), followeeId).orElse(null);
        if (active == null) {
            return false;
        }
        follows.update(active.followId(), active.unfollow(time.now()));
        metrics.followAction("unfollow", "success");
        return true;
    }

    /**
     * 关注或取关并返回当前关系状态（契约 {@code POST /api/v2/follows}）。
     *
     * <p>重复关注是幂等重放：返回 {@code following=true} 与首次关注时间，不产生第二条事实、不重复通知。
     */
    public FollowStateView setFollow(SocialCommandContext ctx, PublicId targetUserId, boolean follow) {
        if (!follow) {
            unfollow(ctx, targetUserId);
            return new FollowStateView(targetUserId, false, null);
        }
        follow(ctx, targetUserId, null);
        Instant followedAt = follows.findActive(ctx.actorId(), targetUserId)
                .map(FollowFact::createdAt)
                .orElse(null);
        return new FollowStateView(targetUserId, true, followedAt);
    }

    /**
     * 关注/粉丝列表的契约条目（GET /api/v2/follows）。
     *
     * <p>{@link #following} / {@link #followers} 只回 ID（扇出与可见性判定用同一口径），
     * REST 出口需要 handle / 认证状态，因此在隐私过滤之后按 ID 补齐展示信息：
     * 被隐私过滤掉的人不查账号快照，避免"看不见但仍被枚举"。
     */
    /**
     * 关注/粉丝列表 + 关系总数（契约 {@code FollowListResponse.total}，论坛审查 2026-10-12 P3-8）。
     *
     * <p>{@code total} 是<b>关系的真实总数</b>（按生效事实 COUNT），<b>不等于本页或可翻页的条目数</b>：
     * 隐私设置不可见的人会在下面被跳过、不出现在 items 里，但关系仍然存在，故仍计入 total。
     * 反过来也别拿 items.size() 当总数——那正是此前主页"关注数"超过一页就恒显示 "99+" 的原因。
     */
    public record FollowListResult(List<FollowEntry> items, String nextCursor, boolean hasMore, long total) {

        /** 防御性拷贝：分页结果是只读快照（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public FollowListResult {
            items = List.copyOf(items);
        }

        @Override
        public List<FollowEntry> items() {
            return List.copyOf(items);
        }
    }

    public FollowListResult entries(ViewerAccess viewer, PublicId targetId, boolean followers, String cursor,
                                    int limit) {
        privacy.accessOf(viewer, targetId).requireProfileVisible();
        // P1-32：关注列表披露"谁关注了谁"，目标用户关闭公开后除本人与管理员外一律拒绝。
        // 缺设置行按领域默认（公开）放行——存量用户不因一次上线突然失去可见性。
        if (!targetId.equals(viewer.actorId()) && !viewer.administrative()
                && !showFollowingList(viewer.activeTenantId(), targetId)) {
            throw ErrorCode.ACCESS_DENIED.of("对方未公开关注列表");
        }
        CursorPage<FollowFact> page = followers
                ? follows.followersOf(targetId, viewer.activeTenantId(), cursor, Math.min(limit, 100))
                : follows.followingOf(targetId, viewer.activeTenantId(), cursor, Math.min(limit, 100));
        long total = followers
                ? follows.countActiveFollowers(targetId, viewer.activeTenantId())
                : follows.countActiveFollowing(targetId, viewer.activeTenantId());
        List<FollowEntry> entries = new ArrayList<>(page.items().size());
        List<FollowFact> visible = new ArrayList<>(page.items().size());
        List<PublicId> candidates = new ArrayList<>(page.items().size());
        for (FollowFact fact : page.items()) {
            PublicId candidate = followers ? fact.followerId() : fact.followeeId();
            if (!candidate.equals(viewer.actorId())
                    && !privacy.accessOf(viewer, candidate).profileVisible()) {
                continue;
            }
            visible.add(fact);
            candidates.add(candidate);
        }
        // viewerFollows：一次集合查询批量判定查看者对本页候选的生效关注（不在循环里逐个 findActive），
        // 粉丝列表据此还原「回关/已关注」的真实初始状态；条目即查看者本人时不在集合内（恒 false，不能关注自己）。
        java.util.Set<PublicId> followedByViewer = candidates.isEmpty()
                ? java.util.Set.of()
                : follows.followingAmong(viewer.actorId(), candidates, viewer.activeTenantId());
        for (int i = 0; i < visible.size(); i++) {
            FollowFact fact = visible.get(i);
            PublicId candidate = candidates.get(i);
            Optional<AuthorSnapshot> snapshot = actors.findActor(candidate);
            entries.add(new FollowEntry(candidate,
                    snapshot.map(actor -> actor.handle()).orElse(candidate.value().substring(0, 8)),
                    snapshot.map(actor -> actor.verification()).orElse(VerificationStatus.UNVERIFIED),
                    fact.createdAt(),
                    followedByViewer.contains(candidate)));
        }
        return new FollowListResult(List.copyOf(entries), page.nextCursor(), page.hasMore(), total);
    }

    private boolean showFollowingList(long tenantId, PublicId targetId) {
        return privacySettings.find(tenantId, targetId)
                .map(ProfilePrivacySettings::showFollowingList)
                .orElseGet(() -> ProfilePrivacySettings.defaults().showFollowingList());
    }

    public CursorPage<PublicId> followers(ViewerAccess viewer, PublicId targetId, long tenantId, String cursor,
                                          int limit) {
        privacy.accessOf(viewer, targetId).requireProfileVisible();
        CursorPage<FollowFact> page = follows.followersOf(targetId, tenantId, cursor, Math.min(limit, 100));
        return filterVisible(page, viewer, FollowFact::followerId);
    }

    public CursorPage<PublicId> following(ViewerAccess viewer, PublicId targetId, long tenantId, String cursor,
                                          int limit) {
        privacy.accessOf(viewer, targetId).requireProfileVisible();
        CursorPage<FollowFact> page = follows.followingOf(targetId, tenantId, cursor, Math.min(limit, 100));
        return filterVisible(page, viewer, FollowFact::followeeId);
    }

    public boolean isFollowing(PublicId followerId, PublicId followeeId) {
        return follows.findActive(followerId, followeeId).isPresent();
    }

    /** 契约 {@code UserRelationship}：读者 → 目标的关注聚合（通知行/名片卡关注按钮初始态与互关文案）。 */
    public record RelationshipView(PublicId targetUserId, boolean following, boolean followedBy,
                                   boolean mutualFollow, long followersCount) {
    }

    /** 关系聚合读（GET /users/{id}/relationship）：无副作用读，粉丝数为真实计数。 */
    public RelationshipView relationship(ViewerAccess viewer, PublicId targetUserId) {
        if (viewer.actorId().equals(targetUserId)) {
            // 自见自：方向性结论无意义恒 false，粉丝数仍真实返回（主页计数同口径）。
            return new RelationshipView(targetUserId, false, false, false,
                    follows.countActiveFollowers(targetUserId, viewer.activeTenantId()));
        }
        boolean following = follows.findActive(viewer.actorId(), targetUserId).isPresent();
        boolean followedBy = follows.findActive(targetUserId, viewer.actorId()).isPresent();
        return new RelationshipView(targetUserId, following, followedBy, following && followedBy,
                follows.countActiveFollowers(targetUserId, viewer.activeTenantId()));
    }

    /** 读者对候选操作者的生效关注集合（通知 {@code actors[].following} 批量初始态）。 */
    public java.util.Set<PublicId> followingAmong(ViewerAccess viewer, List<PublicId> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return java.util.Set.of();
        }
        return follows.followingAmong(viewer.actorId(), candidates, viewer.activeTenantId());
    }

    /** 在线状态与历史足迹同处一个隐私结论里：只在这里判一次，接口与展示共用。 */
    public boolean onlineVisibleTo(ViewerAccess viewer, PublicId targetId) {
        return privacy.accessOf(viewer, targetId).onlineVisible();
    }

    public void recordVisit(ViewerAccess viewer, PublicId targetId) {
        ProfileAccess access = privacy.accessOf(viewer, targetId);
        if (access.historyVisible()) {
            privacy.recordVisit(viewer, targetId);
        }
    }

    private CursorPage<PublicId> filterVisible(CursorPage<FollowFact> page, ViewerAccess viewer,
                                               java.util.function.Function<FollowFact, PublicId> pick) {
        List<PublicId> ids = new ArrayList<>();
        for (FollowFact fact : page.items()) {
            PublicId candidate = pick.apply(fact);
            if (candidate.equals(viewer.actorId())
                    || privacy.accessOf(viewer, candidate).profileVisible()) {
                ids.add(candidate);
            }
        }
        return new CursorPage<>(List.copyOf(ids), page.nextCursor(), page.hasMore());
    }
}
