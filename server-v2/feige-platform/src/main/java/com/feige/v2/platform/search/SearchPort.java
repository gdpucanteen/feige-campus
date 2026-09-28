package com.feige.v2.platform.search;

import java.util.Collection;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.search.SearchHit.Results;

/**
 * 搜索索引端口（ES 实现在 infrastructure）。
 *
 * <p>接口形状刻意只有"带策略条件的查询"一种：{@link #search(SearchQuery)} 的入参
 * {@link SearchQuery} 必须携带 {@link com.feige.v2.platform.port.PolicyFilter}，
 * 因此实现方（ES bool filter / MySQL WHERE）无法被调用方绕成全量召回。
 *
 * <p>索引写入与别名切换是维护面能力，与读路径分离：读路径永远查别名，不查具体索引名，
 * 这样重建期间对读者无感。
 */
public interface SearchPort {

    /** 后端标识，进入 {@code search_index_build_run} 与监控维度。 */
    String backend();

    /** 可用性探测：不可用时应用层降级到 MySQL 镜像，而不是报错给用户。 */
    boolean available();

    /**
     * Lightweight reachability probe used by durable index event consumers.
     * Implementations may cache the probe; the default keeps existing adapters
     * source compatible while making the retry guard explicit at the port.
     */
    default boolean portReachable() {
        return available();
    }

    /** 建索引（含 mapping/template）；已存在则幂等返回。 */
    void ensureIndex(String indexName, int mappingVersion) throws SearchUnavailableException;

    /** 批量写入指定物理索引。 */
    void indexBatch(String indexName, List<SearchDocument> documents) throws SearchUnavailableException;

    /** 按别名删除文档（内容删除/审核拒绝）。 */
    void delete(PublicId contentId) throws SearchUnavailableException;

    /** 检索：实现必须把 {@code query.filter()} 落成查询条件。 */
    Results search(SearchQuery query) throws SearchUnavailableException;

    /** 差异校验用：按 ID 批量取回索引内的文档（缺失表示未索引）。 */
    List<SearchDocument> fetch(String indexName, Collection<PublicId> contentIds) throws SearchUnavailableException;

    long docCount(String indexName) throws SearchUnavailableException;

    /** 原子切换读别名；{@code fromIndex} 可为空表示首次挂载。 */
    void swapReadAlias(String aliasName, String fromIndex, String toIndex) throws SearchUnavailableException;

    /** 索引不可用：可重试故障，应用层据此降级。 */
    class SearchUnavailableException extends Exception {

        private final boolean degradedOk;

        public SearchUnavailableException(String message, boolean degradedOk) {
            super(message);
            this.degradedOk = degradedOk;
        }

        public SearchUnavailableException(String message, Throwable cause) {
            super(message, cause);
            this.degradedOk = true;
        }

        /** false 表示降级也不安全（例如索引集群脑裂），应用层必须直接失败。 */
        public boolean degradedOk() {
            return degradedOk;
        }
    }
}
