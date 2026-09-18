package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 反应事实（点赞/收藏/转发/举报）。
 *
 * <p>幂等由 {@code scopedIdempotencyKey}（actor + action + target）唯一索引保证：
 * 并发重复提交只会落一条事实，因此计数不会重复累加。取消反应不改历史行，
 * 而是追加一条 {@code active=false} 的事实并由仓储按"最新一条"推导状态，
 * 这样"谁在何时点赞/取消"始终可回放。
 */
public record Reaction(
        PublicId reactionId,
        PublicId targetId,
        ReactionTargetType targetType,
        long tenantId,
        PublicId actorId,
        ReactionKind kind,
        boolean active,
        PublicId folderId,
        String scopedIdempotencyKey,
        Instant createdAt,
        Instant revokedAt) {

    public Reaction {
        Objects.requireNonNull(reactionId, "reactionId");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(kind, "kind");
        if (scopedIdempotencyKey == null || scopedIdempotencyKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("反应必须携带幂等键");
        }
        kind.requireFolderConsistency(folderId != null);
        if (active && revokedAt != null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "生效中的反应不能有撤销时间");
        }
        if (!active && revokedAt == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "失效反应必须记录撤销时间");
        }
    }

    /**
     * @param targetTenantId 目标内容/评论所属学校，必须由调用方从服务端事实取得；
     *                       与当前安全租户不一致时直接拒绝，防止跨校刷计数
     */
    public static Reaction apply(PublicId reactionId, PublicId targetId, ReactionTargetType targetType,
                                 ActiveTenant tenant, long targetTenantId, PublicId actorId, ReactionKind kind,
                                 PublicId folderId, String scopedIdempotencyKey, Instant now) {
        tenant.requireSameTenant(targetTenantId);
        return new Reaction(reactionId, targetId, targetType, targetTenantId, actorId, kind, true, folderId,
                scopedIdempotencyKey, now, null);
    }

    public Reaction revoked(Instant now) {
        if (!active) {
            throw ErrorCode.CONFLICT.of("反应已撤销");
        }
        return new Reaction(reactionId, targetId, targetType, tenantId, actorId, kind, false, folderId,
                scopedIdempotencyKey + ":revoke", now, revokedAt == null ? now : revokedAt);
    }

    /** 同一条幂等键的重复提交：不产生新事实，也不改变计数。 */
    public boolean sameIntentAs(Reaction other) {
        return other != null && scopedIdempotencyKey.equals(other.scopedIdempotencyKey()) && active;
    }
}
