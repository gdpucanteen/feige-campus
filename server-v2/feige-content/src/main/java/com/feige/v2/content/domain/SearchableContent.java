package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.List;

/**
 * 写入检索索引的可检索内容。
 *
 * <p>索引只保存"允许被检索"的字段：
 * <ul>
 *   <li>{@code excerpt} 由应用层按策略生成，无权时写入的是占位文案而非正文前缀；</li>
 *   <li>{@code exposedAuthorId} 只可能是公开别名，真实 userId 不进索引；</li>
 *   <li>{@code policyGateRequired / requiredVerificationSchoolId} 让 ES 在<b>查询前</b>过滤，
 *       而不是召回后再由 Java 丢掉（那样命中总数、高亮与分页都会泄漏）。</li>
 * </ul>
 */
public record SearchableContent(
        String contentId,
        long tenantId,
        long policyVersion,
        String status,
        String visibility,
        String exposedAuthorId,
        boolean anonymousAuthor,
        boolean authorVerifiedAtWriteTime,
        boolean policyGateRequired,
        Long requiredVerificationSchoolId,
        String excerpt,
        int excerptFullLength,
        String boardId,
        List<String> topicIds,
        Instant indexedAt,
        Instant publishedAt) {

    public SearchableContent {
        topicIds = topicIds == null ? List.of() : List.copyOf(topicIds);
        excerpt = excerpt == null ? "" : excerpt;
        if (excerptFullLength < 0) {
            throw new IllegalArgumentException("摘要原长非法");
        }
    }

    /** 该文档对未认证读者是否等同于"不存在"（策略开启且作者写入时已认证）。 */
    public boolean hiddenFromUnverified() {
        return policyGateRequired;
    }
}
