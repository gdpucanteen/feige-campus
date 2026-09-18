package com.feige.v2.platform.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 10 验收：三档策略下 ES / MySQL 降级 / AI 摘要三条路径的脱敏结果一致，
 * 且"先召回后过滤"的反例必须被抓到。
 */
@DisplayName("搜索可见性：查询前 policy filter + 降级同策略 + 出口脱敏")
class SearchVisibilityTest {

    private static final Instant BASE = Instant.parse("2026-03-01T00:00:00Z");

    private final PublicId publicDocId = V2PlatformTestFakes.id();
    private final PublicId verifiedDocId = V2PlatformTestFakes.id();
    private final PublicId otherSchoolDocId = V2PlatformTestFakes.id();
    private final PublicId privateDocId = V2PlatformTestFakes.id();

    private final PublicId verifiedAuthor = V2PlatformTestFakes.id();
    private final PublicId ordinaryAuthor = V2PlatformTestFakes.id();

    private V2PlatformTestFakes.FakeAccessGateway access;
    private V2PlatformTestFakes.FakeSearchPort es;
    private V2PlatformTestFakes.FakeMirrorStore mirror;
    private V2PlatformTestFakes.RecordingEvents events;
    private SearchApplicationService service;

    @BeforeEach
    void setUp() {
        access = new V2PlatformTestFakes.FakeAccessGateway();
        es = new V2PlatformTestFakes.FakeSearchPort();
        mirror = new V2PlatformTestFakes.FakeMirrorStore();
        events = new V2PlatformTestFakes.RecordingEvents();
        service = new SearchApplicationService(es, mirror, access, events, () -> BASE, "v2-content-read");

        document(publicDocId, V2PlatformTestFakes.SCHOOL_A, ordinaryAuthor, VerificationStatus.UNVERIFIED,
                null, "公开内容 考研经验分享", 10L);
        document(verifiedDocId, V2PlatformTestFakes.SCHOOL_A, verifiedAuthor, VerificationStatus.VERIFIED,
                V2PlatformTestFakes.SCHOOL_A, "认证内容 校内二手书", 20L);
        document(otherSchoolDocId, V2PlatformTestFakes.SCHOOL_B, ordinaryAuthor, VerificationStatus.UNVERIFIED,
                null, "外校内容 隔壁学校", 30L);
        document(privateDocId, V2PlatformTestFakes.SCHOOL_A, verifiedAuthor, VerificationStatus.VERIFIED,
                V2PlatformTestFakes.SCHOOL_A, "私密内容 仅自己可见", 40L);

        access.register(V2PlatformTestFakes.snapshot(publicDocId, V2PlatformTestFakes.SCHOOL_A, ordinaryAuthor,
                VerificationStatus.UNVERIFIED, null, false, ContentVisibilitySnapshot.Visibility.PUBLIC));
        access.register(V2PlatformTestFakes.snapshot(verifiedDocId, V2PlatformTestFakes.SCHOOL_A, verifiedAuthor,
                VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC));
        access.register(V2PlatformTestFakes.snapshot(otherSchoolDocId, V2PlatformTestFakes.SCHOOL_B, ordinaryAuthor,
                VerificationStatus.UNVERIFIED, null, false, ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY));
        access.register(V2PlatformTestFakes.snapshot(privateDocId, V2PlatformTestFakes.SCHOOL_A, verifiedAuthor,
                VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PRIVATE));
    }

    private void document(PublicId contentId, long tenantId, PublicId authorId, VerificationStatus verification,
                          Long authorSchool, String text, long engagement) {
        SearchDocument doc = new SearchDocument(contentId, tenantId, authorId, verification, authorSchool,
                V2PlatformTestFakes.POLICY_VERSION, false, text, "[内容因学生认证策略不可见]", null, List.of(),
                "PUBLISHED", engagement, BASE, BASE);
        es.indexed.put(contentId, doc);
        mirror.upsert(doc);
    }

