package com.feige.v2.commerce.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandTransactionRating;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.kernel.id.PublicId;

/** 二手评价仓储端口；订单事实读取与评价写入都必须带可信租户范围。 */
public interface SecondhandTransactionRatingRepository {

    Optional<OrderFacts> findOrder(long tenantId, PublicId orderId);

    /** @return false 仅表示 (tenant, order, rater) 唯一约束冲突 */
    boolean insert(SecondhandTransactionRating rating);

    List<SecondhandTransactionRating> findForOrder(long tenantId, PublicId orderId);

    /** 管理员 360 档案读取用户收到的评价，必须同时带租户和被评价用户条件。 */
    List<SecondhandTransactionRating> findForUser(long tenantId, PublicId userId);

    record OrderFacts(PublicId orderId, long tenantId, PublicId buyerId, PublicId sellerId,
                      TradeOrderState state) {
    }
}