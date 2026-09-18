package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 关注事实。
 *
 * <p>取关不是删除：{@code active=false} + 时间保留下来，才能解释"FRIENDS_ONLY 内容的可见集合
 * 在某一刻为什么变了"。关系变化同时要触发被关注方的缓存失效。
 */
public record FollowFact(PublicId followId, PublicId followerId, PublicId followeeId, long tenantId,
                         boolean active, Instant createdAt, Instant revokedAt, String source) {

    public FollowFact {
        Objects.requireNonNull(followId, "followId");
        Objects.requireNonNull(followerId, "followerId");
        Objects.requireNonNull(followeeId, "followeeId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (followerId.equals(followeeId)) {
            throw ErrorCode.VALIDATION_FAILED.of("不能关注自己");
        }
        if (tenantId < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("关注事实租户非法");
        }
        if (!active && revokedAt == null) {
            throw ErrorCode.VALIDATION_FAILED.of("取关必须记录时间");
        }
    }

    public static FollowFact follow(PublicId followId, PublicId followerId, PublicId followeeId, long tenantId,
                                    Instant now, String source) {
        return new FollowFact(followId, followerId, followeeId, tenantId, true, now, null, source);
    }

    public FollowFact unfollow(Instant now) {
        if (!active) {
            throw ErrorCode.CONFLICT.of("关注关系已解除");
        }
        return new FollowFact(followId, followerId, followeeId, tenantId, false, createdAt, now, source);
    }
}
