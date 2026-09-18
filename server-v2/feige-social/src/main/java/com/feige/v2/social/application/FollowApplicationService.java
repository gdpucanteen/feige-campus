package com.feige.v2.social.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.FollowFact;
import com.feige.v2.social.domain.Notification;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.ProfileAccess;
import com.feige.v2.social.port.UserProfilePrivacyPort;

/**
 * 关注用例。
 *
 * <p>主页可见性、在线状态、历史足迹的判定全部经 {@link UserProfilePrivacyPort} 在服务端完成：
 * 列表接口先按目标用户的隐私取一次结论，再对"每个被展示的人"各取一次结论——
 * 关注列表会披露"谁关注了谁"，因此 follower 自己的隐私也必须参与过滤。
 */
public final class FollowApplicationService {

    private final FollowRepository follows;
    private final UserProfilePrivacyPort privacy;
    private final NotificationApplicationService notifications;
    private final TimeProvider time;

    public FollowApplicationService(FollowRepository follows, UserProfilePrivacyPort privacy,
                                    NotificationApplicationService notifications, TimeProvider time) {
        this.follows = Objects.requireNonNull(follows, "follows");
        this.privacy = Objects.requireNonNull(privacy, "privacy");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** @param replay 已存在生效关系：不重复计数、不重复通知 */
    public record FollowResult(boolean created, boolean replay, PublicId followerId, PublicId followeeId) {
    }

    public FollowResult follow(SocialCommandContext ctx, PublicId followeeId, String source) {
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
            return new FollowResult(false, true, ctx.actorId(), followeeId);
        }
        notifications.issue(new NotificationApplicationService.Issuance(followeeId, ctx.actorId(),
                Notification.NotificationAction.FOLLOW, Notification.NotificationTargetType.USER, ctx.actorId(),
                null, ctx.tenantId(), "follow:" + ctx.actorId().value() + ":" + followeeId.value(), ctx.actorId()));
        return new FollowResult(true, false, ctx.actorId(), followeeId);
    }

    /** 取关写历史事实而不是删除：FRIENDS_ONLY 的可见集合必须能回溯到某一刻是谁构成的。 */
    public boolean unfollow(SocialCommandContext ctx, PublicId followeeId) {
        FollowFact active = follows.findActive(ctx.actorId(), followeeId).orElse(null);
        if (active == null) {
            return false;
        }
        follows.update(active.followId(), active.unfollow(time.now()));
        return true;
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
