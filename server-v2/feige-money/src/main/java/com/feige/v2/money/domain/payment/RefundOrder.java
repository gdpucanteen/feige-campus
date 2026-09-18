package com.feige.v2.money.domain.payment;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 渠道退款聚合。三阶段资金事实，每阶段一个由退款单号派生的幂等键：
 * <pre>
 *   refund:&lt;id&gt;:reserve   受理时把资金从来源账户划入 REFUND_SUSPENSE（用户即刻不可用这笔钱）
 *   refund:&lt;id&gt;:payout    渠道出款成功后从待退科目落到渠道现金（真实出金）
 *   refund:&lt;id&gt;:restore   渠道失败/重试耗尽时红冲 reserve，资金划回来源账户
 * </pre>
 * 因此"重复确认成功""失败后又说成功"都不会产生第二笔资金事实。
 */
public final class RefundOrder {

    private final PublicId refundId;
    private final long tenantId;
    private final PublicId paymentOrderId;
    private final PublicId fundingAccountId;
    private final PaymentChannel channel;
    private final String merchantId;
    private final Money amount;
    private final RefundState state;
    private final String channelRefundId;
    private final String failureReason;
    private final int attempts;
    private final PublicId compensationCaseId;
    private final String traceId;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final long version;

    private RefundOrder(PublicId refundId, long tenantId, PublicId paymentOrderId, PublicId fundingAccountId,
                        PaymentChannel channel, String merchantId, Money amount, RefundState state,
                        String channelRefundId, String failureReason, int attempts, PublicId compensationCaseId,
                        String traceId, Instant createdAt, Instant updatedAt, long version) {
        this.refundId = refundId;
        this.tenantId = tenantId;
        this.paymentOrderId = paymentOrderId;
        this.fundingAccountId = fundingAccountId;
        this.channel = channel;
        this.merchantId = merchantId;
        this.amount = amount;
        this.state = state;
        this.channelRefundId = channelRefundId;
        this.failureReason = failureReason;
        this.attempts = attempts;
        this.compensationCaseId = compensationCaseId;
        this.traceId = traceId;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.version = version;
    }

