package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;

/**
 * 卖家成交与评价概览端口（契约 {@code GET /secondhand/sellers/{id}/summary}）。
 *
 * <p>两个只读聚合，事实源都是既有表：成交件数取 {@code secondhand_order}（卖家侧
 * COMPLETED 终态），评分聚合取 {@code secondhand_transaction_rating}（{@code rated_side='BUYER'}
 * = 买家评卖家，即卖家收到的评分）。无评分时 average 为 {@code null}——
 * 契约要求"无评分缺席（不编造暂无默认分）"。
 */
public interface SecondhandSellerSummaryRepository {

    /** 卖家侧完成订单数，退款及赠送按学校当前策略解释。 */
    default long countSold(long tenantId, PublicId sellerUserId) {
        return countSold(tenantId, sellerUserId, SecondhandGlobalSettings.SellerCountPolicy.defaults());
    }

    long countSold(long tenantId, PublicId sellerUserId,
                   SecondhandGlobalSettings.SellerCountPolicy policy);

    /** 预览学校内完成卖单口径变更；affectedOrders 按订单去重计数。 */
    SoldCountPreview previewSoldCount(long tenantId,
                                     SecondhandGlobalSettings.SellerCountPolicy current,
                                     SecondhandGlobalSettings.SellerCountPolicy proposed);

    record SoldCountPreview(long currentCount, long proposedCount, long affectedOrders) { }

    /**
     * 卖家收到的评分聚合：四舍五入整数均值；无评分行返回 {@code count=0, average=null}。
     */
    RatingAggregate ratingAggregateFor(long tenantId, PublicId rateeUserId);

    /** 评分聚合视图（有界数字）。 */
    record RatingAggregate(long count, Integer average) {
    }
}
