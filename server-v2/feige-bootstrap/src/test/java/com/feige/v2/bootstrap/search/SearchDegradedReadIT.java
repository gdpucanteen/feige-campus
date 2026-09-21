package com.feige.v2.bootstrap.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.platform.JooqSearchMirrorStore;
import com.feige.v2.infrastructure.search.UnavailableSearchAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchHit;
import com.feige.v2.platform.search.SearchQuery;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * W4（Task 10/13）：搜索降级读真库 IT。
 *
 * <p>验证"ES 不可用 → MySQL 镜像降级"在真库上成立：
 * 公开内容降级命中不脱敏、匿名内容对未认证读者脱敏、跨租户永不命中。
 * 检索后端 {@link UnavailableSearchAdapter}（available()=false）即"未接 ES 的环境"生产形状。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("搜索降级读（真库）：ES 不可用 → MySQL 镜像 + 策略下推")
class SearchDegradedReadIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9901L;
    private static final long OTHER_TENANT = 9902L;
    private static final long POLICY_VERSION = 3L;
    /** 镜像文档的作者学校；策略结论必须把它放进 readableSchoolIds 才可能命中。 */
    private static final long AUTHOR_SCHOOL = 7301L;

    private JooqSearchMirrorStore mirror;
    private SearchApplicationService search;
    /** 逐条策略结论（contentId → 判定）。先建表后填结论，所以按引用共享这一张可变表。 */
    private final java.util.Map<PublicId, com.feige.v2.contracts.access.AccessDecision> verdicts =
            new java.util.LinkedHashMap<>();

    private PublicId publicContentId;
    private PublicId anonymousContentId;
    private PublicId otherTenantContentId;

    private final TimeProvider clock = () -> Instant.parse("2026-09-20T08:00:00Z");

    @BeforeAll
    void setUpSchemaAndSeed() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        mirror = new JooqSearchMirrorStore(dsl, java.time.Clock.systemUTC());
        search = new SearchApplicationService(new UnavailableSearchAdapter(), mirror,
                new PolicyGate(verdicts), envelope -> "noop", clock, "search_document_content");

        publicContentId = PublicId.random();
        anonymousContentId = PublicId.random();
        otherTenantContentId = PublicId.random();

        mirror.upsert(doc(publicContentId, TENANT, false, "校园二手市场 开学季望远镜", "校园二手市场", "PUBLISHED"));
        mirror.upsert(doc(anonymousContentId, TENANT, true, "失物招领 校园卡", "这是一条需要认证才能查看的匿名内容", "PUBLISHED"));
        mirror.upsert(doc(otherTenantContentId, OTHER_TENANT, false, "隔壁学校的帖子 不应跨租户命中", "隔壁学校", "PUBLISHED"));

        // 结论按数据给，不在桩里重写判定矩阵（矩阵由 JooqContentAccessGateway 一侧覆盖）：
        // 本 IT 要验的是"降级读召回之后，出口精修有没有把被拒条目降级成占位而不是丢掉"。
        verdicts.put(publicContentId, com.feige.v2.contracts.access.AccessDecision.allow());
        verdicts.put(anonymousContentId,
                com.feige.v2.contracts.access.AccessDecision.deny(com.feige.v2.kernel.error.ErrorCode.ACCESS_DENIED));
        verdicts.put(otherTenantContentId, com.feige.v2.contracts.access.AccessDecision.allow());
    }

    private SearchDocument doc(PublicId contentId, long tenantId, boolean anonymous, String text,
                               String excerpt, String state) {
        return new SearchDocument(contentId, tenantId, PublicId.random(),
                VerificationStatus.VERIFIED, AUTHOR_SCHOOL, POLICY_VERSION, anonymous, text,
                excerpt, null, List.of(), state, 0L, Instant.parse("2026-09-20T07:00:00Z"),
                Instant.parse("2026-09-20T07:30:00Z"));
    }

    /**
     * "全公开"的策略结论：可读学校必须显式列出 {@code AUTHOR_SCHOOL}。
     *
     * <p>空集在生产里不是"不设限"而是<b>只允许无学校归属的文档</b>
     * （{@code JooqSearchMirrorStore.query} 的 fail-closed 分支 {@code AUTHOR_SCHOOL_ID IS NULL}）。
     * 之前这里传空集，两条"应当命中"的用例其实一直在断言一个恒空的集合，
     * 连"跨租户永不命中"那条也是以错误的理由通过——修好后它才真的在校验租户谓词。
     */
    private static PolicyFilter permissiveFilter() {
        return new PolicyFilter(TENANT, POLICY_VERSION, Set.of(AUTHOR_SCHOOL), false, false, false, null, null,
                Set.of());
    }

    private ViewerAccess verifiedViewer() {
        return new ViewerAccess(PublicId.random(), ActorRole.STUDENT, TENANT,
                VerificationStatus.VERIFIED, TENANT, POLICY_VERSION);
    }

    private ViewerAccess unverifiedViewer() {
        return new ViewerAccess(PublicId.random(), ActorRole.STUDENT, TENANT,
                VerificationStatus.UNVERIFIED, null, POLICY_VERSION);
    }

    @Test
    @DisplayName("降级命中 MySQL 镜像，不脱敏")
    void degradedHitsMirror() {
        var viewer = verifiedViewer();
        var results = search.search(viewer, "望远镜", 20, null, SearchQuery.Sort.RELEVANCE);
        assertThat(results.backend()).isEqualTo(SearchHit.Backend.MYSQL_MIRROR);
        assertThat(results.hits()).isNotEmpty();
        assertThat(results.hits()).allMatch(h -> !h.masked());
    }

    @Test
    @DisplayName("匿名内容对未认证读者脱敏")
    void anonymousMaskedForUnverified() {
        var viewer = unverifiedViewer();
        var results = search.search(viewer, "校园卡", 20, null, SearchQuery.Sort.RELEVANCE);
        assertThat(results.backend()).isEqualTo(SearchHit.Backend.MYSQL_MIRROR);
        assertThat(results.hits()).isNotEmpty();
        assertThat(results.hits()).allMatch(SearchHit::masked);
    }

    @Test
    @DisplayName("跨租户永不命中")
    void crossTenantNeverHits() {
        var viewer = verifiedViewer();
        var results = search.search(viewer, "隔壁学校", 20, null, SearchQuery.Sort.RELEVANCE);
        assertThat(results.hits()).isEmpty();
    }

    /**
     * 热词在同一 (tenant, word, bucket) 上真累加——第二条语句必须走 {@code ON DUPLICATE KEY UPDATE} 分支。
     *
     * <p>这段形状此前在真库上必崩：jOOQ 把插入值渲染成 {@code AS excluded} 行别名后，
     * 冲突分支里不限定的 {@code hits} 是歧义列（MySQL 8 报 ERROR 1052），
     * 而单测只拿 MockConnection 断言 SQL 文本，把这条错语句的形状钉成了"契约"。
     */
    @Test
    @DisplayName("热词累加：同词第二次检索走 ODKU 分支而不是覆盖")
    void hotWordAccumulatesInsteadOfOverwriting() {
        var viewer = verifiedViewer();
        long before = hotWordHits("望远镜");

        search.search(viewer, "望远镜", 20, null, SearchQuery.Sort.RELEVANCE);
        search.search(viewer, "望远镜", 20, null, SearchQuery.Sort.RELEVANCE);

        // 其它用例也会搜同一个词，所以按"增量 = 2"断言，不钉绝对值。
        assertThat(hotWordHits("望远镜") - before).as("两次可读检索各累加 1").isEqualTo(2L);
    }

    private long hotWordHits(String word) {
        return mirror.hotWords(TENANT, Instant.parse("2026-09-19T00:00:00Z"), 50).stream()
                .filter(entry -> entry.word().equals(word))
                .mapToLong(com.feige.v2.platform.port.SearchMirrorStore.HotWord::hits)
                .sum();
    }

    /**
     * 策略网关桩：只负责把 {@link SearchDegradedReadIT#verdicts} 里的结论交出去。
     *
     * <p>此前它对 {@code decideBatch} 直接抛"降级读 IT 不做批量判定"——那与生产实现相反：
     * {@code SearchApplicationService.sanitize} 一定先召回再逐条精修，判定缺失一律按拒绝处理。
     * 于是两条"应当命中"的用例从来没跑到断言（早前是恒空集合，修好召回范围后是这里抛异常）。
     */
    private static final class PolicyGate implements com.feige.v2.platform.port.ContentAccessGateway {

        private final java.util.Map<PublicId, com.feige.v2.contracts.access.AccessDecision> verdicts;

        PolicyGate(java.util.Map<PublicId, com.feige.v2.contracts.access.AccessDecision> verdicts) {
            this.verdicts = verdicts;
        }

        @Override
        public com.feige.v2.contracts.access.AccessDecision decide(
                com.feige.v2.contracts.access.ViewerAccess viewer,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot snapshot) {
            throw new IllegalStateException("降级读 IT 不做单条判定");
        }

        @Override
        public java.util.Map<PublicId, com.feige.v2.contracts.access.AccessDecision> decideBatch(
                com.feige.v2.contracts.access.ViewerAccess viewer, java.util.Collection<PublicId> contentIds) {
            java.util.Map<PublicId, com.feige.v2.contracts.access.AccessDecision> out =
                    new java.util.LinkedHashMap<>();
            for (PublicId id : contentIds) {
                // 没登记的结论返回 null 是有意的：sanitize 对缺失判定按拒绝兜底，这条路径也要有人走。
                out.put(id, verdicts.get(id));
            }
            return out;
        }

        @Override
        public java.util.Optional<com.feige.v2.contracts.access.ContentVisibilitySnapshot> visibilitySnapshot(
                PublicId contentId) {
            return java.util.Optional.empty();
        }

        @Override
        public PolicyFilter policyFilterFor(com.feige.v2.contracts.access.ViewerAccess viewer) {
            return permissiveFilter();
        }

        @Override
        public com.feige.v2.contracts.access.SchoolAccessPolicyMode policyMode(long tenantId) {
            throw new IllegalStateException("降级读 IT 不读策略模式");
        }

        @Override
        public long currentPolicyVersion(long tenantId) {
            return POLICY_VERSION;
        }

        @Override
        public java.util.List<PublicId> exposedAuthorIds(
                java.util.Collection<com.feige.v2.contracts.access.ContentVisibilitySnapshot> snapshots) {
            return java.util.List.of();
        }
    }
}
