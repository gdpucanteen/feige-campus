package com.feige.v2.platform.search;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 检索命中项（出口视图，已按策略脱敏）。
 *
 * @param masked   true 表示该条目被策略拒绝，只剩占位摘要
 * @param snippet  被拒时恒为占位文案；可读时为索引里的脱敏摘要
 * @param authorId 被拒时为 {@code null}；匿名内容时为稳定别名，绝不出现真实作者 ID
 */
public record SearchHit(
        PublicId contentId,
        long tenantId,
        String snippet,
        PublicId authorId,
        boolean masked,
        Instant publishedAt,
        long engagementScore) {

    public SearchHit {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(snippet, "snippet");
    }

    /** 占位条目：连作者都不出现，只保留"这里有一条内容"的事实。 */
    public static SearchHit placeholder(PublicId contentId, long tenantId, String excerpt) {
        return new SearchHit(contentId, tenantId, excerpt, null, true, null, 0L);
    }

    public static SearchHit readable(PublicId contentId, long tenantId, String snippet, PublicId exposedAuthorId,
                                    Instant publishedAt, long engagementScore) {
        return new SearchHit(contentId, tenantId, snippet, exposedAuthorId, false, publishedAt, engagementScore);
    }

    /** 结果集合，带降级标记。 */
    public record Results(List<SearchHit> hits, PublicId nextCursor, boolean hasMore, Backend backend) {

        public Results {
            hits = List.copyOf(Objects.requireNonNull(hits, "hits"));
        }

        public static Results empty(Backend backend) {
            return new Results(List.of(), null, false, backend);
        }

        public long readableCount() {
            return hits.stream().filter(hit -> !hit.masked()).count();
        }
    }

    /** 实际承担本次查询的后端，用于监控降级比例。 */
    public enum Backend {
        ELASTICSEARCH,
        MYSQL_MIRROR
    }
}
