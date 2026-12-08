package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 卖家关注关系仓储端口（V117）。
 *
 * <p>关系幂等：(tenant_id, follower_id, seller_id) 唯一约束兜底。重复关注返回已存在事实；
 * 取关硬删行（二手关注没有"取关后可回溯"的产品需求）。
 */
public interface SellerFollowRepository {

    /** 关注：已存在则返回已存在行（幂等），否则插入新行。 */
    Record upsert(long tenantId, PublicId followerId, PublicId sellerId, Instant now);

    /** 取消关注：删除关系行。返回是否真的删了一行。 */
    boolean remove(long tenantId, PublicId followerId, PublicId sellerId);

    /** 查询当前租户内的关注状态。 */
    Optional<Record> find(long tenantId, PublicId followerId, PublicId sellerId);

    /** 我的关注卖家列表（分页，按 created_at 倒序）。 */
    CursorPage<Record> pageByFollower(PublicId followerId, long tenantId, String cursor, int limit);

    /** 批量查询当前用户对一组卖家的关注状态（列表页 N+1 收口）。 */
    java.util.Set<PublicId> followedAmong(PublicId followerId, List<PublicId> sellerIds, long tenantId);

    /** 关系行投影。 */
    record Record(PublicId id, long tenantId, PublicId followerId, PublicId sellerId, Instant createdAt) {
    }
}
