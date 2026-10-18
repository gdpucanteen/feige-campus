package com.feige.v2.commerce.port;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 证据媒体事实端口：把"这条媒体能不能作为本订单本阶段证据"的判定委托给媒体上下文，
 * 交易域不复制 MIME/审核/隔离规则。实现必须来自媒体上下文的真实事实，不接受调用方口头声明。
 */
public interface ErrandEvidenceMediaPort {

    /** 校验失败抛 65xxx 媒体错误；成功返回可核查事实。 */
    MediaFacts requireUsableEvidence(long tenantId, PublicId mediaId, PublicId uploaderId);

    /**
     * 证据回写用的媒体事实（ER-4）。
     *
     * <p>{@code moderationApproved} 与 {@code moderationRejected} 互斥：前者 = 审核通过且未隔离，
     * 后者 = 审核明确拒绝。二者都为 false 且 {@code deleted} 为 false 时表示"仍在审核中"——
     * 证据回写必须能区分"还没结论"与"结论是拒绝"，否则被拒的媒体对应的证据会永久停在 PENDING。
     */
    record MediaFacts(PublicId mediaId, PublicId ownerId, String sha256, boolean moderationApproved,
                      boolean deleted, boolean moderationRejected) {

        public MediaFacts {
            mediaId = java.util.Objects.requireNonNull(mediaId, "mediaId");
            ownerId = java.util.Objects.requireNonNull(ownerId, "ownerId");
        }
    }

    /** 按媒体对象取事实（证据墙展示 hash 摘要用）；媒体不存在返回 empty。 */
    Optional<MediaFacts> findFacts(long tenantId, PublicId mediaId);

    /**
     * 批量取事实（证据回写循环用）：一次把整批 PENDING 证据的媒体事实取回，消掉 N+1。
     *
     * <p>默认实现逐条委托 {@link #findFacts}（语义兜底）；真实适配器应覆写成一条
     * {@code WHERE media_id IN (...)} 查询。不存在/跨租户的媒体不出现在返回 map 中——
     * 调用方按"取不到事实"处理，绝不伪造。
     */
    default Map<PublicId, MediaFacts> findFactsBatch(long tenantId, Collection<PublicId> mediaIds) {
        Objects.requireNonNull(mediaIds, "mediaIds");
        Map<PublicId, MediaFacts> found = new LinkedHashMap<>();
        for (PublicId mediaId : mediaIds) {
            Objects.requireNonNull(mediaId, "mediaId");
            findFacts(tenantId, mediaId).ifPresent(facts -> found.put(mediaId, facts));
        }
        return Map.copyOf(found);
    }
}
