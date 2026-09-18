package com.feige.v2.content.application;

import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * 写操作结果。
 *
 * @param replay 幂等重放：为 true 时本次调用没有产生任何新事实或新事件，调用方仍应返回首次结果
 */
public record ContentOperationResult(PublicId contentId, ContentStatus status, long revision,
                                     long policyVersion, boolean requiresReview, boolean replay,
                                     String cacheKey) {

    public static ContentOperationResult replay(PublicId contentId, String cacheKey) {
        return new ContentOperationResult(contentId, null, 0L, 0L, false, true, cacheKey);
    }

    public boolean published() {
        return status == ContentStatus.PUBLISHED;
    }
}
