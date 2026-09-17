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
    // SVC-AI-05修复: 本地缓存标记，避免每次健康检查都发 HEAD 请求检查索引存在性
    private volatile boolean indexMappingEnsured = false;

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
                    // SVC-AI-05修复: 仅首次检查时调用 ensureIndexMapping，后续健康检查跳过
                    if (!indexMappingEnsured) {
                        ensureIndexMapping();
                        indexMappingEnsured = true;
                    }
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
            // BUG-10 修复: 与 batchIndex 统一清洗策略，contentText 做 Jsoup 清洗
            doc.put("contentText", cleanContentText(content.getContentText()));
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

    /**
     * BUG-10 修复: 统一的正文清洗策略（剥离全部 HTML 标签，仅保留文本），
     * 供 indexContentInternal 与 batchIndex 两条索引路径共用
     */
    private String cleanContentText(String contentText) {
        return contentText != null
                ? org.jsoup.Jsoup.clean(contentText, org.jsoup.safety.Safelist.none())
                : "";
    }

    @Override
    public void batchIndex(List<Content> contents) {
        // 修复性能: 只检查一次ES可用性，避免循环中每次indexContent都发HTTP健康检查
        if (!isAvailable()) return;
        // SVC-AI-06修复: 使用 ES _bulk API 批量索引，替代逐条 PUT 请求，大幅提升性能
        if (contents.isEmpty()) return;
        
        try {
            // 构建 NDJSON 格式的 bulk 请求体
            StringBuilder bulkBody = new StringBuilder();
            for (Content content : contents) {
                // action line
                bulkBody.append("{\"index\":{\"_index\":\"")
                       .append(INDEX_NAME)
                       .append("\",\"_id\":\"")
                       .append(content.getContentId())
                       .append("\"}}\n");
                
                // source line — 复用 indexContentInternal 的文档构建逻辑
                Map<String, Object> doc = new java.util.HashMap<>();
                doc.put("contentId", content.getContentId());
                doc.put("title", content.getTitle() != null ? content.getTitle() : "");
                doc.put("contentText", cleanContentText(content.getContentText()));
                doc.put("userId", content.getUserId());
                doc.put("schoolId", content.getSchoolId());
                doc.put("plateId", content.getPlateId());
                // BUG-10 修复: bulk 文档补齐 contentState/upNum —
                // search() 按 term contentState=0 过滤，缺失字段的文档永远不会被命中
                doc.put("contentState", content.getContentState());
                doc.put("upNum", content.getUpNum());
                doc.put("createTime", content.getCreateTime() != null ? content.getCreateTime().toString() : "");
                if (content.getTitle() != null && !content.getTitle().isEmpty()) {
                    doc.put("titleSuggest", Map.of("input", List.of(content.getTitle())));
                }

                bulkBody.append(objectMapper.writeValueAsString(doc)).append("\n");
            }

            // 发送 bulk 请求
            Request bulkRequest = authRequest(esUrl() + "/" + INDEX_NAME + "/_bulk")
                    .post(RequestBody.create(bulkBody.toString(), MediaType.parse("application/x-ndjson")))
                    .build();
            try (Response response = httpClient.newCall(bulkRequest).execute()) {
                if (!response.isSuccessful()) {
                    log.warn("ES bulk 索引失败: count={}, code={}", contents.size(), response.code());
                } else {
                    log.info("ES bulk 索引成功: count={}", contents.size());
                }
            }
        } catch (Exception e) {
            log.error("ES bulk 索引异常，回退到逐条索引: count={}", contents.size(), e);
            // 回退到逐条索引
            for (Content content : contents) {
                indexContentInternal(content);
            }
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
        // SVC-AI-07修复: 校验 schoolId 有效性，0 或负数可能导致查询不到结果
        // BUG-5 修复: schoolId 无效时真正跳过学校过滤（原实现只打日志，filter 仍被拼接）
        if (schoolId <= 0) {
            log.warn("ES搜索 schoolId 无效: schoolId={}, 跳过学校过滤", schoolId);
        }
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

            // filter: contentState（schoolId>0 时才加学校过滤 — BUG-5 修复）
            List<Map<String, Object>> filter = new ArrayList<>();
            if (schoolId > 0) {
                filter.add(Map.of("term", Map.of("schoolId", schoolId)));
            }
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

    // ==================== P2: 二手商品搜索 ====================

    private static final String SECONDHAND_INDEX = "feige_secondhand";

    @Override
    public void indexSecondhand(com.feige.service.domain.trade.entity.Secondhand item) {
        if (!isAvailable()) return;
        try {
            ensureSecondhandIndex();
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("id", item.getId());
            doc.put("title", item.getOrderTitle());
            doc.put("content", item.getOrderContent());
            doc.put("price", item.getOrderCost() != null ? item.getOrderCost().doubleValue() : 0);
            doc.put("originPrice", item.getOriginPrice() != null ? item.getOriginPrice().doubleValue() : null);
            doc.put("negotiable", item.getNegotiable());
            doc.put("orderImg", item.getOrderImg());
            doc.put("orderKind", item.getOrderKind());
            doc.put("schoolId", item.getSchoolId());
            doc.put("orderState", item.getOrderState());
            doc.put("publisherId", item.getPublisherId());
            doc.put("createTime", item.getCreateTime() != null ? item.getCreateTime().toString() : null);

            String json = objectMapper.writeValueAsString(doc);
            RequestBody body = RequestBody.create(json, MediaType.parse("application/json"));
            Request request = authRequest(esUrl() + "/" + SECONDHAND_INDEX + "/_doc/" + item.getId())
                    .put(body).build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    log.warn("ES索引二手商品失败: id={}, code={}", item.getId(), response.code());
                }
            }
        } catch (Exception e) {
            log.warn("ES索引二手商品异常: id={}, err={}", item.getId(), e.getMessage());
        }
    }

    @Override
    public void deleteSecondhand(String itemId) {
        if (!isAvailable()) return;
        try {
            Request request = authRequest(esUrl() + "/" + SECONDHAND_INDEX + "/_doc/" + itemId)
                    .delete().build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    log.warn("ES删除二手商品索引失败: id={}, code={}", itemId, response.code());
                }
            }
        } catch (Exception e) {
            log.warn("ES删除二手商品索引异常: id={}, err={}", itemId, e.getMessage());
        }
    }

    @Override
    public List<com.feige.service.domain.trade.entity.Secondhand> searchSecondhand(String keyword, int schoolId, int from, int size) {
        if (!isAvailable()) return Collections.emptyList();
        try {
            Map<String, Object> query = new LinkedHashMap<>();
            Map<String, Object> bool = new LinkedHashMap<>();

            List<Map<String, Object>> must = new ArrayList<>();
            // 全文匹配 title + content
            Map<String, Object> multiMatch = new LinkedHashMap<>();
            multiMatch.put("query", keyword);
            multiMatch.put("fields", new String[]{"title", "content"});
            must.add(Map.of("multi_match", multiMatch));

            if (schoolId > 0) {
                must.add(Map.of("term", Map.of("schoolId", schoolId)));
            }
            // 仅搜索在售商品
            must.add(Map.of("term", Map.of("orderState", 0)));

            bool.put("must", must);
            query.put("query", Map.of("bool", bool));
            int safeFrom = Math.max(0, from);
            // BUG-11 修复: 与 search() 的 MAX_SEARCH_SIZE 保护保持一致，防止恶意大 size 压垮 ES
            int safeSize = Math.min(Math.max(size, 1), MAX_SEARCH_SIZE);
            // BUG-11 修复: ES 默认 max_result_window=10000，超出必然报错（会被 catch 成空结果）
            if (safeFrom + safeSize > 10_000) {
                log.warn("ES搜索二手商品深翻页超出上限被拒绝: from={}, size={}", safeFrom, safeSize);
                return Collections.emptyList();
            }
            query.put("from", safeFrom);
            query.put("size", safeSize);
            query.put("sort", List.of(Map.of("_score", "desc"), Map.of("createTime", "desc")));

            String json = objectMapper.writeValueAsString(query);
            RequestBody body = RequestBody.create(json, MediaType.parse("application/json"));
            Request request = authRequest(esUrl() + "/" + SECONDHAND_INDEX + "/_search")
                    .post(body).build();

            List<com.feige.service.domain.trade.entity.Secondhand> results = new ArrayList<>();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    log.warn("ES搜索二手商品失败: code={}", response.code());
                    return results;
                }
                String respJson = response.body().string();
                Map<String, Object> resp = objectMapper.readValue(respJson, Map.class);
                Map<String, Object> hits = (Map<String, Object>) resp.get("hits");
                if (hits != null) {
                    List<Map<String, Object>> hitList = (List<Map<String, Object>>) hits.get("hits");
                    if (hitList != null) {
                        for (Map<String, Object> hit : hitList) {
                            Map<String, Object> source = (Map<String, Object>) hit.get("_source");
                            if (source != null && source.get("id") != null) {
                                com.feige.service.domain.trade.entity.Secondhand item = new com.feige.service.domain.trade.entity.Secondhand();
                                item.setId(String.valueOf(source.get("id")));
                                item.setOrderTitle(source.get("title") != null ? String.valueOf(source.get("title")) : null);
                                item.setOrderContent(source.get("content") != null ? String.valueOf(source.get("content")) : null);
                                if (source.get("price") != null) {
                                    item.setOrderCost(new java.math.BigDecimal(String.valueOf(source.get("price"))));
                                }
                                item.setOrderKind(source.get("orderKind") != null ? String.valueOf(source.get("orderKind")) : null);
                                if (source.get("schoolId") != null) {
                                    item.setSchoolId(((Number) source.get("schoolId")).intValue());
                                }
                                if (source.get("orderState") != null) {
                                    item.setOrderState(((Number) source.get("orderState")).intValue());
                                }
                                results.add(item);
                            }
                        }
                    }
                }
            }
            return results;
        } catch (Exception e) {
            log.error("ES搜索二手商品异常: keyword={}", keyword, e);
            return Collections.emptyList();
        }
    }

    /** 确保二手商品索引存在 */
    private void ensureSecondhandIndex() {
        try {
            Request checkReq = authRequest(esUrl() + "/" + SECONDHAND_INDEX).head().build();
            try (Response resp = httpClient.newCall(checkReq).execute()) {
                if (resp.isSuccessful()) return; // 索引已存在
            }
            // 创建索引
            String mapping = "{\"mappings\":{\"properties\":{" +
                    "\"title\":{\"type\":\"text\",\"analyzer\":\"ik_max_word\",\"search_analyzer\":\"ik_smart\"}," +
                    "\"content\":{\"type\":\"text\",\"analyzer\":\"ik_max_word\",\"search_analyzer\":\"ik_smart\"}," +
                    "\"price\":{\"type\":\"double\"}," +
                    "\"orderKind\":{\"type\":\"keyword\"}," +
                    "\"schoolId\":{\"type\":\"integer\"}," +
                    "\"orderState\":{\"type\":\"integer\"}," +
                    "\"publisherId\":{\"type\":\"keyword\"}," +
                    "\"createTime\":{\"type\":\"date\"}" +
                    "}}}";
            RequestBody body = RequestBody.create(mapping, MediaType.parse("application/json"));
            Request createReq = authRequest(esUrl() + "/" + SECONDHAND_INDEX).put(body).build();
            try (Response resp = httpClient.newCall(createReq).execute()) {
                if (resp.isSuccessful()) {
                    log.info("ES二手商品索引创建成功: {}", SECONDHAND_INDEX);
                }
            }
        } catch (Exception e) {
            log.warn("确保二手商品索引存在时异常: {}", e.getMessage());
        }
    }
}
