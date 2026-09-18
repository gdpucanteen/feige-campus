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
}
