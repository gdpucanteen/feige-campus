package com.feige.v2.content.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 聚合搜索（{@code GET /api/v2/search}）跨域读端口：内容域之外的用户/商品两域候选，
 * 以及搜索行为日志（{@code search_log}，V124）的写入与热搜词聚合。
 *
 * <p>内容域候选走 {@link SearchIndexPort}（ES/MySQL 降级链），不在本端口；本端口只管
 * 身份表（{@code account}）与二手商品表（{@code secondhand_listing}）这两条直连只读路径，
 * 以及行为日志落库。三域同租户谓词：跨校候选绝不出现在任一域里。
 */
public interface AggregateSearchPort {

    /** 用户域命中行：只回显账号 ID 与展示名，不回显任何联系事实。 */
    record UserHit(UUID accountId, String displayName) {
    }

    /** 商品域命中行：在售二手商品的标题与挂牌价。 */
    record GoodsHit(UUID listingId, String title, long priceMinor, String currency) {
    }

    /** 热搜词行：归一化关键词与其近窗累计命中次数（hits 合并口径）。 */
    record HotWord(String keyword, long hitCount) {
    }

    /**
     * 用户域：本校 {@code home_school_id = tenantId 且 status = ACTIVE 且未删} 的账号，
     * 按 {@code display_name} 大小写不敏感 LIKE 匹配，id 升序 keyset 分页
     * （{@code cursor} 为本域上一页末条账号 ID，null=首页）。
     */
    List<UserHit> searchUsers(long tenantId, UUID readerId, String keyword, UUID cursor, int limit);

    /**
     * 商品域：本校在售二手商品（{@code state = LISTED 且 deleted_at IS NULL}），
     * 按 {@code title} 大小写不敏感 LIKE 匹配，id 升序 keyset 分页。
     */
    List<GoodsHit> searchGoods(long tenantId, String keyword, UUID cursor, int limit);

    /**
     * 搜索行为落地：同一 {@code (tenantId, accountId, 归一化 keyword, 10 分钟桶)}
     * 幂等合并（{@code ON DUPLICATE KEY UPDATE hits+1}），短时间内反复搜同一词不刷屏。
     * {@code now} 由调用方传入服务端时钟，桶口径在实现内固化。
     */
    void recordSearch(long tenantId, UUID accountId, String keyword, Instant now);

    /** 热搜词：近 7 天按 SUM(hits) 倒序、同数按词升序取前 {@code limit}。 */
    List<HotWord> hotWords(long tenantId, Instant now, int limit);
}
