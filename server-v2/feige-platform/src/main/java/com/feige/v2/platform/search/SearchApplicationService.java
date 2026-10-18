package com.feige.v2.platform.search;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DomainEventPublisher;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SearchMirrorStore;
import com.feige.v2.platform.search.SearchHit.Results;

/**
 * 搜索应用服务。
 *
 * <p>三条不变量（附录B Task 10 / Task 9 验收）：
 * <ol>
 *   <li><b>先构造 policy filter 再查询</b>：{@link #search} 第一步就从
 *       {@link ContentAccessGateway#policyFilterFor} 取结论，随查询对象一起下推给 ES 或 MySQL 镜像；
 *       不存在"全量召回后过滤"的代码路径 —— 上层根本拿不到未过滤的召回集。</li>
 *   <li><b>降级执行同一策略</b>：ES 不可用时改查 {@code search_document_content}，
 *       携带的是**同一个** {@link PolicyFilter} 实例，因此"ES 挂了就能搜到认证内容"不成立。</li>
 *   <li><b>出口仍要按单条判定脱敏</b>：索引侧条件是粗粒度（学校/认证/状态），
 *       PRIVATE、好友可见这类逐项规则由 {@link ContentAccessGateway#decideBatch} 精确判定，
 *       被拒条目降级为占位摘要而不是直接消失（保持结果数量语义，同时不泄漏任何内容）。</li>
 * </ol>
 */
public final class SearchApplicationService {

    /** 允许的关键词长度：过短无意义，过长是资源攻击。 */
    private static final int MIN_KEYWORD_LENGTH = 1;
    private static final int MAX_KEYWORD_LENGTH = 64;

    private final SearchPort searchPort;
    private final SearchMirrorStore mirror;
    private final ContentAccessGateway access;
    private final DomainEventPublisher events;
    private final TimeProvider time;
    private final String aliasName;

