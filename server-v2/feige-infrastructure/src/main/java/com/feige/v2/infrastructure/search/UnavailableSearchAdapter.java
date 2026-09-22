package com.feige.v2.infrastructure.search;

import java.util.Collection;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.search.SearchDocument;
import com.feige.v2.platform.search.SearchPort;
import com.feige.v2.platform.search.SearchQuery;
import com.feige.v2.platform.search.SearchHit.Results;

/**
 * 未接入 Elasticsearch 时的检索端口：声明"不可用"，让应用层走 MySQL 镜像降级。
 *
 * <p>与 {@link UnconfiguredSearchIndexAdapter} 的区别是职责方向：那个是 content 侧的
 * "写索引"端口（写不了就显式拒绝，避免静默丢索引），这个是 platform 侧的"读索引"端口。
 * 读端口不能拒绝用户——{@code SearchApplicationService} 在 {@code available()==false}
 * 时改用 {@code search_mirror} 表查询并把命中来源标成 {@code MYSQL_MIRROR}，
 * 这正是设计上要的降级路径。
 *
 * <p>因此这里每个方法都以 {@code degradedOk=true} 抛 {@link SearchUnavailableException}：
 * 万一应用层的可用性短路被改掉，异常分支仍然把请求引向降级而不是 500；
 * 而任何把"不可用"当"可重试硬故障"（{@code degradedOk=false}）处理的调用点会立刻显式失败。
 * 接入 ES 后由真适配器替换本 Bean（见 application.yml 的 {@code feige.v2.search.enabled} 双条件）。
 */
public final class UnavailableSearchAdapter implements SearchPort {

    /**
     * {@link #backend()} 的唯一出厂标识："未接 ES"的机器可读形态。事件消费侧据此区分
     * 「配置上就没有后端」（重试永远等不来，按镜像记账跳过）与「真适配器暂时不可达」
     * （必须 RETRY 回队列收敛，绝不伪装成已收敛）——见 {@code SearchIndexMirrorHandler}。
     */
    public static final String BACKEND_ID = "unconfigured";

    private static final String MESSAGE = "未接入检索后端（Elasticsearch），读路径降级到 MySQL 镜像";

    @Override
    public String backend() {
        return BACKEND_ID;
    }

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public void ensureIndex(String indexName, int mappingVersion) throws SearchUnavailableException {
        throw unavailable();
    }

    @Override
    public void indexBatch(String indexName, List<SearchDocument> documents) throws SearchUnavailableException {
        throw unavailable();
    }

    @Override
    public void delete(PublicId contentId) throws SearchUnavailableException {
        throw unavailable();
    }

    @Override
    public Results search(SearchQuery query) throws SearchUnavailableException {
        throw unavailable();
    }

    @Override
    public List<SearchDocument> fetch(String indexName, Collection<PublicId> contentIds)
            throws SearchUnavailableException {
        throw unavailable();
    }

    @Override
    public long docCount(String indexName) throws SearchUnavailableException {
        throw unavailable();
    }

    @Override
    public void swapReadAlias(String aliasName, String fromIndex, String toIndex) throws SearchUnavailableException {
        throw unavailable();
    }

    private static SearchUnavailableException unavailable() {
        return new SearchUnavailableException(MESSAGE, true);
    }
}
