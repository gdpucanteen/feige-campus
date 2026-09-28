package com.feige.v2.content.port;

import java.util.List;

import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 检索索引端口。
 *
 * <p>{@link #search} 必须带 {@code filter} 执行"查询前过滤"；实现方不得为了简化而省略该参数，
 * 也不得在无 filter 时返回全量结果——空 filter 与"不过滤"必须可区分。
 */
public interface SearchIndexPort {

    void upsert(SearchableContent document);

    void delete(PublicId contentId);

    /** @return 命中的内容 ID（按相关性排序），调用方仍需逐条过策略做最终脱敏 */
    List<PublicId> search(Query query, SearchPolicyFilter filter);

    /** Cursor-aware variant used by the HTTP content search path. Existing adapters may keep implementing search(). */
    default SearchPage searchPage(Query query, SearchPolicyFilter filter) {
        List<PublicId> ids = search(query, filter);
        String next = ids.size() >= query.limit() && !ids.isEmpty()
                ? ids.get(ids.size() - 1).value() : null;
        return new SearchPage(ids, next, next != null);
    }

    record SearchPage(List<PublicId> contentIds, String nextCursor, boolean hasMore) {
        public SearchPage {
            contentIds = List.copyOf(contentIds == null ? List.of() : contentIds);
        }
    }

    /** @param keyword 已在入口做长度与控制字符校验；不得拼接进查询字符串字面量 */
    record Query(long tenantId, String keyword, PublicId boardId, String cursor, int limit) {

        public Query {
            if (tenantId < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("检索租户非法");
            }
            if (keyword != null && keyword.length() > 64) {
                throw ErrorCode.VALIDATION_FAILED.of("检索词过长");
            }
            if (limit < 1 || limit > 50) {
                throw ErrorCode.VALIDATION_FAILED.of("检索页大小必须在 1~50");
            }
        }
    }
}
