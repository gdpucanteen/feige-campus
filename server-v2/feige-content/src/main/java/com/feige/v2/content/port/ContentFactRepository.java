package com.feige.v2.content.port;

import java.util.Optional;

import com.feige.v2.content.domain.ContentFact;
import com.feige.v2.content.domain.ContentFactKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容事实（阅读/点赞/收藏/转发）仓储端口。计数一律由事实表推导。
 *
 * <p>{@code insertIfAbsent} 依赖 {@code scoped_idempotency_key} 唯一索引：
 * 并发重复提交时第二条返回 empty，调用方据此不再累加，避免"读-判-写"竞态。
 */
public interface ContentFactRepository {

    /** @return true 表示首次落库（可累加）；false 表示幂等重放 */
    boolean insertIfAbsent(ContentFact fact);

    Optional<ContentFact> findByIdempotencyKey(String scopedIdempotencyKey);

    long tally(PublicId contentId, ContentFactKind kind);

    default void requireInserted(ContentFact fact) {
        if (!insertIfAbsent(fact)) {
            throw ErrorCode.IDEMPOTENT_REPLAY.of("内容事实重复提交，已按首次结果返回");
        }
    }
}