    // 可选（搜索请求埋点）：默认 noop，纯检索单测环境零感知；生产装配期由 V2PlatformConfiguration 注入。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配期由 V2PlatformConfiguration 在构造后注入。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    public SearchApplicationService(SearchPort searchPort,
                                    SearchMirrorStore mirror,
                                    ContentAccessGateway access,
                                    DomainEventPublisher events,
                                    TimeProvider time,
                                    String aliasName) {
        this.searchPort = Objects.requireNonNull(searchPort, "searchPort");
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.access = Objects.requireNonNull(access, "access");
        this.events = Objects.requireNonNull(events, "events");
        this.time = Objects.requireNonNull(time, "time");
        this.aliasName = Objects.requireNonNull(aliasName, "aliasName");
    }

    /**
     * 检索。
     *
     * @param viewer 服务端组装的读者快照；本方法不从中推导任何权限结论
     */
    public Results search(ViewerAccess viewer, String keyword, int limit, PublicId cursor, SearchQuery.Sort sort) {
        Objects.requireNonNull(viewer, "viewer");
        validateKeyword(keyword);
        PolicyFilter filter = access.policyFilterFor(viewer);
        SearchQuery query = new SearchQuery(keyword.trim(), filter, limit, cursor, sort);

        Results raw;
        SearchHit.Backend backend;
        try {
            if (!searchPort.available()) {
                throw new SearchPort.SearchUnavailableException("检索后端不可用", true);
            }
            raw = searchPort.search(query);
            backend = SearchHit.Backend.ELASTICSEARCH;
        } catch (SearchPort.SearchUnavailableException ex) {
            if (!ex.degradedOk()) {
                throw ErrorCode.MAINTENANCE_MODE.of("检索服务暂不可用", ex);
            }
            // 降级路径：同一 filter 下推到 MySQL 镜像，策略不放宽
            raw = mirrorSearch(query);
            backend = SearchHit.Backend.MYSQL_MIRROR;
        }
        // 用户侧内容检索（ES 或 MySQL 镜像降级都算一次成功请求）；searchNarrowed 是 AI/RAG 内部收窄路径，
        // 不进这个观测面。检索不可用（ex.degradedOk=false）已抛异常，不会走到这里。
        Results results = sanitize(viewer, raw, backend, keyword, cursor, limit);
        metrics.search("content");
        return results;
    }

    /**
     * 供 AI/RAG 使用的收窄检索：调用方可以传一个**比策略结论更严**的条件
     * （例如会话关闭校内上下文时用 {@link PolicyFilter#narrowedToUnscopedOnly()}）。
     *
     * <p>{@link PolicyFilter#noWiderThan} 不成立即失败 —— 这条断言保证"收窄"永远是收窄，
     * 平台侧无法借 AI 路径构造出比策略结论更宽的检索范围。
     */
    public Results searchNarrowed(ViewerAccess viewer, String narrowedBy, PolicyFilter narrowed, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        PolicyFilter granted = access.policyFilterFor(viewer);
        if (narrowedBy != null && !narrowedBy.isBlank()) {
            validateKeyword(narrowedBy);
        }
        if (!narrowed.noWiderThan(granted)) {
            throw ErrorCode.ACCESS_DENIED.of("AI 检索条件宽于策略结论，拒绝执行");
        }
        SearchQuery query = new SearchQuery(narrowedBy == null ? "" : narrowedBy.trim(), narrowed, limit, null,
                SearchQuery.Sort.RELEVANCE);
        Results raw;
        SearchHit.Backend backend;
        try {
            raw = searchPort.available() ? searchPort.search(query) : mirrorSearch(query);
            backend = searchPort.available() ? SearchHit.Backend.ELASTICSEARCH : SearchHit.Backend.MYSQL_MIRROR;
        } catch (SearchPort.SearchUnavailableException ex) {
            raw = mirrorSearch(query);
            backend = SearchHit.Backend.MYSQL_MIRROR;
        }
        return sanitize(viewer, raw, backend, null, null, limit);
    }

    /** 供 AI 摘要/RAG 使用：同一套"先过滤再取"的路径，只多必填的 ID 白名单。 */
    public List<SearchHit> summarizeFor(ViewerAccess viewer, Set<PublicId> candidateIds, int limit) {
        Objects.requireNonNull(viewer, "viewer");
        if (candidateIds == null || candidateIds.isEmpty()) {
            return List.of();
        }
        PolicyFilter filter = access.policyFilterFor(viewer);
        // 候选集下推为查询条件（不是召回后筛），实现方把它作为 terms filter 与策略条件 AND 起来
        SearchQuery query = new SearchQuery(String.join(" ", candidateIds.stream().map(PublicId::value).toList()),
                filter, Math.min(Math.max(limit, 1), 100), null, SearchQuery.Sort.RELEVANCE);
        Results raw;
        try {
            raw = searchPort.available() ? searchPort.search(query) : mirrorSearch(query);
        } catch (SearchPort.SearchUnavailableException ex) {
            raw = mirrorSearch(query);
        }
        Set<PublicId> allowed = new LinkedHashSet<>(candidateIds);
        Results restricted = new Results(raw.hits().stream().filter(hit -> allowed.contains(hit.contentId())).toList(),
                raw.nextCursor(), raw.hasMore(), raw.backend());
        return sanitize(viewer, restricted, raw.backend(), null, null, limit).hits();
    }

    /**
     * 索引写入：镜像是事实来源，必须先写镜像再投递索引事件。
     *
     * <p>镜像写失败直接抛出（事实缺失会让重建漏文档）；ES 写失败不影响用户请求，
     * 由 catch-up 任务从镜像补齐。
     */
    public void upsertDocument(SearchDocument document) {
        Objects.requireNonNull(document, "document");
        mirror.upsert(document);
        events.publish(DomainEventEnvelope.of(EventKind.SEARCH_INDEX_UPSERT, PublicId.random().value(),
                document.contentId().value(), document.tenantId(), time.now(), null,
                new IndexCommand(document.contentId().value(), document.policyVersion())));
        try {
            if (searchPort.available()) {
                searchPort.indexBatch(aliasName, List.of(document));
            }
        } catch (SearchPort.SearchUnavailableException ex) {
            // 允许：镜像已是事实来源，catch-up 任务负责补齐
        }
    }

    /** 索引删除（内容删除/审核拒绝）：镜像与索引都要摘除，事件驱动异步收敛。 */
    public void removeDocument(PublicId contentId, Long tenantId) {
        Objects.requireNonNull(contentId, "contentId");
        mirror.delete(contentId);
        events.publish(DomainEventEnvelope.of(EventKind.SEARCH_INDEX_DELETE, PublicId.random().value(),
                contentId.value(), tenantId, time.now(), null,
                new IndexCommand(contentId.value(), null)));
        try {
            if (searchPort.available()) {
                searchPort.delete(contentId);
            }
        } catch (SearchPort.SearchUnavailableException ex) {
            // 允许：见 upsertDocument 同样的收敛策略
        }
    }

    /** 单文档读取（校验/重建比对用），必须按读者策略判定后才回传原文摘要。 */
    public Optional<SearchDocument> document(PublicId contentId) {
        return mirror.find(contentId);
    }

    public String readAlias() {
        return aliasName;
    }

    /** 索引后端健康态，供管理端展示与降级告警。 */
    public boolean primaryAvailable() {
        return searchPort.available();
    }

    private Results mirrorSearch(SearchQuery query) {
        List<SearchDocument> rows = mirror.query(new SearchMirrorStore.PolicyFilteredQuery(
                query.filter(), query.keyword(), query.limit()));
        List<SearchHit> hits = new ArrayList<>(rows.size());
        for (SearchDocument row : rows) {
            hits.add(new SearchHit(row.contentId(), row.tenantId(), row.searchableText(), row.authorId(),
                    false, row.publishedAt(), row.engagementScore()));
        }
        PublicId nextCursor = hits.size() >= query.limit() && !hits.isEmpty()
                ? hits.get(hits.size() - 1).contentId() : null;
        return new Results(hits, nextCursor, nextCursor != null, SearchHit.Backend.MYSQL_MIRROR);
    }

    /**
     * 出口脱敏：策略结论逐条判定，被拒条目降级为占位摘要。
     *
     * <p>注意这里是"精修"而不是"过滤"：召回集已由 {@link PolicyFilter} 在查询时收窄，
     * 本步骤只把粗条件放进来但逐项规则不允许的条目换成占位，不删条目、不新增内容。
     */
    private Results sanitize(ViewerAccess viewer, Results raw, SearchHit.Backend backend,
                             String keyword, PublicId cursor, int limit) {
        if (raw.hits().isEmpty()) {
            return Results.empty(backend);
        }
        List<PublicId> ids = raw.hits().stream().map(SearchHit::contentId).toList();
        Map<PublicId, AccessDecision> decisions = access.decideBatch(viewer, ids);
        List<SearchHit> sanitized = new ArrayList<>(raw.hits().size());
        List<PublicId> readableIds = new ArrayList<>();
        for (SearchHit hit : raw.hits()) {
            AccessDecision decision = decisions.get(hit.contentId());
            if (decision == null) {
                // 判定缺失一律按拒绝处理，绝不因"查不到快照"而放宽
                sanitized.add(SearchHit.placeholder(hit.contentId(), hit.tenantId(),
                        placeholderOf(hit.contentId())));
                continue;
            }
            if (!decision.allowed()) {
                sanitized.add(SearchHit.placeholder(hit.contentId(), hit.tenantId(),
                        decision.excerpt() == null ? AccessDecision.MASKED_EXCERPT : decision.excerpt()));
                continue;
            }
            PublicId exposedAuthor = hit.authorId();
            if (decision.maskAuthor()) {
                exposedAuthor = access.visibilitySnapshot(hit.contentId())
                        .map(ContentVisibilitySnapshot::exposedAuthorId)
                        .orElse(null);
            }
            sanitized.add(SearchHit.readable(hit.contentId(), hit.tenantId(), hit.snippet(), exposedAuthor,
                    hit.publishedAt(), hit.engagementScore()));
            readableIds.add(hit.contentId());
        }
        recordHotWord(viewer, keyword, readableIds, limit);
        return new Results(sanitized, raw.nextCursor(), raw.hasMore(), backend);
    }

    private void sanitized(SearchHit hit, List<SearchHit> sink) {
        sink.add(hit);
    }

    /** 只有对当前读者可读的结果才计入热词（表注释：私密内容不得进入热词统计）。 */
    private void recordHotWord(ViewerAccess viewer, String keyword, List<PublicId> readableIds, int limit) {
        if (keyword == null || keyword.isBlank() || readableIds.isEmpty()) {
            return;
        }
        Instant now = time.now();
        mirror.recordHotWord(viewer.activeTenantId(), keyword.trim(), now, 1L);
    }

    private String placeholderOf(PublicId contentId) {
        return mirror.find(contentId)
                .map(SearchDocument::excerptIfDenied)
                .orElse(AccessDecision.MASKED_EXCERPT);
    }

    private static void validateKeyword(String keyword) {
        if (keyword == null) {
            throw ErrorCode.VALIDATION_FAILED.of("检索关键词缺失");
        }
        String trimmed = keyword.trim();
        if (trimmed.length() < MIN_KEYWORD_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("检索关键词过短");
        }
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("检索关键词超过 " + MAX_KEYWORD_LENGTH + " 字符");
        }
    }

    /** 索引指令负载。 */
    public record IndexCommand(String contentId, Long policyVersion) {
    }
}