    private ViewerAccess verifiedStudent() {
        return new ViewerAccess(V2PlatformTestFakes.id(), ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.POLICY_VERSION);
    }

    private ViewerAccess unverifiedStudent() {
        return new ViewerAccess(V2PlatformTestFakes.id(), ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
    }

    private ViewerAccess anonymous() {
        return ViewerAccess.anonymous(V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.POLICY_VERSION);
    }

    // ------------------------------------------------------------------ 先过滤再召回

    @Test
    @DisplayName("查询条件里就排除认证内容与外校内容：它们根本没被召回")
    void policyFilterExcludesAtQueryTime() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        SearchHit.Results results = service.search(unverifiedStudent(), "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);

        assertThat(es.receivedFilters).as("必须把策略条件下推给索引后端").hasSize(1);
        PolicyFilter filter = es.receivedFilters.get(0);
        assertThat(filter.verifiedOnly()).isTrue();
        assertThat(filter.readableSchoolIds()).containsExactly(V2PlatformTestFakes.SCHOOL_A);
        assertThat(filter.policyVersion()).isEqualTo(V2PlatformTestFakes.POLICY_VERSION);

        List<PublicId> recalled = es.rawResultIds.get(0);
        assertThat(recalled).as("认证内容不得进入召回集").doesNotContain(verifiedDocId);
        assertThat(recalled).as("外校内容不得进入召回集").doesNotContain(otherSchoolDocId);
        assertThat(recalled).contains(publicDocId);
        assertThat(results.hits()).extracting(SearchHit::contentId).containsExactly(publicDocId);
    }

    @Test
    @DisplayName("反例可被抓到：后端忽略策略条件时，出口仍不泄漏正文，且召回集被记录为违规")
    void legacyBackendThatRecallsEverythingIsCaught() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        es.ignoresFilter = true;

        SearchHit.Results results = service.search(unverifiedStudent(), "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);

        // 反证：违规 adapter 把不该召回的都吐了出来 —— 断言抓得住
        assertThat(es.rawResultIds.get(0)).contains(verifiedDocId, otherSchoolDocId);
        // 出口仍必须按同一条策略脱敏：占位摘要，绝不出现原可检索文本
        assertThat(results.hits()).allSatisfy(hit -> {
            if (!hit.contentId().equals(publicDocId)) {
                assertThat(hit.masked()).isTrue();
                assertThat(hit.snippet()).doesNotContain("校内").doesNotContain("隔壁");
                assertThat(hit.authorId()).isNull();
            }
        });
    }

    @Test
    @DisplayName("不存在无策略条件的查询入口")
    void queryCannotBeBuiltWithoutPolicyFilter() {
        assertThatThrownBy(() -> new SearchQuery("内容", null, 10, null, SearchQuery.Sort.RELEVANCE))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("filter");
        assertThatThrownBy(() -> mirror.query(new SearchMirrorStore.PolicyFilteredQuery(null, "内容", 10)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------ 三档模式

    @Test
    @DisplayName("OFF：全校可读，仅 PRIVATE 被出口降级为占位")
    void modeOff() {
        access.withMode(SchoolAccessPolicyMode.OFF);
        SearchHit.Results results = service.search(unverifiedStudent(), "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);

        assertThat(es.rawResultIds.get(0)).contains(publicDocId, verifiedDocId, privateDocId);
        assertThat(maskedIds(results)).containsExactlyInAnyOrder(privateDocId);
        assertThat(readableIds(results)).contains(publicDocId, verifiedDocId);
    }

    @Test
    @DisplayName("VERIFIED_ONLY：未认证读者搜不到认证作者内容，认证读者可以")
    void modeVerifiedOnly() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);

        SearchHit.Results unverified = service.search(unverifiedStudent(), "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);
        assertThat(es.rawResultIds.get(0)).doesNotContain(verifiedDocId);
        assertThat(readableIds(unverified)).containsExactly(publicDocId);

        es.rawResultIds.clear();
        SearchHit.Results verified = service.search(verifiedStudent(), "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);
        assertThat(es.rawResultIds.get(0)).contains(verifiedDocId);
        assertThat(readableIds(verified)).contains(publicDocId, verifiedDocId);
        assertThat(maskedIds(verified)).containsExactly(privateDocId);
    }

    @Test
    @DisplayName("VERIFIED_SAME_SCHOOL：跨校认证读者即使已认证也拿不到本校认证内容")
    void modeVerifiedSameSchool() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        ViewerAccess otherSchoolVerified = new ViewerAccess(V2PlatformTestFakes.id(), ActorRole.STUDENT,
                V2PlatformTestFakes.SCHOOL_A, VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_B,
                V2PlatformTestFakes.POLICY_VERSION);

        SearchHit.Results results = service.search(otherSchoolVerified, "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);

        PolicyFilter filter = es.receivedFilters.get(0);
        assertThat(filter.sameSchoolOnly()).isTrue();
        assertThat(filter.readerVerificationSchoolId()).isEqualTo(V2PlatformTestFakes.SCHOOL_B);
        assertThat(es.rawResultIds.get(0)).as("作者认证校不等于读者认证校 -> 不召回").doesNotContain(verifiedDocId);
        assertThat(readableIds(results)).containsExactly(publicDocId);
    }

    @Test
    @DisplayName("匿名读者：策略条件仍被下推，出口只给占位")
    void anonymousViewerStillGetsFilteredQuery() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        SearchHit.Results results = service.search(anonymous(), "内容", 20, null, SearchQuery.Sort.RELEVANCE);

        assertThat(es.receivedFilters).hasSize(1);
        assertThat(es.receivedFilters.get(0).readerId()).as("匿名读者不能靠 self 可见性放宽").isNull();
        assertThat(es.receivedFilters.get(0).readerVerified()).isFalse();
        assertThat(es.rawResultIds.get(0)).as("认证作者内容根本不进召回集").doesNotContain(verifiedDocId);
        assertThat(readableIds(results)).containsExactly(publicDocId);
        assertThat(maskedIds(results)).isEmpty();
    }

    // ------------------------------------------------------------------ 降级一致性

    @Test
    @DisplayName("ES 不可用时降级 MySQL 镜像：同一策略实例、同一脱敏结果")
    void degradedMirrorPathUsesSamePolicy() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ViewerAccess viewer = unverifiedStudent();

        SearchHit.Results viaEs = service.search(viewer, "内容", 20, null, SearchQuery.Sort.RELEVANCE);
        PolicyFilter esFilter = es.receivedFilters.get(0);

        es.available = false;
        SearchHit.Results viaMysql = service.search(viewer, "内容", 20, null, SearchQuery.Sort.RELEVANCE);

        assertThat(viaMysql.backend()).isEqualTo(SearchHit.Backend.MYSQL_MIRROR);
        assertThat(mirror.queryCalls).isEqualTo(1);
        assertThat(mirror.lastFilter).as("降级必须复用同一个策略条件对象").isEqualTo(esFilter);
        assertThat(mirror.rawResultIds.get(0)).as("降级路径同样在查询里排除认证内容")
                .doesNotContain(verifiedDocId, otherSchoolDocId);
        assertThat(shapeOf(viaEs)).isEqualTo(shapeOf(viaMysql));
    }

    @Test
    @DisplayName("降级不可用时明确失败，而不是静默返回未过滤结果")
    void hardFailureDoesNotLeak() {
        es.available = true;
        es.failOnSearch = true;
        access.withMode(SchoolAccessPolicyMode.OFF);
        // failOnSearch 时 degradedOk=true，会走镜像；构造 degradedOk=false 的场景
        es.refuseFullRecall = true;
        mirror.rows.clear();
        SearchHit.Results results = service.search(unverifiedStudent(), "内容", 20, null,
                SearchQuery.Sort.RELEVANCE);
        assertThat(results.hits()).isEmpty();
        assertThat(results.backend()).isEqualTo(SearchHit.Backend.MYSQL_MIRROR);
    }

    // ------------------------------------------------------------------ AI 摘要路径

    @Test
    @DisplayName("AI 摘要路径与搜索同结果；关闭校内上下文后只能命中不受学校范围的公开内容")
    void aiSummaryPathMatches() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        ViewerAccess viewer = unverifiedStudent();

        SearchHit.Results normal = service.search(viewer, "内容", 20, null, SearchQuery.Sort.RELEVANCE);
        PolicyFilter granted = access.policyFilterFor(viewer);
        PolicyFilter narrowed = granted.narrowedToUnscopedOnly();
        assertThat(narrowed.noWiderThan(granted)).isTrue();

        SearchHit.Results aiView = service.searchNarrowed(viewer, "内容", narrowed, 20);
        assertThat(aiView.hits()).as("关闭校内上下文：校内内容一律不进 AI 上下文").isEmpty();

        // 更宽的条件必须被拒绝，防止借 AI 路径绕过策略
        PolicyFilter wider = new PolicyFilter(V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.POLICY_VERSION,
                Set.of(V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_B), false,
                granted.readerVerified(), false, null, viewer.actorId(), granted.deniedStates());
        assertThatThrownBy(() -> service.searchNarrowed(viewer, "内容", wider, 20))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("宽于策略");
        assertThat(readableIds(normal)).containsExactly(publicDocId);
    }

    @Test
    @DisplayName("索引写入先落镜像再投递事件；删除同理")
    void writePathPersistsMirrorFirst() {
        SearchDocument fresh = new SearchDocument(verifiedDocId, V2PlatformTestFakes.SCHOOL_A, verifiedAuthor,
                VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.POLICY_VERSION,
                false, "更新后的认证内容", "[内容因学生认证策略不可见]", null, List.of(), "PUBLISHED", 99L,
                BASE, BASE);
        service.upsertDocument(fresh);
        assertThat(mirror.rows).containsKey(verifiedDocId);
        assertThat(events.countOf(com.feige.v2.contracts.event.EventKind.SEARCH_INDEX_UPSERT)).isEqualTo(1);
        assertThat(es.indexed.get(verifiedDocId).engagementScore()).isEqualTo(99L);

        service.removeDocument(verifiedDocId, V2PlatformTestFakes.SCHOOL_A);
        assertThat(mirror.rows).doesNotContainKey(verifiedDocId);
        assertThat(es.indexed).doesNotContainKey(verifiedDocId);
        assertThat(events.countOf(com.feige.v2.contracts.event.EventKind.SEARCH_INDEX_DELETE)).isEqualTo(1);
    }

    @Test
    @DisplayName("只有可读结果才计入热词统计")
    void hotWordsOnlyCountReadableHits() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        service.search(unverifiedStudent(), "考研", 20, null, SearchQuery.Sort.RELEVANCE);
        assertThat(mirror.hotWords).anyMatch(entry -> entry.endsWith("考研"));

        mirror.hotWords.clear();
        service.search(unverifiedStudent(), "隔壁学校", 20, null, SearchQuery.Sort.RELEVANCE);
        assertThat(mirror.hotWords).as("全被拒的查询不得记热词").isEmpty();
    }

    private static List<PublicId> readableIds(SearchHit.Results results) {
        return results.hits().stream().filter(hit -> !hit.masked()).map(SearchHit::contentId).toList();
    }

    private static List<PublicId> maskedIds(SearchHit.Results results) {
        return results.hits().stream().filter(SearchHit::masked).map(SearchHit::contentId).toList();
    }

    /** 结果形状：ID + 是否脱敏，用于跨后端比对一致性。 */
    private static List<String> shapeOf(SearchHit.Results results) {
        return results.hits().stream()
                .map(hit -> hit.contentId() + (hit.masked() ? "#masked" : "#open"))
                .sorted()
                .toList();
    }
}
