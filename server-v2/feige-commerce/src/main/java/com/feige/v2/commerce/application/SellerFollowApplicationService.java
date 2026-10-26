package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.commerce.port.SellerFollowRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 关注卖家用例（V117，P2-1）。
 *
 * <p>关系幂等：(follower_id, seller_id) 唯一约束兜底，重复关注返回已关注状态；
 * 取关硬删，重复取关同样 200。禁言/拉黑校验在控制器层通过 SocialBlockCheck 端口注入。
 */
public final class SellerFollowApplicationService {

    private final SellerFollowRepository follows;
    private final TimeProvider time;
    private final SocialBlockCheck blockCheck;

    public SellerFollowApplicationService(SellerFollowRepository follows, TimeProvider time,
                                          SocialBlockCheck blockCheck) {
        this.follows = Objects.requireNonNull(follows, "follows");
        this.time = Objects.requireNonNull(time, "time");
        this.blockCheck = Objects.requireNonNull(blockCheck, "blockCheck");
    }

    /** 关注卖家（幂等）。返回当前关注状态。 */
    public FollowState follow(ActiveTenant actor, PublicId sellerId) {
        Objects.requireNonNull(sellerId, "sellerId");
        if (actor.actorId().equals(sellerId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能关注自己");
        }
        blockCheck.requireNotBlocked(actor.tenantId(), actor.actorId(), sellerId);
        SellerFollowRepository.Record existing =
                follows.find(actor.actorId(), sellerId).orElse(null);
        if (existing == null) {
            existing = follows.upsert(actor.tenantId(), actor.actorId(), sellerId, time.now());
        }
        return new FollowState(sellerId.value(), true);
    }

    /** 取消关注（幂等）。返回当前关注状态。 */
    public FollowState unfollow(ActiveTenant actor, PublicId sellerId) {
        Objects.requireNonNull(sellerId, "sellerId");
        follows.remove(actor.actorId(), sellerId);
        return new FollowState(sellerId.value(), false);
    }

    /** 查询关注状态。 */
    public FollowState status(ActiveTenant actor, PublicId sellerId) {
        Objects.requireNonNull(sellerId, "sellerId");
        boolean followed = follows.find(actor.actorId(), sellerId).isPresent();
        return new FollowState(sellerId.value(), followed);
    }

    /** 我的关注卖家列表（分页）。 */
    public CursorPage<SellerCard> myFollowed(ActiveTenant actor, String cursor, int limit) {
        CursorPage<SellerFollowRepository.Record> page =
                follows.pageByFollower(actor.actorId(), actor.tenantId(), cursor, limit);
        List<SellerCard> items = page.items().stream()
                .map(row -> new SellerCard(row.sellerId().value(), row.createdAt()))
                .toList();
        return new CursorPage<>(items, page.nextCursor(), page.hasMore());
    }

    /** 批量关注状态（列表页 N+1 收口）。 */
    public Set<PublicId> followedAmong(ActiveTenant actor, List<PublicId> sellerIds) {
        if (sellerIds == null || sellerIds.isEmpty()) {
            return Set.of();
        }
        return follows.followedAmong(actor.actorId(), sellerIds, actor.tenantId());
    }

    // ------------------------------------------------------------------ 契约形状

    public record FollowState(String sellerId, boolean followed) {
    }

    public record SellerCard(String sellerId, Instant followedAt) {
    }

    /**
     * 社交关系校验端口（由装配层接 UserBlockApplicationService）。
     * 双向拉黑任一方向即拒绝关注——不能关注一个拉黑自己或自己拉黑的人。
     */
    @FunctionalInterface
    public interface SocialBlockCheck {
        void requireNotBlocked(long tenantId, PublicId actorId, PublicId targetId);
    }
}
