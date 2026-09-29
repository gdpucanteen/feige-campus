package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 证据媒体事实端口：把"这条媒体能不能作为本订单本阶段证据"的判定委托给媒体上下文，
 * 交易域不复制 MIME/审核/隔离规则。实现必须来自媒体上下文的真实事实，不接受调用方口头声明。
 */
public interface ErrandEvidenceMediaPort {

    /** 校验失败抛 65xxx 媒体错误；成功返回可核查事实。 */
    MediaFacts requireUsableEvidence(long tenantId, PublicId mediaId, PublicId uploaderId);

    record MediaFacts(PublicId mediaId, PublicId ownerId, String sha256, boolean moderationApproved,
                      boolean deleted) {

        public MediaFacts {
            mediaId = java.util.Objects.requireNonNull(mediaId, "mediaId");
            ownerId = java.util.Objects.requireNonNull(ownerId, "ownerId");
        }
    }

    /** 按媒体对象取事实（证据墙展示 hash 摘要用）；媒体不存在返回 empty。 */
    Optional<MediaFacts> findFacts(long tenantId, PublicId mediaId);
}
