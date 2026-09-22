package com.feige.v2.infrastructure.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchHit;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.platform.search.SearchQuery;

/**
 * ES 适配器单测（不发网络）：重点钉两件事——
 * 1) <b>PolicyFilter 必须全部下推</b>：bool.filter 与 MySQL 镜像 WHERE 逐条对应（含
 *    "学校范围空集=只命中无学校范围文档"这条最容易翻译错的语义）；
 * 2) <b>读路径只走别名</b>：search/delete 的请求路径不允许出现物理索引。
 * 端到端行为由 Testcontainers IT 兜底。
 */
class ElasticsearchSearchAdapterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 捕获请求并按脚本响应的假传输。 */
    private static final class ScriptedTransport implements HttpTransport {

        HttpTransport.Request lastRequest;
        final AtomicReference<HttpTransport.Response> next = new AtomicReference<>(
                new HttpTransport.Response(200, Map.of(), "{\"hits\":{\"hits\":[]}}".getBytes()));

        @Override
        public Response send(Request request) {
            this.lastRequest = request;
            return next.get();
        }

        String requestBody() {
            return new String(lastRequest.body(), StandardCharsets.UTF_8);
        }
    }

    private static SearchDocument document(PublicId contentId, long schoolId, String state) {
        return new SearchDocument(contentId, 7L, PublicId.random(), VerificationStatus.VERIFIED,
                schoolId, 1L, false, "校园二手转让笔记本", "占位摘要", null, List.of("trade"),
                state, 42L, Instant.parse("2026-09-01T00:00:00Z"), Instant.parse("2026-09-01T01:00:00Z"));
    }

    private static PolicyFilter filter(Set<Long> schools) {
        return new PolicyFilter(7L, 1L, schools, false, true, false, 3L, null, Set.of("DELETED", "HIDDEN"));
    }

    @Test
    @DisplayName("search：tenant/学校范围空集/denied states/游标全部落成 bool.filter，读路径走别名")
    void searchPushesDownWholePolicyFilter() throws Exception {
        ScriptedTransport transport = new ScriptedTransport();
        ElasticsearchSearchAdapter adapter = adapter(transport);
        PublicId cursor = PublicId.random();
        adapter.search(new SearchQuery("笔记本", filter(Set.of()), 20, cursor, SearchQuery.Sort.NEWEST));

        assertThat(transport.lastRequest.url()).contains("/feige_v2_content/_search");
        JsonNode body = MAPPER.readTree(transport.requestBody());
        JsonNode conditions = body.path("query").path("bool").path("filter");
        String conditionsText = conditions.toString();
        assertThat(conditionsText).contains("\"tenant_id\":7");
        // denied states 下推为 must_not terms（Set 无序，按成员断言）
        assertThat(conditionsText).contains("\"terms\":{\"state\":[").contains("DELETED").contains("HIDDEN");
        // 空学校范围 = 只命中无学校范围的公开文档（must_not exists）
        assertThat(conditionsText).contains("\"exists\":{\"field\":\"author_school_id\"}");
        // UUIDv7 游标下推为 keyword 范围比较
        assertThat(conditionsText).contains("\"content_id\":{\"lt\":\"" + cursor.value() + "\"}");
        assertThat(body.path("query").path("bool").path("must").toString())
                .contains("match_phrase").contains("笔记本");
        // NEWEST 排序：published_at 降序 + content_id 稳定决平
        assertThat(body.path("sort").toString()).contains("published_at").contains("content_id");
        assertThat(body.path("size").asInt()).isEqualTo(20);
    }

    @Test
    @DisplayName("search：非空学校范围译成 should(无范围 OR in 集合)，不收窄也不放宽")
    void searchTranslatesSchoolScopeAsShould() throws Exception {
        ScriptedTransport transport = new ScriptedTransport();
        adapter(transport).search(new SearchQuery("", filter(Set.of(11L)), 10, null, SearchQuery.Sort.HOT));
        JsonNode body = MAPPER.readTree(transport.requestBody());
        String conditions = body.path("query").path("bool").path("filter").toString();
        assertThat(conditions).contains("\"terms\":{\"author_school_id\":[11]}");
        assertThat(conditions).contains("minimum_should_match");
    }

    @Test
    @DisplayName("search：读别名 404 = 重建窗口，抛可降级异常而不是给用户空结果")
    void searchOnMissingAliasDegrades() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(404, Map.of(),
                "{\"error\":{\"type\":\"index_not_found_exception\"}}".getBytes()));
        ElasticsearchSearchAdapter adapter = adapter(transport);
        SearchPort.SearchUnavailableException failure = catchThrowableOfType(
                () -> adapter.search(SearchQuery.of("x", filter(Set.of(1L)), 10)),
                SearchPort.SearchUnavailableException.class);
        assertThat(failure.getMessage()).contains("读别名");
        assertThat(failure.degradedOk()).isTrue();
    }

    @Test
    @DisplayName("search：命中解析回出口视图，nextCursor 取最后一条 content_id")
    void searchParsesHitsAndCursor() throws Exception {
        ScriptedTransport transport = new ScriptedTransport();
        PublicId hitId = PublicId.random();
        String source = "{\"content_id\":\"" + hitId.value() + "\",\"tenant_id\":7,"
                + "\"author_id\":\"" + PublicId.random().value() + "\",\"searchable_text\":\"转让笔记本\","
                + "\"engagement_score\":42,\"published_at\":\"2026-09-01T00:00:00Z\"}";
        transport.next.set(new HttpTransport.Response(200, Map.of(),
                ("{\"hits\":{\"hits\":[{\"_source\":" + source + "}]}}").getBytes()));
        SearchHit.Results results = adapter(transport)
                .search(new SearchQuery("笔记本", filter(Set.of()), 1, null, SearchQuery.Sort.RELEVANCE));
        assertThat(results.hits()).hasSize(1);
        assertThat(results.hits().getFirst().contentId()).isEqualTo(hitId);
        // hits(1) >= limit(1)：与 MySQL 镜像同一约定，hasMore=true，翻页由游标承接
        assertThat(results.nextCursor()).isEqualTo(hitId);
        assertThat(results.hasMore()).isTrue();
    }

    @Test
    @DisplayName("delete：按读别名删 _doc，404 not_found 视为幂等成功")
    void deleteTreatsNotFoundAsSuccess() {
        ScriptedTransport transport = new ScriptedTransport();
        PublicId contentId = PublicId.random();
        transport.next.set(new HttpTransport.Response(404, Map.of(), "{\"result\":\"not_found\"}".getBytes()));
        assertThatCode(() -> adapter(transport).delete(contentId)).doesNotThrowAnyException();
        assertThat(transport.lastRequest.url()).endsWith("/feige_v2_content/_doc/" + contentId.value());
        assertThat(transport.lastRequest.method()).isEqualTo("DELETE");
    }

    @Test
    @DisplayName("indexBatch：_bulk ndjson 每行 index 动作 + 文档源，_id=content_id")
    void indexBatchBuildsNdjson() throws Exception {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(200, Map.of(), "{\"errors\":false}".getBytes()));
        PublicId contentId = PublicId.random();
        adapter(transport).indexBatch("feige_v2_content_v2", List.of(document(contentId, 3L, "PUBLISHED")));
        assertThat(transport.lastRequest.url()).endsWith("/_bulk?refresh=false");
        assertThat(transport.lastRequest.headers().get("Content-Type")).isEqualTo("application/x-ndjson");
        String[] lines = transport.requestBody().split("\n");
        assertThat(lines).hasSize(2);
        assertThat(lines[0]).contains("\"_index\":\"feige_v2_content_v2\"").contains("\"_id\":\"" + contentId.value() + "\"");
        assertThat(MAPPER.readTree(lines[1]).path("state").asText()).isEqualTo("PUBLISHED");
        assertThat(MAPPER.readTree(lines[1]).path("searchable_text").asText()).contains("笔记本");
    }

    @Test
    @DisplayName("indexBatch：_bulk 逐条失败（errors=true）是显式异常，不是静默半成功")
    void indexBatchSurfacesPartialFailures() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(200, Map.of(), "{\"errors\":true,\"items\":[]}".getBytes()));
        assertThatThrownBy(() -> adapter(transport).indexBatch("idx", List.of(document(PublicId.random(), 1L, "PUBLISHED"))))
                .isInstanceOf(SearchPort.SearchUnavailableException.class)
                .hasMessageContaining("逐条失败");
    }

    @Test
    @DisplayName("ensureIndex：resource_already_exists_exception 幂等成功")
    void ensureIndexIsIdempotent() {
        ScriptedTransport transport = new ScriptedTransport();
        transport.next.set(new HttpTransport.Response(400, Map.of(),
                "{\"error\":{\"type\":\"resource_already_exists_exception\"}}".getBytes()));
        assertThatCode(() -> adapter(transport).ensureIndex("feige_v2_content_v2", 3)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("swapReadAlias：原子 _aliases 动作，fromIndex 为空时只 add")
    void swapReadAliasBuildsAtomicActions() throws Exception {
        ScriptedTransport transport = new ScriptedTransport();
        adapter(transport).swapReadAlias("feige_v2_content", "feige_v2_content_v1", "feige_v2_content_v2");
        assertThat(transport.lastRequest.url()).endsWith("/_aliases");
        JsonNode actions = MAPPER.readTree(transport.requestBody()).path("actions");
        assertThat(actions).hasSize(2);
        assertThat(actions.get(0).has("remove")).isTrue();
        assertThat(actions.get(1).get("add").get("index").asText()).isEqualTo("feige_v2_content_v2");
    }

    private static ElasticsearchSearchAdapter adapter(ScriptedTransport transport) {
        return new ElasticsearchSearchAdapter(transport, "http://127.0.0.1:9200", "feige_v2_content",
                null, null, Duration.ofSeconds(1), null);
    }
}