    public static RefundOrder request(PublicId refundId, long tenantId, PublicId paymentOrderId,
                                      PublicId fundingAccountId, PaymentChannel channel, String merchantId,
                                      Money amount, String traceId, Instant createdAt) {
        Objects.requireNonNull(refundId, "refundId");
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        Objects.requireNonNull(fundingAccountId, "fundingAccountId");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(createdAt, "createdAt");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("退款单必须属于具体租户");
        }
        if (merchantId == null || merchantId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("退款单必须绑定商户号");
        }
        if (!amount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of("退款金额必须为正: " + amount);
        }
        return new RefundOrder(refundId, tenantId, paymentOrderId, fundingAccountId, channel, merchantId, amount,
                RefundState.REQUESTED, null, null, 0, null, traceId, createdAt, createdAt, 0L);
    }

    public static RefundOrder restore(PublicId refundId, long tenantId, PublicId paymentOrderId,
                                      PublicId fundingAccountId, PaymentChannel channel, String merchantId,
                                      Money amount, RefundState state, String channelRefundId, String failureReason,
                                      int attempts, PublicId compensationCaseId, String traceId, Instant createdAt,
                                      Instant updatedAt, long version) {
        return new RefundOrder(refundId, tenantId, paymentOrderId, fundingAccountId, channel, merchantId, amount,
                state, channelRefundId, failureReason, attempts, compensationCaseId, traceId, createdAt, updatedAt,
                version);
    }

    /** 提交渠道前的占位迁移：REQUESTED -> PROCESSING，同时递增尝试次数。 */
    public RefundOrder processing(Instant now) {
        return withState(RefundState.PROCESSING, channelRefundId, failureReason, attempts + 1,
                compensationCaseId, now);
    }

    /** 渠道出款成功。已成功的重放（同渠道退款号）由调用方先行返回首次结果。 */
    public RefundOrder succeeded(String channelRefundId, Instant now) {
        Objects.requireNonNull(channelRefundId, "channelRefundId");
        if (state == RefundState.SUCCEEDED) {
            throw ErrorCode.REFUND_ALREADY_FINAL.of("退款 " + refundId + " 已成功，不可再次确认");
        }
        if (state == RefundState.FAILED && compensationCaseId != null) {
            // 人工工单接管后又收到成功回执：属于渠道与本地事实冲突，交由工单裁决。
            throw ErrorCode.REFUND_ALREADY_FINAL.of("退款 " + refundId + " 已由补偿工单 " + compensationCaseId
                    + " 接管，拒绝自动确认成功");
        }
        if (channelTransactionConflict(channelRefundId)) {
            throw ErrorCode.CONFLICT.of("退款 " + refundId + " 已绑定渠道退款号 " + this.channelRefundId
                    + "，回执携带 " + channelRefundId);
        }
        return withState(RefundState.SUCCEEDED, channelRefundId, null, Math.max(attempts, 1), compensationCaseId, now);
    }

    public RefundOrder failed(String reason, Instant now) {
        if (state == RefundState.SUCCEEDED) {
            throw ErrorCode.REFUND_ALREADY_FINAL.of("退款 " + refundId + " 已成功，不能再置为失败");
        }
        if (state == RefundState.FAILED) {
            throw ErrorCode.REFUND_ALREADY_FINAL.of("退款 " + refundId + " 已是失败态，等待重试或工单处理");
        }
        return withState(RefundState.FAILED, channelRefundId, reason, attempts, compensationCaseId, now);
    }

    /** 重试耗尽后绑定工单：绑定即冻结自动迁移。 */
    public RefundOrder escalatedTo(PublicId caseId, Instant now) {
        if (caseId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("必须提供补偿工单号");
        }
        if (compensationCaseId != null && !compensationCaseId.equals(caseId)) {
            throw ErrorCode.CONFLICT.of("退款 " + refundId + " 已绑定工单 " + compensationCaseId);
        }
        return new RefundOrder(refundId, tenantId, paymentOrderId, fundingAccountId, channel, merchantId, amount,
                state, channelRefundId, failureReason, attempts, caseId, traceId, createdAt,
                Objects.requireNonNull(now, "now"), version + 1);
    }

    public boolean retryExhausted(int maxAttempts) {
        return attempts >= maxAttempts;
    }

    public boolean alreadySucceeded(String maybeChannelRefundId) {
        return state == RefundState.SUCCEEDED
                && (maybeChannelRefundId == null || channelRefundId.equals(maybeChannelRefundId));
    }

    public boolean underCompensation() {
        return compensationCaseId != null;
    }

    private boolean channelTransactionConflict(String newChannelRefundId) {
        return this.channelRefundId != null && !this.channelRefundId.equals(newChannelRefundId);
    }

    private RefundOrder withState(RefundState target, String newChannelRefundId, String newFailureReason,
                                  int newAttempts, PublicId newCaseId, Instant now) {
        if (!state.canTransitionTo(target)) {
            throw ErrorCode.REFUND_ALREADY_FINAL.of("退款 " + refundId + " 状态 " + state + " 不可迁移到 " + target);
        }
        return new RefundOrder(refundId, tenantId, paymentOrderId, fundingAccountId, channel, merchantId, amount,
                target, newChannelRefundId, newFailureReason, newAttempts, newCaseId, traceId, createdAt,
                Objects.requireNonNull(now, "now"), version + 1);
    }

    public String reserveBusinessEventId() {
        return "refund:" + refundId + ":reserve";
    }

    public String payoutBusinessEventId() {
        return "refund:" + refundId + ":payout";
    }

    public String restoreBusinessEventId() {
        return "refund:" + refundId + ":restore";
    }

    public PublicId refundId() {
        return refundId;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId paymentOrderId() {
        return paymentOrderId;
    }

    /** 资金当前所在账户：钱包余额退款来自用户钱包，交易退款来自平台担保户。 */
    public PublicId fundingAccountId() {
        return fundingAccountId;
    }

    public PaymentChannel channel() {
        return channel;
    }

    public String merchantId() {
        return merchantId;
    }

    public Money amount() {
        return amount;
    }

    public RefundState state() {
        return state;
    }

    public String channelRefundId() {
        return channelRefundId;
    }

    public String failureReason() {
        return failureReason;
    }

    public int attempts() {
        return attempts;
    }

    public PublicId compensationCaseId() {
        return compensationCaseId;
    }

    public String traceId() {
        return traceId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }

    public long expectedVersion() {
        return version;
    }

    @Override
    public String toString() {
        return "RefundOrder[" + refundId + " " + amount + " " + state + " attempts=" + attempts + " v" + version + "]";
    }
}
