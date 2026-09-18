package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容事实明细（阅读 / 点赞 / 收藏 / 转发等计数事实）。
 *
 * <p>计数一律由事实表推导，Redis 只做加速；{@code scopedIdempotencyKey} 是唯一索引列，
 * 重复提交同一动作不会二次累加。匿名读者的 actorId 存稳定别名 ID，真实 userId 不进事实表。
 */
public record ContentFact(PublicId factId, PublicId contentId, long tenantId, PublicId actorId,
                          ContentFactKind kind, String scopedIdempotencyKey, boolean counted,
                          Instant occurredAt) {

    public ContentFact {
        Objects.requireNonNull(factId, "factId");
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (scopedIdempotencyKey == null || scopedIdempotencyKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("事实必须携带幂等键");
        }
        if (actorId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("匿名访问也必须以稳定别名 ID 记录");
        }
    }

    /** 被策略拒绝的读取不产生任何事实，否则副作用计数本身就成了内容存在性探针。 */
    public static ContentFact notCounted(PublicId factId, PublicId contentId, long tenantId, PublicId actorId,
                                         ContentFactKind kind, String scopedIdempotencyKey, Instant occurredAt) {
        return new ContentFact(factId, contentId, tenantId, actorId, kind, scopedIdempotencyKey, false, occurredAt);
    }
}
