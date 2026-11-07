package com.feige.v2.content.application;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.LostAndFoundInfo;
import com.feige.v2.content.port.ContentStatsQuery;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 详情出口视图（REST 详情、分享视图共用）。
 *
 * <p>构造期不变式：正文被拒时评论区必须为空。历史上"正文 403、评论列表 200"就是
 * 一条独立的出口查询造成的，这里把它变成不可表达的写法。
 *
 * @param stats 五格计数（V-14，契约 {@code ContentStats}）：仅详情出口且放行时携带，
 *              端口缺席/查询降级/被拒详情为 null（响应里逐字段缺席，不给存在性探针）
 */
public record ContentDetailView(
        PublicId contentId,
        long tenantId,
        ContentType type,
        ContentStatus status,
        long revision,
        long policyVersion,
        OutletProjection body,
        OutletProjection repostNote,
        String title,
        PublicId sourceContentId,
        AuthorPresentation author,
        List<MediaAccessPort.SignedMedia> media,
        List<TopicRef> topics,
        PublicId boardId,
        boolean pinned,
        boolean collapsed,
        Instant createdAt,
        Instant publishedAt,
        LostAndFoundInfo lostAndFound,
        List<CommentView> comments,
        String nextCommentCursor,
        String cacheKey,
        boolean servedFromCache,
        ContentVisibilitySnapshot.Visibility visibility,
        ContentPollState poll,
        PublicId threadRootId,
        ContentPartyState party,
        ContentStatsQuery.Stats stats,
        boolean anonymous,
        boolean ownedByViewer) {

    public ContentDetailView {
        comments = comments == null ? List.of() : List.copyOf(comments);
        topics = topics == null ? List.of() : List.copyOf(topics);
        media = media == null ? List.of() : List.copyOf(media);
        if (body != null && !body.allowed() && !comments.isEmpty()) {
            throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "详情正文被拒却携带了评论列表，已阻断输出");
        }
        if (body != null && !body.allowed() && title != null) {
            // 标题本身就是内容要点（"寻人：某某某的联系方式"），正文被拒时它必须一起消失。
            throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "详情正文被拒却携带了标题，已阻断输出");
        }
        if (lostAndFound != null && (body == null || !body.allowed())) {
            // 失物招领的结构化字段同样承载正文语义（物品描述），无权时一并丢弃。
            throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "详情正文被拒却携带了失物招领事实");
        }
        if (body != null && !body.allowed()) {
            // P2-14 拒绝路径元数据收口：LIST/SEARCH 出口对被拒条目整条丢弃，DETAIL 出口却曾把
            // 话题/板块/发布时刻/串根/转发源/媒体一并下发——"最严格读者"口径在详情出口失守，
            // 构成存在性探测面。契约 optional 的元数据在拒绝路径一律置空；state/kind/visibility/
            // createdAt 为契约 required，保留为已登记残余（粗粒度状态词表，不泄露正文/作者/归属）。
            sourceContentId = null;
            topics = List.of();
            media = List.of();
            boardId = null;
            publishedAt = null;
            threadRootId = null;
            poll = null;
            party = null;
            stats = null;
        }
    }

    /** @param body 已由出口策略脱敏的评论正文（被拒时为占位文案） */
    public record CommentView(PublicId commentId, OutletProjection body, AuthorPresentation author,
                              PublicId parentId, Instant createdAt, int replyCount) {

        public CommentView {
            if (body != null && !body.allowed() && !AccessDecision.MASKED_EXCERPT.equals(body.text())) {
                throw new V2Exception(ErrorCode.CONTENT_VISIBILITY_DENIED, "被拒评论携带了非占位文本");
            }
        }
    }

    public boolean readable() {
        return body != null && body.allowed();
    }
}
