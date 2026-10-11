package com.feige.v2.social.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.FollowFact;

/**
 * 关注关系仓储端口。
 *
 * <p>同一对关系的生效事实唯一（(follower, followee, active) 索引）：重复关注返回已存在事实，
 * 不重复计数；取关写 {@code active=false} 的历史行而不是删除，FRIENDS_ONLY 的可见集合要可回溯。
 */
public interface FollowRepository {

    Optional<FollowFact> insertIfNew(FollowFact fact);

    Optional<FollowFact> findActive(PublicId followerId, PublicId followeeId);

    void update(PublicId followId, FollowFact updated);

    boolean connected(PublicId left, PublicId right);

    CursorPage<FollowFact> followersOf(PublicId targetId, long tenantId, String cursor, int limit);

    CursorPage<FollowFact> followingOf(PublicId targetId, long tenantId, String cursor, int limit);

    /** 扇出用：实现方必须限制批次并游标化。 */
    List<PublicId> followerIdsOf(PublicId targetId, int limit);

    /**
     * 读者对候选操作者的生效关注集合（通知行"关注/已关注"按钮初始态）：
     * 一次 IN 查询返回命中的 followee，候选里未关注的缺席。
     */
    java.util.Set<PublicId> followingAmong(PublicId followerId, List<PublicId> candidateIds, long tenantId);

    /** 目标的真实粉丝数（生效关系计数；关系聚合端点与会话名片卡口径）。 */
    long countActiveFollowers(PublicId targetId, long tenantId);

    /**
     * 目标真实关注的人数（生效关系计数；与 {@link #countActiveFollowers} 同口径）。
     *
     * <p>契约 {@code FollowListResponse.total} 需要它：此前列表响应不带总数，主页"关注数"只能
     * 按一页 items 长度近似，超过一页恒显示 "99+"（论坛审查 2026-10-12 P3-8）。
     */
    long countActiveFollowing(PublicId targetId, long tenantId);
}
