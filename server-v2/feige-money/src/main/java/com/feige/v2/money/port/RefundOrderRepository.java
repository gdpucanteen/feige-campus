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

    RefundOrder insert(RefundOrder refund);

    /**
     * 条件更新（version CAS）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    RefundOrder save(RefundOrder refund, long expectedVersion);
}
