package com.feige.v2.infrastructure.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.port.SearchMirrorStore.PolicyFilteredQuery;
import com.feige.v2.platform.search.SearchDocument;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MySqlMirrorSearchIndexAdapterTest {

    private static final Instant NOW = Instant.parse("2026-09-24T00:00:00Z");

    /** 热度分端口替身：默认 0 分（Mockito long 缺省），热度用例单独打桩。 */
    private final com.feige.v2.content.port.ContentEngagementQuery engagement =
            mock(com.feige.v2.content.port.ContentEngagementQuery.class);

    @Test
    void unverifiedSearchUsesPublicGateAndPassesTenantBoardAndCursor() {
        SearchMirrorStore mirror = mock(SearchMirrorStore.class);
        PublicId hit = PublicId.random();
        when(mirror.query(any())).thenReturn(List.of(document(hit)));
        MySqlMirrorSearchIndexAdapter adapter = new MySqlMirrorSearchIndexAdapter(mirror, engagement);
        SearchPolicyFilter filter = SearchPolicyFilter.forViewer(
                ViewerAccess.anonymous(7L, 3L),
                new com.feige.v2.content.domain.SchoolAccessPolicy(7L, SchoolAccessPolicyMode.VERIFIED_ONLY,
                        3L, NOW));
        PublicId board = PublicId.random();
        String cursor = "0:" + PublicId.random().value();

        List<PublicId> ids = adapter.search(new SearchIndexPort.Query(7L, "book", board,
                cursor, 10), filter);

        assertThat(ids).containsExactly(hit);
        ArgumentCaptor<PolicyFilteredQuery> captured = ArgumentCaptor.forClass(PolicyFilteredQuery.class);
        verify(mirror).query(captured.capture());
        PolicyFilteredQuery query = captured.getValue();
        assertThat(query.filter().tenantId()).isEqualTo(7L);
        assertThat(query.boardId()).isEqualTo(board);
        assertThat(query.cursor()).isEqualTo(cursor);
        assertThat(query.contentGate().excludeGated()).isTrue();
        assertThat(query.contentGate().requiredVerificationSchoolId()).isNull();
    }

    @Test
    void verifiedSameSchoolSearchKeepsPublicAndSameSchoolGate() {
        SearchMirrorStore mirror = mock(SearchMirrorStore.class);
        when(mirror.query(any())).thenReturn(List.of());
        MySqlMirrorSearchIndexAdapter adapter = new MySqlMirrorSearchIndexAdapter(mirror, engagement);
        SearchPolicyFilter filter = SearchPolicyFilter.forViewer(
                new ViewerAccess(PublicId.random(), com.feige.v2.contracts.tenant.ActorRole.STUDENT,
                        7L, VerificationStatus.VERIFIED, 7L, 3L),
                new com.feige.v2.content.domain.SchoolAccessPolicy(7L, SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL,
                        3L, NOW));

        adapter.search(new SearchIndexPort.Query(7L, "book", null, null, 10), filter);

        ArgumentCaptor<PolicyFilteredQuery> captured = ArgumentCaptor.forClass(PolicyFilteredQuery.class);
        verify(mirror).query(captured.capture());
        assertThat(captured.getValue().contentGate().excludeGated()).isFalse();
        assertThat(captured.getValue().contentGate().requiredVerificationSchoolId()).isEqualTo(7L);
    }

    @Test
    void upsertAndDeleteDelegateWithoutLosingDocumentFields() {
        SearchMirrorStore mirror = mock(SearchMirrorStore.class);
        MySqlMirrorSearchIndexAdapter adapter = new MySqlMirrorSearchIndexAdapter(mirror, engagement);
        PublicId content = PublicId.random();
        PublicId author = PublicId.random();
        adapter.upsert(new SearchableContent(content.value(), 7L, 3L, "PUBLISHED", "PUBLIC", author.value(),
                false, true, true, 9L, "excerpt", 7, null, List.of("topic"), NOW, NOW));

        ArgumentCaptor<SearchDocument> document = ArgumentCaptor.forClass(SearchDocument.class);
        verify(mirror).upsert(document.capture());
        assertThat(document.getValue().contentId()).isEqualTo(content);
        assertThat(document.getValue().authorSchoolId()).isEqualTo(9L);
        assertThat(document.getValue().authorVerification()).isEqualTo(VerificationStatus.VERIFIED);
        verify(engagement).scoreOf(content);

        adapter.delete(content);
        verify(mirror).delete(content);
    }

    @Test
    void upsertCarriesRealEngagementScoreAndClampsNegatives() {
        SearchMirrorStore mirror = mock(SearchMirrorStore.class);
        MySqlMirrorSearchIndexAdapter adapter = new MySqlMirrorSearchIndexAdapter(mirror, engagement);
        PublicId content = PublicId.random();
        PublicId author = PublicId.random();
        when(engagement.scoreOf(content)).thenReturn(42L);
        adapter.upsert(new SearchableContent(content.value(), 7L, 3L, "PUBLISHED", "PUBLIC", author.value(),
                false, true, true, 9L, "excerpt", 7, null, List.of("topic"), NOW, NOW));

        ArgumentCaptor<SearchDocument> document = ArgumentCaptor.forClass(SearchDocument.class);
        verify(mirror).upsert(document.capture());
        assertThat(document.getValue().engagementScore())
                .as("热度分进镜像（此前恒 0，HOT 排序名存实亡，论坛审查 Phase 2）").isEqualTo(42L);

        // 端口异常返回负数：钳到 0，不让脏数据把排序打穿
        when(engagement.scoreOf(content)).thenReturn(-7L);
        adapter.upsert(new SearchableContent(content.value(), 7L, 3L, "PUBLISHED", "PUBLIC", author.value(),
                false, true, true, 9L, "excerpt", 7, null, List.of("topic"), NOW, NOW));
        verify(mirror, org.mockito.Mockito.times(2)).upsert(document.capture());
        assertThat(document.getValue().engagementScore()).isZero();
    }

    @Test
    void searchPageLooksAheadAndContinuesAfterLastDeliveredId() {
        SearchMirrorStore mirror = mock(SearchMirrorStore.class);
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId third = PublicId.random();
        when(mirror.query(any())).thenReturn(List.of(document(first), document(second), document(third)),
                List.of(document(third)));
        MySqlMirrorSearchIndexAdapter adapter = new MySqlMirrorSearchIndexAdapter(mirror, engagement);
        SearchPolicyFilter filter = new SearchPolicyFilter(7L, 3L, true, null, true);

        SearchIndexPort.SearchPage page = adapter.searchPage(new SearchIndexPort.Query(7L, "book", null,
                null, 2), filter);
        SearchIndexPort.SearchPage last = adapter.searchPage(new SearchIndexPort.Query(7L, "book", null,
                page.nextCursor(), 2), filter);

        assertThat(page.contentIds()).containsExactly(first, second);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).endsWith(second.value());
        assertThat(last.contentIds()).containsExactly(third);
        assertThat(last.nextCursor()).isNull();
        ArgumentCaptor<PolicyFilteredQuery> queries = ArgumentCaptor.forClass(PolicyFilteredQuery.class);
        org.mockito.Mockito.verify(mirror, org.mockito.Mockito.times(2)).query(queries.capture());
        assertThat(queries.getAllValues().get(0).limit()).isEqualTo(3);
        assertThat(queries.getAllValues().get(1).cursor()).isEqualTo(page.nextCursor());
    }

    @Test
    void mismatchedTenantFailsBeforeReadingMirror() {
        SearchMirrorStore mirror = mock(SearchMirrorStore.class);
        MySqlMirrorSearchIndexAdapter adapter = new MySqlMirrorSearchIndexAdapter(mirror, engagement);
        assertThatThrownBy(() -> adapter.searchPage(new SearchIndexPort.Query(8L, "book", null, null, 2),
                new SearchPolicyFilter(7L, 3L, true, null, true)))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(mirror);
    }

    private static SearchDocument document(PublicId id) {
        return new SearchDocument(id, 7L, PublicId.random(), VerificationStatus.UNVERIFIED, null, 3L,
                false, "excerpt", "denied", null, List.of(), "PUBLISHED", 1L, NOW, NOW);
    }
}
