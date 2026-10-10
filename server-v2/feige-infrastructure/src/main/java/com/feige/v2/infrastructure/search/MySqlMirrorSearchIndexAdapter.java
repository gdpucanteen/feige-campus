package com.feige.v2.infrastructure.search;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.port.ContentEngagementQuery;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchDocument;

/**
 * Content-side search adapter backed by the durable MySQL search mirror.
 *
 * <p>The platform search context already owns the policy-filtered mirror query. This
 * adapter keeps the content port thin while reusing that query instead of exposing a
 * permanent 503 whenever Elasticsearch is intentionally disabled.
 */
public final class MySqlMirrorSearchIndexAdapter implements SearchIndexPort {

    private static final java.util.Set<String> NON_INDEXABLE_STATES = java.util.Set.of(
            "DRAFT", "UNDER_REVIEW", "HIDDEN", "DELETED", "ARCHIVED");

    private final SearchMirrorStore mirror;
    private final ContentEngagementQuery engagement;

    public MySqlMirrorSearchIndexAdapter(SearchMirrorStore mirror, ContentEngagementQuery engagement) {
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.engagement = Objects.requireNonNull(engagement, "engagement");
    }

    @Override
    public void upsert(SearchableContent document) {
        Objects.requireNonNull(document, "document");
        mirror.upsert(toPlatformDocument(document));
    }

    @Override
    public void delete(PublicId contentId) {
        mirror.delete(Objects.requireNonNull(contentId, "contentId"));
    }

    @Override
    public List<PublicId> search(Query query, SearchPolicyFilter filter) {
        return searchPage(query, filter).contentIds();
    }

    @Override
    public SearchPage searchPage(Query query, SearchPolicyFilter filter) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(filter, "filter");
        if (query.tenantId() != filter.tenantId()) {
            throw new IllegalArgumentException("search tenant does not match policy tenant");
        }
        PolicyFilter platformFilter = toPlatformFilter(filter);
        List<SearchDocument> rows = mirror.query(new SearchMirrorStore.PolicyFilteredQuery(
                platformFilter, query.keyword(), query.boardId(), query.cursor(), query.limit() + 1,
                new SearchMirrorStore.ContentGate(filter.excludeGated(),
                        filter.excludeGated() ? null : filter.requiredVerificationSchoolId(),
                        filter.policyVersion(), filter.viewerVerified())));
        boolean more = rows.size() > query.limit();
        List<SearchDocument> visible = rows.subList(0, Math.min(query.limit(), rows.size()));
        String next = more ? new SearchMirrorStore.SearchCursor(visible.get(visible.size() - 1).engagementScore(),
                visible.get(visible.size() - 1).contentId()).encode() : null;
        return new SearchPage(visible.stream().map(SearchDocument::contentId).toList(), next, more);
    }

    private static PolicyFilter toPlatformFilter(SearchPolicyFilter filter) {
        // The content-specific gate is applied by JooqSearchMirrorStore before LIMIT.
        // Never reinterpret excludeGated as "author must be verified": public posts remain readable.
        return new PolicyFilter(filter.tenantId(), Math.max(1L, filter.policyVersion()), java.util.Set.of(),
                false, !filter.excludeGated(), false, null, null, NON_INDEXABLE_STATES);
    }

    private SearchDocument toPlatformDocument(SearchableContent document) {
        PublicId contentId = PublicId.parse(document.contentId());
        PublicId authorId = PublicId.parse(document.exposedAuthorId());
        // 热度分真实计算（论坛审查 Phase 2）：此前写死 0，engagement_score 排序名存实亡
        long score = Math.max(0L, engagement.scoreOf(contentId));
        return new SearchDocument(contentId, document.tenantId(), authorId,
                document.authorVerifiedAtWriteTime() ? VerificationStatus.VERIFIED : VerificationStatus.UNVERIFIED,
                document.requiredVerificationSchoolId(), document.policyVersion(), document.anonymousAuthor(),
                document.excerpt(), document.excerpt(),
                document.boardId() == null ? null : PublicId.parse(document.boardId()),
                document.topicIds(), document.status(), score, document.publishedAt(), document.indexedAt(),
                document.visibility());
    }
}
