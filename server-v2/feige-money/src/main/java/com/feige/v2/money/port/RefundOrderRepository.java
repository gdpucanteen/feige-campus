package com.feige.v2.money.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.payment.RefundOrder;

/**
 * 退款单仓储。{@code (paymentOrderId, clientRequestId)} 唯一索引是"同一笔退款只受理一次"的
 * 最终防线，累计不超付则由 {@link PaymentOrder#recordRefundSettled} 的版本 CAS 保证。
 */
public interface RefundOrderRepository {

    Optional<RefundOrder> findById(PublicId refundId);

    default RefundOrder requireById(PublicId refundId) {
        return findById(refundId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("退款单不存在: " + refundId));
    }

    Optional<RefundOrder> findByChannelRefundId(String channelRefundId);

    List<RefundOrder> findByPaymentOrder(PublicId paymentOrderId);

    /** 有界读取某付款人某支付单的最新退款；不存在返回空，归属谓词必须下推。 */
    default Optional<RefundOrder> findLatestForPaymentOwner(long tenantId, PublicId userId,
                                                            PublicId paymentOrderId) {
        return Optional.empty();
    }

    /**
     * 停在 PROCESSING 且久未更新的退款单：渠道查询任务预算耗尽后的收敛入口。
     * 默认空实现留给无扫描语义的内存替身。
     */
    default List<RefundOrder> findProcessingUpdatedBefore(java.time.Instant before, int limit) {
        return List.of();
    }

    RefundOrder insert(RefundOrder refund);

    /**
     * 条件更新（version CAS）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    RefundOrder save(RefundOrder refund, long expectedVersion);
}
