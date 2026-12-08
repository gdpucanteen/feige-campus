package com.feige.v2.content.application;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.kernel.id.PublicId;

/**
 * 列表项视图。摘要与作者呈现都来自与详情完全相同的策略判定。
 *
 * <p>注意：只有<b>允许</b>的候选才会生成列表项（见 {@code ContentListAccess}），
 * 被拒候选整条丢弃，因此这里不存在"占位列表项"这一说。
 *
 * @param visibility 作者发布时固化的可见性意图；与摘要、作者呈现一样由策略判定之后才输出
 * @param title 已脱敏标题：只有允许的候选才会生成列表项（构造期断言兜住），因此这里恒为真实标题或 null
 * @param mediaIds 帖子媒体 ID 字符串（TIMELINE 出口下发，信息流图片网格用）；SEARCH_SUMMARY 等摘要出口为空列表
 * @param topics 挂载话题（含解析后名字）；解析端口缺席或话题引用已死时为空列表，不阻塞出口
 * @param party 组局轻量摘要（组局 v1）：仅 kind=PARTY 且页面批量装配后非 null；
 *              不带 viewerJoined/full——那是详情出口的读者维度事实，列表恒缺席
 * @param hotScore 实时热度分（浏览 + 3×生效表态 + 5×在楼回复）；仅热门流出站携带，
 *                 其余出口恒为 null（non_null 序列化下响应直接缺席，前端按 >=10 亮"热"标签）
 */
public record ContentListItem(PublicId contentId, ContentType type, ContentStatus status,
                              OutletProjection excerpt, AuthorPresentation author, String title,
                              PublicId boardId, Instant createdAt, Instant publishedAt,
                              boolean pinned, long policyVersion,
                              ContentVisibilitySnapshot.Visibility visibility,
                              List<String> mediaIds, List<TopicRef> topics, ContentPartyState party,
                              Long hotScore, Long actualReactionCount, Long reactionCount) {

    public ContentListItem(PublicId contentId, ContentType type, ContentStatus status,
                           OutletProjection excerpt, AuthorPresentation author, String title,
                           PublicId boardId, Instant createdAt, Instant publishedAt,
                           boolean pinned, long policyVersion,
                           ContentVisibilitySnapshot.Visibility visibility,
                           List<String> mediaIds, List<TopicRef> topics, ContentPartyState party,
                           Long hotScore) {
        this(contentId, type, status, excerpt, author, title, boardId, createdAt, publishedAt, pinned,
                policyVersion, visibility, mediaIds, topics, party, hotScore, null, null);
    }

    public ContentListItem {
        if (excerpt != null && !excerpt.allowed()) {
            throw new IllegalStateException("被拒条目不应出现在列表结果中，请检查 canList 过滤");
        }
        mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
        topics = topics == null ? List.of() : List.copyOf(topics);
    }

    /** 热门流出站专用：候选分页拿到实时分后按 ID 回填；其余出口不调用（恒保持 null）。 */
    public ContentListItem withHotScore(Long score) {
        return new ContentListItem(contentId, type, status, excerpt, author, title, boardId, createdAt,
                publishedAt, pinned, policyVersion, visibility, mediaIds, topics, party, score,
                actualReactionCount, reactionCount);
    }
}
