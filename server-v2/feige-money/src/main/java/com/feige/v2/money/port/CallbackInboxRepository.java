package com.feige.v2.money.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 回调收件箱仓储：先持久化"渠道说过什么"，再做任何资金判定。
 */
public interface CallbackInboxRepository {

    /**
     * 幂等登记。以 {@code (channel, channelTransactionId, payloadDigest)} 唯一索引判定：
     * 已存在则返回既有记录（调用方据此走重放分支），否则写入一条 PENDING 收件。
     */
    CallbackInbox recordIfAbsent(CallbackInbox inbox);

    Optional<CallbackInbox> findById(PublicId receiptId);

    Optional<CallbackInbox> findByTransaction(PaymentChannel channel, String channelTransactionId, String payloadDigest);

    List<CallbackInbox> findByPaymentOrder(PublicId paymentOrderId);

    /**
     * 条件更新：仅当记录仍是 {@code PENDING} 时才写入结论，避免两个并发回调同时判定。
     *
     * @return {@code false} 表示已被其他线程判定，调用方必须返回首次结果
     */
    boolean decide(CallbackInbox inbox);

    /**
     * 验签通过后回写事实位（收件行是先落库、后验签的，插入时还不知道结论）。
     * 默认空实现留给无验签语义的内存替身；真实适配器实现为条件 UPDATE。
     */
    default boolean markSignatureVerified(PublicId receiptId) {
        return false;
    }
}
