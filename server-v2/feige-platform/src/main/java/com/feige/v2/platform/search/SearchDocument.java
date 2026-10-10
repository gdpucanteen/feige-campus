package com.feige.v2.platform.search;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code search_document_content} 行（V6），同时也是 ES 索引文档的模型。
 *
 * <p>列对应：{@code content_id / tenant_id / author_id / author_verification / author_school_id /
 * policy_version / anonymous / searchable_text / excerpt_if_denied / board_id / topic_ids / state /
 * engagement_score / published_at / indexed_at}。
 *
 * <p>两条来自表注释的硬约束在类型上体现：
 * <ul>
 *   <li>"搜索只允许存可检索的脱敏字段：正文密文不得进入索引" —— {@link #searchableText} 只能是
 *       标题与已脱敏摘要，构造时长度受限（列宽 VARCHAR(2048)）；</li>
 *   <li>"摘要必须已过访问策略" —— 每个文档必须自带 {@link #excerptIfDenied}，
 *       这样降级路径被策略拒绝时无需回源内容表就能给出占位摘要。</li>
 * </ul>
 *
 * <p>{@code tenant_id} / {@code author_school_id} 在库中是 {@code BINARY(16)}；
 * 本模型按 contracts 的口径使用 {@code long} 学校标识，UUID↔数值映射由 adapter 负责。
 */
public record SearchDocument(
        PublicId contentId,
        long tenantId,
        PublicId authorId,
        VerificationStatus authorVerification,
        Long authorSchoolId,
        long policyVersion,
        boolean anonymous,
        String searchableText,
        String excerptIfDenied,
        PublicId boardId,
        List<String> topicIds,
        String state,
        long engagementScore,
        Instant publishedAt,
        Instant indexedAt,
        String visibility) {

    /** 兼容既有调用（平台侧检索不消费帖级可见性）：V75 起内容镜像写入携带该格。 */
    public SearchDocument(PublicId contentId, long tenantId, PublicId authorId,
                          VerificationStatus authorVerification, Long authorSchoolId, long policyVersion,
                          boolean anonymous, String searchableText, String excerptIfDenied, PublicId boardId,
                          List<String> topicIds, String state, long engagementScore, Instant publishedAt,
                          Instant indexedAt) {
        this(contentId, tenantId, authorId, authorVerification, authorSchoolId, policyVersion, anonymous,
                searchableText, excerptIfDenied, boardId, topicIds, state, engagementScore, publishedAt,
                indexedAt, null);
    }

    /** 与列宽 VARCHAR(2048) 对齐；超长按索引噪声处理，直接拒绝而不是截断（截断会静默丢可检索性）。 */
    public static final int MAX_SEARCHABLE_LENGTH = 2048;
    public static final int MAX_EXCERPT_LENGTH = 128;

    public SearchDocument {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(state, "state");
        topicIds = topicIds == null ? List.of() : List.copyOf(topicIds);
        if (searchableText == null || searchableText.isBlank()) {
            throw new IllegalArgumentException("可检索文本不能为空: " + contentId);
        }
        if (searchableText.length() > MAX_SEARCHABLE_LENGTH) {
            throw new IllegalArgumentException("可检索文本超过列宽 " + MAX_SEARCHABLE_LENGTH);
        }
        if (excerptIfDenied == null || excerptIfDenied.isBlank()) {
            throw new IllegalArgumentException("必须自带被拒时的占位摘要: " + contentId);
        }
        if (excerptIfDenied.length() > MAX_EXCERPT_LENGTH) {
            throw new IllegalArgumentException("占位摘要超过列宽 " + MAX_EXCERPT_LENGTH);
        }
        if (policyVersion < 1) {
            throw new IllegalArgumentException("policy_version 非法: " + policyVersion);
        }
    }

    /** 匿名内容的对外作者标识：绝不返回真实作者 ID。 */
    public PublicId exposedAuthorId(PublicId pseudonymId) {
        return anonymous ? pseudonymId : authorId;
    }

    public boolean verifiedAuthor() {
        return authorVerification != null && authorVerification.verified();
    }

    /** 索引侧的状态收窄：只有已发布内容可被普通读者检索到。 */
    public boolean indexable() {
        return "PUBLISHED".equals(state);
    }
}
