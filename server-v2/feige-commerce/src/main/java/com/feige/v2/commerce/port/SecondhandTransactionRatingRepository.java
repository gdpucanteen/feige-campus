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

    /** 档案有界明细：数据库直接限制最新评价数量，不先加载全量再截断。 */
    List<SecondhandTransactionRating> findRecentForUser(long tenantId, PublicId userId, int limit);

    /**
     * @param completedAt 订单完结时刻（COMPLETED 才有值）；评价窗口以它起算。
     *                    老调用方不传时为空，等价于"该单没有评价截止"——只用于不测窗口的夹具。
     */
    record OrderFacts(PublicId orderId, long tenantId, PublicId buyerId, PublicId sellerId,
                      TradeOrderState state, java.time.Instant completedAt) {
        public OrderFacts(PublicId orderId, long tenantId, PublicId buyerId, PublicId sellerId,
                          TradeOrderState state) {
            this(orderId, tenantId, buyerId, sellerId, state, null);
        }
    }

    /** 存量明文评价：ciphertext 为空、comment_text 有值的行。 */
    record PendingCommentEncryption(PublicId ratingId, String plaintext) {
    }

    /**
     * 扫描待重加密的存量明文（V110 只保证新写入走密文）。
     * 默认空实现留给无存量数据语义的内存替身。
     *
     * <p>已被 {@link #markEncryptionFailed} 记入跳过表的行<b>不再返回</b>：单行确定性失败
     * （密钥/AAD/数据形态）不得按轮重撞同一批坏行（台账 O-04 队头阻塞）。
     */
    default java.util.List<PendingCommentEncryption> pendingCommentEncryption(int limit) {
        return java.util.List.of();
    }

    /**
     * 仍有明文正文的历史评价行数（整表口径，含已记入跳过表的行——跳过不是清完，
     * 这部分明文仍挂着「存量明文已清完」这个合规声称，台账 O-04）。
     * 默认 0 留给无存量数据语义的内存替身；生产实现必须真实 COUNT。
     */
    default long pendingCommentEncryptionCount() {
        return 0L;
    }

    /**
     * 把一行历史明文加密并清空明文列；条件更新（密文仍为空）保证多副本并发下只成功一次。
     *
     * @return false = 已被其他副本处理或行不存在
     */
    default boolean encryptComment(PublicId ratingId, String plaintext) {
        return false;
    }

    /**
     * 把重加密确定性失败的一行记入跳过表（durable_job 一条 BLOCKED 行，job_type
     * {@code SECONDHAND_COMMENT_ENCRYPT_SKIP}），后续轮次的扫描不再取回它；
     * 行本身保持明文不动，等待人工修数后显式清理跳过行再重放（台账 O-04 第②件）。
     *
     * <p>{@code reason} 进 durable_job.last_error（人工排查的第一入口），{@code observedAt}
     * 是失败观测时刻（run_after/created_at/updated_at 三列取同一值）。
     *
     * @return true = 本次新登记；false = 跳过表已有该行（并发副本或上一轮已记），调用方继续
     */
    default boolean markEncryptionFailed(PublicId ratingId, String reason, java.time.Instant observedAt) {
        return false;
    }
}