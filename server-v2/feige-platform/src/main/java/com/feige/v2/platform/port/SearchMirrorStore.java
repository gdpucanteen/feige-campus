package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.search.SearchDocument;

/**
 * {@code search_document_content} 镜像端口（MySQL）。
 *
 * <p>它同时承担两个角色：
 * <ol>
 *   <li>ES 不可用时的降级检索源 —— 降级路径必须执行**同一个** {@link PolicyFilter}，
 *       否则"ES 挂了就能搜到认证内容"会成为绕过策略的后门；</li>
 *   <li>索引全量重建与差异校验的事实来源（{@code search_index_build_run} 从这里取 docs_expected）。</li>
 * </ol>
 */
public interface SearchMirrorStore {

    record SearchCursor(Long engagementScore, PublicId contentId) {
        public SearchCursor {
            if (contentId == null) {
                throw new IllegalArgumentException("search cursor contentId is required");
            }
        }

        public String encode() {
            return (engagementScore == null ? "" : engagementScore) + ":" + contentId.value();
        }

        public static Optional<SearchCursor> parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            String value = raw.trim();
            int separator = value.indexOf(':');
            try {
                if (separator > 0) {
                    return Optional.of(new SearchCursor(Long.parseLong(value.substring(0, separator)),
                            PublicId.parse(value.substring(separator + 1))));
                }
                return Optional.of(new SearchCursor(null, PublicId.parse(value)));
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException("invalid search cursor", ex);
            }
        }
    }

    /** 镜像写入：策略字段（author_verification / policy_version / excerpt_if_denied）必须随行固化。 */
    void upsert(SearchDocument document);

    void upsertBatch(Collection<SearchDocument> documents);

    void delete(PublicId contentId);

    Optional<SearchDocument> find(PublicId contentId);

    /** 全量重建游标：按 {@code content_id}（BINARY(16) 大端 == 时间序）升序，禁用 offset。 */
    CursorPage<SearchDocument> scan(PublicId afterContentId, int limit);

    /** 降级检索：实现必须把 {@code query.policyFilter()} 落成 WHERE 条件，而不是返回全量给上层筛。 */
    List<SearchDocument> query(PolicyFilteredQuery query);

    long countAll();

    /** 热词统计；{@link #recordHotWord} 只在结果对被展示者可读时调用（私密内容不进热词）。 */
    void recordHotWord(long tenantId, String word, Instant bucketAt, long delta);

    List<HotWord> hotWords(long tenantId, Instant bucketFrom, int limit);

    /** 运营屏蔽热词（{@code search_hot_word.blocked}）。 */
    void blockHotWord(long tenantId, String word);

    record HotWord(String word, long hits, boolean blocked) {
    }

    /** 带策略条件的镜像查询：条件与 ES 查询完全同构。 */
    /** Content search uses the same mirror but has a separate gate from platform/AI school scoping. */
    record ContentGate(boolean excludeGated, Long requiredVerificationSchoolId, long policyVersion,
                       boolean viewerVerified) {

        /** 兼容既有调用：未携带读者认证态按"未认证"保守处理（帖级 VERIFIED_ONLY 不可召回）。 */
        public ContentGate(boolean excludeGated, Long requiredVerificationSchoolId, long policyVersion) {
            this(excludeGated, requiredVerificationSchoolId, policyVersion, false);
        }
    }

    record PolicyFilteredQuery(PolicyFilter filter, String keyword, PublicId boardId, String cursor,
                               int limit, ContentGate contentGate) {
        public PolicyFilteredQuery(PolicyFilter filter, String keyword, int limit) {
            this(filter, keyword, null, null, limit, null);
        }

        public PolicyFilteredQuery {
            if (filter == null) {
                throw new IllegalArgumentException("降级检索必须携带策略条件，禁止无条件全量读取");
            }
        }
    }
}
