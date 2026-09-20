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

    private JooqSearchMirrorStore mirror;
    private SearchApplicationService search;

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
                new PermissiveAccess(), envelope -> "noop", clock, "search_document_content");

        publicContentId = PublicId.random();
        anonymousContentId = PublicId.random();
        otherTenantContentId = PublicId.random();

        mirror.upsert(doc(publicContentId, TENANT, false, "校园二手市场 开学季望远镜", "校园二手市场", "PUBLISHED"));
        mirror.upsert(doc(anonymousContentId, TENANT, true, "失物招领 校园卡", "这是一条需要认证才能查看的匿名内容", "PUBLISHED"));
        mirror.upsert(doc(otherTenantContentId, OTHER_TENANT, false, "隔壁学校的帖子 不应跨租户命中", "隔壁学校", "PUBLISHED"));
    }

    private SearchDocument doc(PublicId contentId, long tenantId, boolean anonymous, String text,
                               String excerpt, String state) {
        return new SearchDocument(contentId, tenantId, PublicId.random(),
                VerificationStatus.VERIFIED, 7301L, POLICY_VERSION, anonymous, text,
                excerpt, null, List.of(), state, 0L, Instant.parse("2026-09-20T07:00:00Z"),
                Instant.parse("2026-09-20T07:30:00Z"));
    }

    private static PolicyFilter permissiveFilter() {
        return new PolicyFilter(TENANT, POLICY_VERSION, Set.of(), false, false, false, null, null, Set.of());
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

    /** 全公开策略网关：搜索降级 IT 的被测对象是"降级读"本身，策略结论固定为全公开。 */
    private static final class PermissiveAccess implements com.feige.v2.platform.port.ContentAccessGateway {

        @Override
        public com.feige.v2.contracts.access.AccessDecision decide(
                com.feige.v2.contracts.access.ViewerAccess viewer,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot snapshot) {
            throw new IllegalStateException("降级读 IT 不做单条判定");
        }

        @Override
        public java.util.Map<PublicId, com.feige.v2.contracts.access.AccessDecision> decideBatch(
                com.feige.v2.contracts.access.ViewerAccess viewer, java.util.Collection<PublicId> contentIds) {
            throw new IllegalStateException("降级读 IT 不做批量判定");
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
