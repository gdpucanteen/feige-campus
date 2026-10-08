package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 卖家成交与评价概览端口（契约 {@code GET /secondhand/sellers/{id}/summary}）。
 *
 * <p>两个只读聚合，事实源都是既有表：成交件数取 {@code secondhand_order}（卖家侧
 * COMPLETED 终态），评分聚合取 {@code secondhand_transaction_rating}（{@code rated_side='BUYER'}
 * = 买家评卖家，即卖家收到的评分）。无评分时 average 为 {@code null}——
 * 契约要求"无评分缺席（不编造暂无默认分）"。
 */
public interface SecondhandSellerSummaryRepository {

    /** 卖家侧成交件数：{@code secondhand_order WHERE tenant_id=? AND seller_id=? AND order_state='COMPLETED'}。 */
    long countSold(long tenantId, PublicId sellerUserId);

    /**
     * 卖家收到的评分聚合：四舍五入整数均值；无评分行返回 {@code count=0, average=null}。
     */
    RatingAggregate ratingAggregateFor(long tenantId, PublicId rateeUserId);

    /** 评分聚合视图（有界数字）。 */
    record RatingAggregate(long count, Integer average) {
    }
}
