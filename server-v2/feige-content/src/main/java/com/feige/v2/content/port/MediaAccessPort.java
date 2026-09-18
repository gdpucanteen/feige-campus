package com.feige.v2.content.port;

import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.kernel.id.PublicId;

/**
 * 媒体访问端口（媒体上下文由 Task 10 实现）。
 *
 * <p>签名 URL 只在决策放行后签发：把"能否看封面"交给前端判断，等于让被策略隐藏的正文
 * 通过图片重新泄漏。
 */
public interface MediaAccessPort {

    /**
     * 校验媒体可用并占用配额。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code MEDIA_REJECTED} 类型/魔数/归属不符；
     *                                               {@code MEDIA_QUOTA_EXCEEDED} 配额不足
     */
    void requireUsable(long tenantId, PublicId actorId, List<MediaRef> refs);

    /** 释放未发布内容的配额占用（草稿删除/编辑换图时调用）。 */
    void release(long tenantId, PublicId actorId, List<MediaRef> refs);

    /** 无权时返回空列表：连封面都不出现。 */
    List<SignedMedia> signFor(List<MediaRef> refs, AccessDecision decision);

    /** @param signedUrl 短时效签名地址，由实现方按当前租户与访问者签发 */
    record SignedMedia(MediaRef ref, String signedUrl, long expiresInSeconds) {
    }
}
