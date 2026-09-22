package com.feige.v2.infrastructure.search;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.infrastructure.http.HttpTransport;
import com.feige.v2.infrastructure.http.ResilientHttp;
import com.feige.v2.infrastructure.observability.AdapterMetrics;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchHit;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.platform.search.SearchQuery;

/**
 * {@link SearchPort} 的 Elasticsearch 8.x REST 实现（JDK HttpClient + _bulk/_search/_aliases，
 * V2 约定不引入厂商 SDK）。
 *
 * <p>三条与端口 javadoc 对齐的硬规则：
 * <ul>
 *   <li><b>读路径永远查别名</b>：端口入参拿不到别名（{@link #search}/{@link #delete} 只有
 *       业务参数），因此读别名是构造参数（与 {@code SearchApplicationService.readAlias()} 同一
 *       配置键）；物理索引只出现在 {@link #ensureIndex}/{@link #indexBatch}/
 *       {@link #swapReadAlias} 这些维护面方法里，重建期间对读者无感；</li>
 *   <li><b>PolicyFilter 必须全部落成 bool filter</b>：tenant、denied states、学校范围
 *       （空集=只命中无学校范围的公开文档）、verified-only、同校、游标——与
 *       {@code JooqSearchMirrorStore#query} 的 MySQL WHERE 逐条对齐（两后端同语义，
 *       降级不放宽），配对性由单测逐条件断言；</li>
 *   <li><b>可用性探测带缓存</b>：{@link #available()} 是热路径第一道短路，不允许每个请求
 *       都真打一次集群探活——3 秒内复用上一次结论，故障时降级路径（MySQL 镜像）自己兜住读流量。</li>
 * </ul>
 */
public final class ElasticsearchSearchAdapter implements SearchPort {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final Duration PROBE_TTL = Duration.ofSeconds(3);
    private static final Set<Integer> RETRY_STATUSES = Set.of(429, 500, 502, 503, 504);

    private final ResilientHttp http;
    private final String baseUri;
    private final String authorization;
    private final String readAlias;
    private final Duration requestTimeout;

    private final Object probeLock = new Object();
    private volatile boolean probeAvailable;
    private volatile Instant probeAt = Instant.EPOCH;

    public ElasticsearchSearchAdapter(HttpTransport transport, String baseUri, String readAlias,
                                      String username, String password, Duration requestTimeout,
                                      AdapterMetrics metrics) {
        this.http = new ResilientHttp(Objects.requireNonNull(transport, "transport"), "elasticsearch",
                metrics == null ? AdapterMetrics.noop() : metrics);
        this.baseUri = normalize(baseUri);
        this.readAlias = Objects.requireNonNull(readAlias, "readAlias").trim();
        if (this.readAlias.isEmpty()) {
            throw new IllegalArgumentException("readAlias 不能为空：读路径只查别名");
        }
        this.authorization = username == null || username.isBlank() ? null
                : "Basic " + Base64.getEncoder().encodeToString(
                        (username.trim() + ":" + (password == null ? "" : password.trim()))
                                .getBytes(StandardCharsets.UTF_8));
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
    }

    @Override
    public String backend() {
        return "elasticsearch";
    }

    @Override
    public boolean available() {
        Instant now = Instant.now();
        if (now.isBefore(probeAt.plus(PROBE_TTL))) {
            return probeAvailable;
        }
        synchronized (probeLock) {
            if (now.isBefore(probeAt.plus(PROBE_TTL))) {
                return probeAvailable;
            }
            boolean reachable;
            try {
                HttpTransport.Response response = http.call("ping",
                        new HttpTransport.Request("GET", baseUri + "/", headers(), null,
                                requestTimeout, requestTimeout),
                        retryPolicy());
                reachable = response.status() == 200;
            } catch (RuntimeException unreachable) {
                reachable = false;
            }
            probeAvailable = reachable;
            probeAt = Instant.now();
            return reachable;
        }
    }

    @Override
    public void ensureIndex(String indexName, int mappingVersion) throws SearchUnavailableException {
        Map<String, Object> mappings = new LinkedHashMap<>();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("mapping_version", mappingVersion);
        mappings.put("_meta", meta);
        mappings.put("properties", indexProperties());
        try {
            HttpTransport.Response response = call("ensure-index", "PUT", "/" + indexName,
                    Map.of("mappings", mappings), null);
            if (response.status() == 200 || response.status() == 201) {
                return;
            }
            // 并发/重复建索引是幂等终态：resource_already_exists_exception 按成功处理
            JsonNode error = MAPPER.readTree(response.body()).path("error");
            if (response.status() == 400 && "resource_already_exists_exception".equals(error.path("type").asText())) {
                return;
            }
            throw new SearchUnavailableException("建索引失败 " + indexName + " HTTP " + response.status()
                    + ": " + snippet(response), true);
        } catch (IOException | UncheckedIOException ex) {
            throw new SearchUnavailableException("建索引网络失败: " + indexName, ex);
        }
    }

