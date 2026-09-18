package com.feige.v2.money.domain.payment;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 渠道回调收件箱事实：回调到达的第一件事是"把渠道说过什么"落库，再做任何资金判断。
 *
 * <p>为什么必须先落 inbox：进程可能在验签/落账之间崩溃，只有先持久化原始事实，重放时才能区分
 * "重复投递（返回首次结果）"与"从未处理过"。{@code (channel, channelTransactionId, payloadDigest)}
 * 唯一索引是幂等的最终防线。
 *
 * @param payloadDigest 规范化报文摘要（由 adapter 计算，领域只比较相等）
 * @param disposition   处理结论；PENDING 表示已收件但尚未判定
 */
public record CallbackInbox(
        PublicId receiptId,
        long tenantId,
        PaymentChannel channel,
        String channelTransactionId,
        PublicId paymentOrderId,
        String merchantId,
        Money paidAmount,
        String rawState,
        String payloadDigest,
        Instant receivedAt,
        Disposition disposition,
        String note,
        Instant decidedAt) {

    public CallbackInbox {
        Objects.requireNonNull(receiptId, "receiptId");
        Objects.requireNonNull(channel, "channel");
        requireText(channelTransactionId, "渠道交易号");
        Objects.requireNonNull(payloadDigest, "payloadDigest");
        Objects.requireNonNull(receivedAt, "receivedAt");
        Objects.requireNonNull(disposition, "disposition");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("回调收件记录必须属于具体租户");
        }
        if (paidAmount != null && paidAmount.isNegative()) {
            throw ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH.of("回调金额不得为负: " + paidAmount);
        }
    }

    public static CallbackInbox pending(PublicId receiptId, long tenantId, PaymentChannel channel,
                                        String channelTransactionId, PublicId paymentOrderId, String merchantId,
                                        Money paidAmount, String rawState, String payloadDigest, Instant receivedAt) {
        return new CallbackInbox(receiptId, tenantId, channel, channelTransactionId, paymentOrderId, merchantId,
                paidAmount, rawState, payloadDigest, receivedAt, Disposition.PENDING, null, null);
    }

    public CallbackInbox decide(Disposition newDisposition, String note, Instant now) {
        Objects.requireNonNull(newDisposition, "newDisposition");
        if (disposition != Disposition.PENDING) {
            throw ErrorCode.CONFLICT.of("回调收件 " + receiptId + " 已判定为 " + disposition);
        }
        return new CallbackInbox(receiptId, tenantId, channel, channelTransactionId, paymentOrderId, merchantId,
                paidAmount, rawState, payloadDigest, receivedAt, newDisposition, note,
                Objects.requireNonNull(now, "now"));
    }

    public boolean alreadyDecided() {
        return disposition != Disposition.PENDING;
    }

    public boolean isAccepted() {
        return disposition == Disposition.ACCEPTED;
    }

    private static void requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(label + "不得为空");
        }
    }

    public enum Disposition {
        /** 已收件但尚未判定（进程可能在验签与落账之间崩溃，重放由该状态恢复）。 */
        PENDING,
        /** 首次处理并产生了资金事实。 */
        ACCEPTED,
        /** 重复投递，返回首次结果。 */
        REPLAYED,
        /** 校验失败（验签/商户号/金额/订单不存在），未产生任何资金事实。 */
        REJECTED,
        /** 事实有效但本地状态无法承接（如关单后到达），已进补偿工单。 */
        COMPENSATED
    }
}
