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

    /** 存量明文评价：ciphertext 为空、comment_text 有值的行。 */
    record PendingCommentEncryption(PublicId ratingId, String plaintext) {
    }

    /**
     * 扫描待重加密的存量明文（V110 只保证新写入走密文）。
     * 默认空实现留给无存量数据语义的内存替身。
     */
    default java.util.List<PendingCommentEncryption> pendingCommentEncryption(int limit) {
        return java.util.List.of();
    }

    /**
     * 把一行历史明文加密并清空明文列；条件更新（密文仍为空）保证多副本并发下只成功一次。
     *
     * @return false = 已被其他副本处理或行不存在
     */
    default boolean encryptComment(PublicId ratingId, String plaintext) {
        return false;
    }
}