    @Override
    public void indexBatch(String indexName, List<SearchDocument> documents) throws SearchUnavailableException {
        Objects.requireNonNull(documents, "documents");
        if (documents.isEmpty()) {
            return;
        }
        StringBuilder ndjson = new StringBuilder();
        for (SearchDocument document : documents) {
            ndjson.append("{\"index\":{\"_index\":\"").append(indexName).append("\",\"_id\":\"")
                    .append(document.contentId().value()).append("\"}}\n")
                    .append(toJson(toSource(document))).append('\n');
        }
        try {
            HttpTransport.Response response = call("index-batch", "POST", "/_bulk?refresh=false",
                    ndjson.toString().getBytes(StandardCharsets.UTF_8), "application/x-ndjson");
            if (response.status() != 200 && response.status() != 201) {
                throw new SearchUnavailableException("索引写入失败 HTTP " + response.status()
                        + ": " + snippet(response), true);
            }
            if (MAPPER.readTree(response.body()).path("errors").asBoolean()) {
                throw new SearchUnavailableException("索引写入存在逐条失败（_bulk errors=true）", true);
            }
        } catch (IOException | UncheckedIOException ex) {
            throw new SearchUnavailableException("索引写入网络失败", ex);
        }
    }

    @Override
    public void delete(PublicId contentId) throws SearchUnavailableException {
        try {
            HttpTransport.Response response = http.call("index-delete",
                    new HttpTransport.Request("DELETE",
                            baseUri + "/" + readAlias + "/_doc/" + contentId.value(), headers(), null,
                            requestTimeout, requestTimeout),
                    retryPolicy());
            // 404 result=not_found 是幂等终态（内容本来就不在索引里）
            if (response.status() == 200 || response.status() == 404) {
                return;
            }
            throw new SearchUnavailableException("索引删除失败 HTTP " + response.status() + ": " + snippet(response),
                    true);
        } catch (UncheckedIOException ex) {
            throw new SearchUnavailableException("索引删除网络失败", ex);
        }
    }

