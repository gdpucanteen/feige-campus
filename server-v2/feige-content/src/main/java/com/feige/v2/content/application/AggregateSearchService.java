package com.feige.v2.content.application;

import java.util.List;
import java.util.UUID;

import com.feige.v2.content.port.AggregateSearchPort;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 聚合搜索编排（{@code GET /api/v2/search}）：三域候选的唯一收口。
 *
 * <ul>
 *   <li>内容域：委托 {@link ContentOutletService#search}（ES/MySQL 降级链，访问策略过滤在域内）；</li>
 *   <li>用户/商品域：委托 {@link AggregateSearchPort} 直连只读投影；</li>
 *   <li>每次真实搜索先落 {@code search_log}（幂等合并），热搜词只从这张表聚合。</li>
 * </ul>
 *
 * <p>关键词归一化（trim + 折叠空白 + 截断 64 码点）在本类完成一次：它既是 LIKE 的输入，
 * 也是落库与热搜聚合的键——同一输入在三域与日志里必须逐字同形。
 */
public class AggregateSearchService {

    private static final int MAX_KEYWORD_LENGTH = 64;

    private final ContentOutletService outlets;
    private final AggregateSearchPort search;
    private final TimeProvider time;

    public AggregateSearchService(ContentOutletService outlets, AggregateSearchPort search, TimeProvider time) {
        this.outlets = java.util.Objects.requireNonNull(outlets, "outlets");
        this.search = java.util.Objects.requireNonNull(search, "search");
        this.time = java.util.Objects.requireNonNull(time, "time");
    }

    /** 内容域候选页（策略过滤在内容域内，本类不再二次过滤）。 */
    public CursorPage<ContentListItem> searchContents(ViewerAccess viewer, String q, String cursor, int limit) {
        return outlets.search(viewer, new SearchIndexPort.Query(viewer.activeTenantId(), normalize(q),
                (com.feige.v2.kernel.id.PublicId) null, cursor, limit));
    }

    /**
     * 用户域候选：取 {@code limit + 1} 探测页，hasMore/nextCursor 由调用方按本页末条账号 ID 还原。
     */
    public List<AggregateSearchPort.UserHit> searchUsers(ViewerAccess viewer, String q, UUID cursor, int limit) {
        return search.searchUsers(viewer.activeTenantId(), viewer.actorId().uuid(), normalize(q), cursor, limit + 1);
    }

    /** 商品域候选：同上探测口径。 */
    public List<AggregateSearchPort.GoodsHit> searchGoods(long tenantId, String q, UUID cursor, int limit) {
        return search.searchGoods(tenantId, normalize(q), cursor, limit + 1);
    }

    /** 搜索行为落库（幂等合并写）。租户与账号一律取服务端身份上下文，不信任请求体。 */
    public void recordSearch(long tenantId, UUID accountId, String q) {
        search.recordSearch(tenantId, accountId, normalize(q), time.now());
    }

    /** 热搜词（近 7 天 SUM(hits) TOP）。 */
    public List<AggregateSearchPort.HotWord> hotWords(long tenantId, int limit) {
        return search.hotWords(tenantId, time.now(), Math.min(Math.max(limit, 1), 50));
    }

    /**
     * 归一化：trim、折叠连续空白、截断 64 码点。空白归一后为空即契约违反（q 必填非空）。
     */
    public static String normalize(String q) {
        if (q == null) {
            throw ErrorCode.VALIDATION_FAILED.of("q 必填：聚合搜索不接受空关键词");
        }
        String normalized = q.trim().replaceAll("\\s+", " ");
        if (normalized.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("q 必填：聚合搜索不接受空关键词");
        }
        return normalized.length() > MAX_KEYWORD_LENGTH
                ? normalized.substring(0, MAX_KEYWORD_LENGTH)
                : normalized;
    }
}
