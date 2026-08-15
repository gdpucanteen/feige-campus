package com.feige.service.domain.ai.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.ai.service.EsSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Elasticsearch搜索Service实现
 * 
 * 使用OkHttp + REST API 直连ES，避免spring-data-es版本兼容问题
 * 索引: feige_content
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EsSearchServiceImpl implements EsSearchService {

    @Value("${elasticsearch.scheme:https}")
    private String scheme;

    @Value("${elasticsearch.host:localhost}")
    private String host;

    @Value("${elasticsearch.port:9200}")
    private int port;

    @Value("${elasticsearch.username:elastic}")
    private String username;

    @Value("${elasticsearch.password:}")
    private String password;

    @Value("${elasticsearch.enabled:false}")
    private boolean enabled;

    private static final String INDEX_NAME = "feige_content";
    // ES搜索结果最大条数上限，防止恶意请求压垮ES
    private static final int MAX_SEARCH_SIZE = 100;
    // INFRA-057修复: 注入Spring管理的ObjectMapper Bean, 不再new ObjectMapper()
    private final ObjectMapper objectMapper;
    // INFRA-057修复: 注入共享OkHttpClient Bean, 不再new OkHttpClient.Builder()
    private final OkHttpClient httpClient;

    private String esUrl() {
        // T6修复: 从配置读取scheme，不再硬编码http://
        return scheme + "://" + host + ":" + port;
    }

    private Request.Builder authRequest(String url) {
        Request.Builder builder = new Request.Builder().url(url);
        if (username != null && !username.isEmpty() && password != null && !password.isEmpty()) {
            String credential = okhttp3.Credentials.basic(username, password);
            builder.header("Authorization", credential);
        }
        return builder;
    }

    @Override
    public boolean isAvailable() {
        if (!enabled) return false;
        try {
            Request request = authRequest(esUrl() + "/_cluster/health").get().build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful()) {
                    // P16修复: 确保索引映射包含completion字段
                    ensureIndexMapping();
                    return true;
                }
                return false;
            }
        } catch (Exception e) {
            // E7修复: ES不可用应ERROR级别
            log.error("ES不可用: {}", e.getMessage());
            return false;
        }
    }

    /**
     * P16修复: 确保索引包含completion suggest字段映射
     */
    private void ensureIndexMapping() {
        try {
            // 检查索引是否存在
            Request checkReq = authRequest(esUrl() + "/" + INDEX_NAME).head().build();
            try (Response checkResp = httpClient.newCall(checkReq).execute()) {
                if (checkResp.code() == 404) {
                    // 索引不存在，创建带completion字段的映射
                    Map<String, Object> mapping = new LinkedHashMap<>();
                    Map<String, Object> properties = new LinkedHashMap<>();
                    properties.put("contentId", Map.of("type", "keyword"));
                    properties.put("title", Map.of("type", "text"));
                    properties.put("contentText", Map.of("type", "text"));
                    properties.put("userId", Map.of("type", "keyword"));
                    properties.put("plateId", Map.of("type", "keyword"));
                    properties.put("schoolId", Map.of("type", "integer"));
                    properties.put("contentState", Map.of("type", "integer"));
                    properties.put("upNum", Map.of("type", "integer"));
                    properties.put("createTime", Map.of("type", "date"));
                    // P16: completion suggester字段 — O(1)前缀查找
                    properties.put("titleSuggest", Map.of("type", "completion"));
                    mapping.put("mappings", Map.of("properties", properties));

                    String json = objectMapper.writeValueAsString(mapping);
                    Request createReq = authRequest(esUrl() + "/" + INDEX_NAME)
                            .put(RequestBody.create(json, MediaType.parse("application/json")))
                            .build();
                    try (Response createResp = httpClient.newCall(createReq).execute()) {
                        if (createResp.isSuccessful()) {
                            log.info("ES索引创建成功(含completion字段): {}", INDEX_NAME);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("ES索引映射检查失败(可忽略): {}", e.getMessage());
        }
    }

    @Override
    public void indexContent(Content content) {
        if (!isAvailable()) return;
        indexContentInternal(content);
    }

    /**
     * 内部索引方法 — 不检查ES可用性，由调用方保证
     */
    private void indexContentInternal(Content content) {
        try {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("contentId", content.getContentId());
            doc.put("title", content.getTitle());
            doc.put("contentText", content.getContentText());
            doc.put("userId", content.getUserId());
            doc.put("plateId", content.getPlateId());
            doc.put("schoolId", content.getSchoolId());
            doc.put("contentState", content.getContentState());
            doc.put("upNum", content.getUpNum());
            doc.put("createTime", content.getCreateTime() != null
                    ? content.getCreateTime().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) : null);
            // P16修复: 添加completion suggest字段，支持O(1)前缀查找
            if (content.getTitle() != null && !content.getTitle().isEmpty()) {
                doc.put("titleSuggest", Map.of("input", List.of(content.getTitle())));
            }

            String json = objectMapper.writeValueAsString(doc);
            Request request = authRequest(esUrl() + "/" + INDEX_NAME + "/_doc/" + content.getContentId())
                    .put(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    log.warn("ES索引失败: contentId={}, code={}", content.getContentId(), response.code());
                }
            }
        } catch (Exception e) {
            // R16修复: 补充完整stacktrace
            log.error("ES索引异常: contentId={}", content.getContentId(), e);
        }
    }

    @Override
    public void batchIndex(List<Content> contents) {
        // 修复性能: 只检查一次ES可用性，避免循环中每次indexContent都发HTTP健康检查
        if (!isAvailable()) return;
        for (Content content : contents) {
            indexContentInternal(content);
        }
    }

    @Override
    public void deleteContent(String contentId) {
        if (!isAvailable()) return;
        try {
            Request request = authRequest(esUrl() + "/" + INDEX_NAME + "/_doc/" + contentId)
                    .delete().build();
            // 修复: 使用try-with-resources确保Response对象正确关闭，避免连接泄漏
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    log.warn("ES删除索引失败: contentId={}, code={}", contentId, response.code());
                }
            }
        } catch (Exception e) {
            log.warn("ES删除索引失败: contentId={}, err={}", contentId, e.getMessage());
        }
    }

    @Override
    public List<Content> search(String keyword, int schoolId, int from, int size, Integer searchDuration) {
        if (!isAvailable()) return Collections.emptyList();
        try {
            Map<String, Object> query = new LinkedHashMap<>();
            Map<String, Object> bool = new LinkedHashMap<>();

            // must: 全文匹配
            List<Map<String, Object>> must = new ArrayList<>();
            if (keyword != null && !keyword.isEmpty()) {
                Map<String, Object> multiMatch = new LinkedHashMap<>();
                multiMatch.put("query", keyword);
                multiMatch.put("fields", List.of("title^3", "contentText"));
                must.add(Map.of("multi_match", multiMatch));
            }
            bool.put("must", must);

            // filter: schoolId + contentState
            List<Map<String, Object>> filter = new ArrayList<>();
            filter.add(Map.of("term", Map.of("schoolId", schoolId)));
            filter.add(Map.of("term", Map.of("contentState", 0)));
            if (searchDuration != null && searchDuration > 0) {
                LocalDateTime since = LocalDateTime.now().minusDays(searchDuration);
                filter.add(Map.of("range", Map.of("createTime", Map.of("gte", since.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)))));
            }
            bool.put("filter", filter);

            query.put("query", Map.of("bool", bool));
            query.put("sort", List.of(
                    Map.of("_score", "desc"),
                    Map.of("upNum", "desc")
            ));
            query.put("from", Math.max(0, from));
            // P12修复: size上限100，防止恶意请求压垮ES
            query.put("size", Math.min(size, MAX_SEARCH_SIZE));

            String json = objectMapper.writeValueAsString(query);
            Request request = authRequest(esUrl() + "/" + INDEX_NAME + "/_search")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            List<Content> results = new ArrayList<>();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.body() != null) {
                    Map<String, Object> body = objectMapper.readValue(response.body().string(),
                            new TypeReference<Map<String, Object>>() {});
                    Object hitsObj = body.get("hits");
                    // 修复: hits可能为null（ES返回错误响应时），添加null检查防止NPE
                    if (hitsObj instanceof Map<?, ?> hits) {
                        Object hitListObj = hits.get("hits");
                        if (hitListObj instanceof List<?> hitList) {
                            for (Object hitObj : hitList) {
                                if (hitObj instanceof Map<?, ?> hit) {
                                    Object sourceObj = hit.get("_source");
                                    if (sourceObj instanceof Map<?, ?>) {
                                        Content content = objectMapper.convertValue(sourceObj, Content.class);
                                        results.add(content);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return results;
        } catch (Exception e) {
            // R16修复: 补充完整stacktrace
            log.error("ES搜索异常: keyword={}", keyword, e);
            return Collections.emptyList();
        }
    }

    @Override
    public List<String> suggest(String prefix, Integer schoolId) {
        if (!isAvailable()) return Collections.emptyList();
        try {
            // P16修复: 使用completion suggester替代prefix query，实现O(1)前缀查找
            Map<String, Object> completion = new LinkedHashMap<>();
            completion.put("field", "titleSuggest");
            completion.put("size", 10);
            completion.put("skip_duplicates", true);

            Map<String, Object> suggestEntry = new LinkedHashMap<>();
            suggestEntry.put("prefix", prefix);
            suggestEntry.put("completion", completion);

            Map<String, Object> suggest = new LinkedHashMap<>();
            suggest.put("title-suggest", suggestEntry);

            Map<String, Object> query = new LinkedHashMap<>();
            query.put("suggest", suggest);

            String json = objectMapper.writeValueAsString(query);
            Request request = authRequest(esUrl() + "/" + INDEX_NAME + "/_search")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            List<String> suggestions = new ArrayList<>();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.body() != null) {
                    Map<String, Object> body = objectMapper.readValue(response.body().string(),
                            new TypeReference<Map<String, Object>>() {});
                    Object suggestResultObj = body.get("suggest");
                    if (suggestResultObj instanceof Map<?, ?> suggestResult) {
                        Object optionsObj = suggestResult.get("title-suggest");
                        if (optionsObj instanceof List<?> options) {
                            for (Object optionObj : options) {
                                if (optionObj instanceof Map<?, ?> option) {
                                    Object optsObj = option.get("options");
                                    if (optsObj instanceof List<?> opts) {
                                        for (Object optObj : opts) {
                                            if (optObj instanceof Map<?, ?> opt) {
                                                Object sourceObj = opt.get("_source");
                                                // 从_source中获取title，或从opt的text中获取
                                                if (sourceObj instanceof Map<?, ?> source && source.get("title") != null) {
                                                    suggestions.add(String.valueOf(source.get("title")));
                                                } else if (opt.get("text") != null) {
                                                    suggestions.add(String.valueOf(opt.get("text")));
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return suggestions;
        } catch (Exception e) {
            // R16修复: 补充完整stacktrace
            log.error("ES suggest异常: prefix={}", prefix, e);
            return Collections.emptyList();
        }
    }
}