    @Override
    public SearchHit.Results search(SearchQuery query) throws SearchUnavailableException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("size", query.limit());
        body.put("query", searchQueryOf(query));
        body.put("sort", sortOf(query.sort()));
        List<SearchHit> hits = new ArrayList<>();
        try {
            HttpTransport.Response response = call("search", "POST", "/" + readAlias + "/_search", body, null);
            if (response.status() == 404) {
                // 读别名还没挂载（首次部署/重建窗口）：按"后端暂不可用"降级，而不是给用户空结果
                throw new SearchUnavailableException("读别名尚未挂载（索引未建或重建窗口中）", true);
            }
            if (response.status() != 200) {
                throw new SearchUnavailableException("检索失败 HTTP " + response.status() + ": " + snippet(response),
                    true);
            }
            for (JsonNode hit : MAPPER.readTree(response.body()).path("hits").path("hits")) {
                hits.add(toHit(MAPPER.convertValue(hit.path("_source"), MAP_TYPE)));
            }
        } catch (IOException | UncheckedIOException ex) {
            throw new SearchUnavailableException("检索网络失败", ex);
        }
        PublicId nextCursor = hits.size() >= query.limit() && !hits.isEmpty()
                ? hits.get(hits.size() - 1).contentId() : null;
        return new SearchHit.Results(hits, nextCursor, nextCursor != null, SearchHit.Backend.ELASTICSEARCH);
    }

    @Override
    public List<SearchDocument> fetch(String indexName, Collection<PublicId> contentIds)
            throws SearchUnavailableException {
        if (contentIds == null || contentIds.isEmpty()) {
            return List.of();
        }
        Map<String, Object> body = Map.of("ids", contentIds.stream().map(PublicId::value).toList());
        try {
            HttpTransport.Response response = call("mget", "POST", "/" + indexName + "/_mget", body, null);
            if (response.status() != 200) {
                throw new SearchUnavailableException("批量取回失败 HTTP " + response.status(), true);
            }
            List<SearchDocument> documents = new ArrayList<>();
            for (JsonNode entry : MAPPER.readTree(response.body()).path("docs")) {
                if (entry.path("found").asBoolean()) {
                    documents.add(toDocument(entry.path("_source"), entry.path("_id").asText()));
                }
            }
            return documents;
        } catch (IOException | UncheckedIOException ex) {
            throw new SearchUnavailableException("批量取回网络失败", ex);
        }
    }

    @Override
    public long docCount(String indexName) throws SearchUnavailableException {
        try {
            HttpTransport.Response response = http.call("doc-count",
                    new HttpTransport.Request("GET", baseUri + "/" + indexName + "/_count", headers(), null,
                            requestTimeout, requestTimeout),
                    retryPolicy());
            if (response.status() == 404) {
                return 0L;
            }
            if (response.status() != 200) {
            throw new SearchUnavailableException("docCount 失败 HTTP " + response.status(), true);
            }
            return MAPPER.readTree(response.body()).path("count").asLong();
        } catch (IOException ex) {
            throw new SearchUnavailableException("docCount 网络失败", ex);
        }
    }

    @Override
    public void swapReadAlias(String aliasName, String fromIndex, String toIndex)
            throws SearchUnavailableException {
        List<Map<String, Object>> actions = new ArrayList<>(2);
        if (fromIndex != null && !fromIndex.isBlank()) {
            actions.add(aliasAction("remove", fromIndex, aliasName));
        }
        actions.add(aliasAction("add", toIndex, aliasName));
        try {
            HttpTransport.Response response = call("swap-alias", "POST", "/_aliases",
                    Map.of("actions", actions), null);
            if (response.status() != 200) {
                throw new SearchUnavailableException("别名切换失败 HTTP " + response.status()
                        + ": " + snippet(response), true);
            }
        } catch (IOException | UncheckedIOException ex) {
            throw new SearchUnavailableException("别名切换网络失败", ex);
        }
    }

    // ---------------------------------------------------------------- ES 查询翻译（与 MySQL 镜像同语义）

    private Map<String, Object> searchQueryOf(SearchQuery query) {
        PolicyFilter filter = query.filter();
        List<Map<String, Object>> conditions = new ArrayList<>();
        conditions.add(Map.of("term", Map.of("tenant_id", filter.tenantId())));
        if (!filter.deniedStates().isEmpty()) {
            conditions.add(Map.of("bool", Map.of("must_not",
                    List.of(Map.of("terms", Map.of("state", filter.deniedStates()))))));
        }
        if (filter.sameSchoolOnly()) {
            conditions.add(Map.of("term", Map.of("author_school_id", filter.readerVerificationSchoolId())));
        } else if (filter.readableSchoolIds().isEmpty()) {
            // 空集 = 只命中不受学校范围限制的文档（author_school_id 为空的公开内容）
            conditions.add(Map.of("bool", Map.of("must_not",
                    List.of(Map.of("exists", Map.of("field", "author_school_id"))))));
        } else {
            conditions.add(Map.of("bool", Map.of(
                    "should", List.of(
                            Map.of("bool", Map.of("must_not",
                                    List.of(Map.of("exists", Map.of("field", "author_school_id"))))),
                            Map.of("terms", Map.of("author_school_id", filter.readableSchoolIds()))),
                    "minimum_should_match", 1)));
        }
        if (filter.verifiedOnly()) {
            conditions.add(Map.of("term", Map.of("author_verification", "VERIFIED")));
        }
        if (query.cursor() != null) {
            // content_id 是 UUIDv7（时间序），keyword 字段按字节序比较即时间序比较
            conditions.add(Map.of("range", Map.of("content_id", Map.of("lt", query.cursor().value()))));
        }
        Map<String, Object> bool = new LinkedHashMap<>();
        bool.put("filter", conditions);
        String keyword = query.keyword() == null ? "" : query.keyword().trim();
        if (!keyword.isEmpty()) {
            bool.put("must", List.of(Map.of("match_phrase", Map.of("searchable_text", keyword))));
        }
        return Map.of("bool", bool);
    }

    private static List<Map<String, Object>> sortOf(SearchQuery.Sort sort) {
        return switch (sort) {
            case NEWEST -> List.of(Map.of("published_at", "desc"), Map.of("content_id", "desc"));
            case HOT -> List.of(Map.of("engagement_score", "desc"), Map.of("content_id", "desc"));
            case RELEVANCE -> List.of(Map.of("_score", "desc"), Map.of("content_id", "desc"));
        };
    }

    private static Map<String, Object> indexProperties() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("content_id", Map.of("type", "keyword"));
        properties.put("tenant_id", Map.of("type", "long"));
        properties.put("author_id", Map.of("type", "keyword"));
        properties.put("author_verification", Map.of("type", "keyword"));
        properties.put("author_school_id", Map.of("type", "long"));
        properties.put("policy_version", Map.of("type", "long"));
        properties.put("anonymous", Map.of("type", "boolean"));
        properties.put("searchable_text", Map.of("type", "text"));
        properties.put("excerpt_if_denied", Map.of("type", "keyword"));
        properties.put("board_id", Map.of("type", "keyword"));
        properties.put("topic_ids", Map.of("type", "keyword"));
        properties.put("state", Map.of("type", "keyword"));
        properties.put("engagement_score", Map.of("type", "long"));
        properties.put("published_at", Map.of("type", "date"));
        properties.put("indexed_at", Map.of("type", "date"));
        return properties;
    }

    // ---------------------------------------------------------------- 编解码

    private static Map<String, Object> toSource(SearchDocument document) {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("content_id", document.contentId().value());
        source.put("tenant_id", document.tenantId());
        source.put("author_id", document.authorId().value());
        source.put("author_verification",
                document.authorVerification() == null ? null : document.authorVerification().name());
        source.put("author_school_id", document.authorSchoolId());
        source.put("policy_version", document.policyVersion());
        source.put("anonymous", document.anonymous());
        source.put("searchable_text", document.searchableText());
        source.put("excerpt_if_denied", document.excerptIfDenied());
        source.put("board_id", document.boardId() == null ? null : document.boardId().value());
        source.put("topic_ids", document.topicIds());
        source.put("state", document.state());
        source.put("engagement_score", document.engagementScore());
        source.put("published_at", document.publishedAt() == null ? null : document.publishedAt().toString());
        source.put("indexed_at", document.indexedAt() == null ? null : document.indexedAt().toString());
        return source;
    }

    private static SearchDocument toDocument(JsonNode source, String documentId) {
        return new SearchDocument(
                PublicId.parse(source.path("content_id").asText(documentId)),
                source.path("tenant_id").asLong(),
                PublicId.parse(source.path("author_id").asText()),
                source.hasNonNull("author_verification")
                        ? VerificationStatus.valueOf(source.path("author_verification").asText()) : null,
                source.hasNonNull("author_school_id") ? source.path("author_school_id").asLong() : null,
                source.path("policy_version").asLong(),
                source.path("anonymous").asBoolean(),
                source.path("searchable_text").asText(),
                source.path("excerpt_if_denied").asText(),
                source.hasNonNull("board_id") ? PublicId.parse(source.path("board_id").asText()) : null,
                toList(source.path("topic_ids")),
                source.path("state").asText(),
                source.path("engagement_score").asLong(),
                source.hasNonNull("published_at") ? Instant.parse(source.path("published_at").asText()) : null,
                source.hasNonNull("indexed_at") ? Instant.parse(source.path("indexed_at").asText()) : null);
    }

    private static List<String> toList(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode entry : array) {
            values.add(entry.asText());
        }
        return values;
    }

    private static SearchHit toHit(Map<String, Object> source) {
        return SearchHit.readable(
                PublicId.parse(text(source, "content_id")),
                number(source, "tenant_id"),
                text(source, "searchable_text"),
                PublicId.parse(text(source, "author_id")),
                source.get("published_at") == null ? null : Instant.parse(text(source, "published_at")),
                number(source, "engagement_score"));
    }

    private static String text(Map<String, Object> source, String field) {
        Object value = source.get(field);
        return value == null ? null : String.valueOf(value);
    }

    private static long number(Map<String, Object> source, String field) {
        Object value = source.get(field);
        return value instanceof Number numeric ? numeric.longValue() : Long.parseLong(String.valueOf(value));
    }

    private static String toJson(Map<String, Object> source) {
        try {
            return MAPPER.writeValueAsString(source);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private HttpTransport.Response call(String operation, String method, String path, Object body, String contentType)
            throws IOException {
        byte[] payload = body instanceof byte[] raw ? raw
                : body == null ? null : toJsonBytes(body);
        Map<String, String> headers = headers();
        // ES 8 对带 body 的请求强制校验 Content-Type，缺省 406
        headers.put("Content-Type", contentType != null ? contentType : "application/json");
        return http.call(operation, new HttpTransport.Request(method, baseUri + path, headers,
                payload, requestTimeout, requestTimeout), retryPolicy());
    }

    private static byte[] toJsonBytes(Object body) {
        try {
            return MAPPER.writeValueAsBytes(body);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        if (authorization != null) {
            headers.put("Authorization", authorization);
        }
        return headers;
    }

    private static ResilientHttp.ErrorPolicy retryPolicy() {
        return new ResilientHttp.ErrorPolicy() {
            @Override public Set<Integer> retryStatuses() {
                return RETRY_STATUSES;
            }

            @Override public RuntimeException translate(HttpTransport.Response response) {
                return null;
            }
        };
    }

    private static Map<String, Object> aliasAction(String action, String index, String alias) {
        return Map.of(action, Map.of("index", index, "alias", alias));
    }

    private static String snippet(HttpTransport.Response response) {
        String body = new String(response.body(), StandardCharsets.UTF_8);
        return body.length() > 200 ? body.substring(0, 200) + "…" : body;
    }

    private static String normalize(String baseUri) {
        String trimmed = Objects.requireNonNull(baseUri, "baseUri").trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
