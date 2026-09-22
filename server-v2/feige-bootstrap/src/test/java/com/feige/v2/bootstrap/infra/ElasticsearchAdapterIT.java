package com.feige.v2.bootstrap.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.http.JdkHttpTransport;
import com.feige.v2.infrastructure.search.ElasticsearchSearchAdapter;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.platform.search.SearchQuery;

/**
 * {@link ElasticsearchSearchAdapter} 在<b>真 ES 8.17</b>（与 docker-v2 同版本）上的端到端：
 * 建索引 → 批量写入 → 策略过滤检索（学校范围/认证/denied states 逐条下推）→ mget 回读 →
 * docCount → 别名原子切换（重建无感）→ 删除。镜像版本与 docker-v2/docker-compose.yml 一致。
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("真 Elasticsearch：SearchPort 全生命周期")
class ElasticsearchAdapterIT {

    private static final String ALIAS = "feige_v2_content";

    private final GenericContainer<?> es = new GenericContainer<>(
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:8.17.0"))
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/").forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(4)));

    private ElasticsearchSearchAdapter adapter;
    private final HttpClient refreshClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).build();

    private PublicId docPublicNoSchool;
    private PublicId docSchoolScoped;
    private PublicId docUnverifiedAuthor;
    private PublicId docHidden;

    @BeforeAll
    void start() throws SearchPort.SearchUnavailableException, IOException, InterruptedException {
        es.start();
        adapter = new ElasticsearchSearchAdapter(
                new JdkHttpTransport(Duration.ofSeconds(2), false),
                "http://" + es.getHost() + ":" + es.getMappedPort(9200),
                ALIAS, null, null, Duration.ofSeconds(10), null);
        adapter.ensureIndex("feige_v2_content_v1", 1);
        // 首次部署形态：读别名挂到 v1（读路径永远查别名）
        adapter.swapReadAlias(ALIAS, null, "feige_v2_content_v1");

        docPublicNoSchool = PublicId.random();
        docSchoolScoped = PublicId.random();
        docUnverifiedAuthor = PublicId.random();
        docHidden = PublicId.random();
        adapter.indexBatch("feige_v2_content_v1", List.of(
                document(docPublicNoSchool, null, VerificationStatus.VERIFIED, "PUBLISHED", "高等数学复习资料大全"),
                document(docSchoolScoped, 3L, VerificationStatus.VERIFIED, "PUBLISHED", "高等数学笔记第三版"),
                document(docUnverifiedAuthor, null, VerificationStatus.UNVERIFIED, "PUBLISHED", "高等数学押题"),
                document(docHidden, 3L, VerificationStatus.VERIFIED, "HIDDEN", "高等数学被隐藏的内容")));
        refresh();
    }

    @AfterAll
    void stop() {
        es.stop();
    }

    private SearchDocument document(PublicId contentId, Long schoolId, VerificationStatus verification,
                                    String state, String text) {
        return new SearchDocument(contentId, 7L, PublicId.random(), verification, schoolId, 1L, false,
                text, "占位摘要", null, List.of(), state, 10L,
                Instant.parse("2026-09-01T00:00:00Z"), Instant.now());
    }

    private void refresh() throws IOException, InterruptedException {
        refreshClient.send(HttpRequest.newBuilder(
                        URI.create("http://" + es.getHost() + ":" + es.getMappedPort(9200) + "/" + ALIAS + "/_refresh"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** 读者：租户 7、已认证（校 3）、可读学校范围 {3}。 */
    private PolicyFilter readerFilter(Set<Long> schools) {
        return new PolicyFilter(7L, 1L, schools, false, true, false, 3L, null, Set.of("DELETED", "HIDDEN"));
    }

    private List<PublicId> searchIds(PolicyFilter filter, String keyword) throws Exception {
        return adapter.search(new SearchQuery(keyword, filter, 50, null, SearchQuery.Sort.NEWEST))
                .hits().stream().map(hit -> hit.contentId()).collect(Collectors.toList());
    }

    @Test
    @DisplayName("检索：命中可读文档；HIDDEN 状态、无学校范围的认证内容按过滤排除")
    void searchHonorsPolicyFilter() throws Exception {
        List<PublicId> hits = searchIds(readerFilter(Set.of(3L)), "高等数学");
        assertThat(hits).containsExactlyInAnyOrder(docPublicNoSchool, docSchoolScoped, docUnverifiedAuthor);
    }

    @Test
    @DisplayName("学校范围空集 = 只召回无学校范围的公开文档（与 MySQL 镜像同语义）")
    void emptySchoolScopeNarrowsToUnscopedOnly() throws Exception {
        List<PublicId> hits = searchIds(readerFilter(Set.of()), "高等数学");
        assertThat(hits).containsExactlyInAnyOrder(docPublicNoSchool, docUnverifiedAuthor);
    }

    @Test
    @DisplayName("verifiedOnly：未认证作者的文档不召回（A/B 均认证作者，C 未认证被排除）")
    void verifiedOnlyFilter() throws Exception {
        PolicyFilter filter = new PolicyFilter(7L, 1L, Set.of(3L), true, true, false, 3L, null,
                Set.of("DELETED", "HIDDEN"));
        List<PublicId> hits = searchIds(filter, "高等数学");
        assertThat(hits).containsExactlyInAnyOrder(docPublicNoSchool, docSchoolScoped);
    }

    @Test
    @DisplayName("fetch/_mget 回读文档与写入一致；缺失的 ID 不出现")
    void fetchReturnsWrittenDocuments() throws Exception {
        List<SearchDocument> fetched = adapter.fetch("feige_v2_content_v1",
                List.of(docPublicNoSchool, PublicId.random()));
        assertThat(fetched).hasSize(1);
        assertThat(fetched.getFirst().contentId()).isEqualTo(docPublicNoSchool);
        assertThat(fetched.getFirst().searchableText()).contains("高等数学");
    }

    @Test
    @DisplayName("docCount：别名计数")
    void docCountsAlias() throws Exception {
        assertThat(adapter.docCount(ALIAS)).isEqualTo(4L);
    }

    @Test
    @DisplayName("别名原子切换：切到 v2 后旧索引写入从读路径消失，读路径无感（切换后还原）")
    void swapReadAliasIsAtomic() throws Exception {
        try {
            adapter.ensureIndex("feige_v2_content_v2", 1);
            adapter.indexBatch("feige_v2_content_v2", List.of(
                    document(docPublicNoSchool, null, VerificationStatus.VERIFIED, "PUBLISHED",
                            "高等数学复习资料大全")));
            adapter.swapReadAlias(ALIAS, "feige_v2_content_v1", "feige_v2_content_v2");
            refresh();
            assertThat(adapter.docCount(ALIAS)).isEqualTo(1L);
            List<PublicId> hits = searchIds(readerFilter(Set.of(3L)), "高等数学");
            assertThat(hits).containsExactly(docPublicNoSchool);
        } finally {
            // 还原读别名，保证其余用例与 v1 上的事实互不感知
            adapter.swapReadAlias(ALIAS, "feige_v2_content_v2", "feige_v2_content_v1");
            refresh();
        }
    }

    @Test
    @DisplayName("delete：按读别名删除后检索不再命中（自建文档，不依赖其他用例）")
    void deleteRemovesFromReadPath() throws Exception {
        PublicId doomed = PublicId.random();
        adapter.indexBatch(ALIAS, List.of(
                document(doomed, null, VerificationStatus.VERIFIED, "PUBLISHED", "待删除的一次性检索目标")));
        refresh();
        assertThat(searchIds(readerFilter(Set.of(3L)), "一次性检索目标")).containsExactly(doomed);
        adapter.delete(doomed);
        refresh();
        assertThat(searchIds(readerFilter(Set.of(3L)), "一次性检索目标")).isEmpty();
    }
}
