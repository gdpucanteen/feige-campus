package com.feige.v2.money.domain.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 支付意图聚合：记录"向渠道收多少钱、资金最终进哪个账户、当前处于状态机哪一格"。
 *
 * <p>设计约束：
 * <ul>
 *   <li>状态迁移只能由本类推导，仓储用 {@code expectedVersion} + 条件更新落库，
 *       并发回调下不会同时把订单推到 PAID 与 CLOSED；</li>
 *   <li>{@code captureBusinessEventId} 由订单号派生（{@code payment:<orderId>:capture}），
 *       因此"确认收款"这一资金事实天然幂等，重放回调不会重复入账；</li>
 *   <li>{@code refundedAmount} 只在退款事实确认后单调递增，超限在 {@link #recordRefundSettled} 内拒绝。</li>
 * </ul>
 */
public final class PaymentOrder {

    private final PublicId orderId;
    private final long tenantId;
    private final PublicId userId;
    private final PublicId walletAccountId;
    private final PublicId payeeAccountId;
    private final String merchantId;
    private final PaymentChannel channel;
    private final Money amount;
    private final PaymentState state;
    private final Money refundedAmount;
    private final String channelTransactionId;
    private final String failureReason;
    private final String captureBusinessEventId;
    private final String traceId;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final Instant paidAt;
    private final Instant updatedAt;
    private final long version;
    private final Map<String, String> checkoutParams;
    private final String bizType;
    private final PublicId bizId;
    private final String payerChannelId;

    private PaymentOrder(PublicId orderId, long tenantId, PublicId userId, PublicId walletAccountId,
                         PublicId payeeAccountId, String merchantId, PaymentChannel channel, Money amount,
                         PaymentState state, Money refundedAmount, String channelTransactionId, String failureReason,
                         String captureBusinessEventId, String traceId, Instant createdAt, Instant expiresAt,
                         Instant paidAt, Instant updatedAt, long version,
                         Map<String, String> checkoutParams, String bizType, PublicId bizId,
                         String payerChannelId) {
        this.orderId = orderId;
        this.tenantId = tenantId;
        this.userId = userId;
        this.walletAccountId = walletAccountId;
        this.payeeAccountId = payeeAccountId;
        this.merchantId = merchantId;
        this.channel = channel;
        this.amount = amount;
        this.state = state;
        this.refundedAmount = refundedAmount;
        this.channelTransactionId = channelTransactionId;
        this.failureReason = failureReason;
        this.captureBusinessEventId = captureBusinessEventId;
        this.traceId = traceId;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.paidAt = paidAt;
        this.updatedAt = updatedAt;
        this.version = version;
        this.checkoutParams = checkoutParams == null ? Map.of() : Map.copyOf(checkoutParams);
        this.bizType = bizType;
        this.bizId = bizId;
        this.payerChannelId = payerChannelId == null ? null : payerChannelId.trim();
    }

    public static PaymentOrder create(PublicId orderId, long tenantId, PublicId userId, PublicId walletAccountId,
                                      PublicId payeeAccountId, String merchantId, PaymentChannel channel,
                                      Money amount, Duration ttl, Instant createdAt, String traceId,
                                      String bizType, PublicId bizId, String payerChannelId) {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(walletAccountId, "walletAccountId");
        Objects.requireNonNull(payeeAccountId, "payeeAccountId");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(ttl, "ttl");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("支付订单必须属于具体租户");
        }
        if (merchantId == null || merchantId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("支付订单必须绑定商户号");
        }
        if (!amount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of("支付金额必须为正: " + amount);
        }
        if (ttl.isNegative() || ttl.isZero()) {
            throw ErrorCode.VALIDATION_FAILED.of("支付订单有效期必须为正: " + ttl);
        }
        return new PaymentOrder(orderId, tenantId, userId, walletAccountId, payeeAccountId, merchantId, channel,
                amount, PaymentState.CREATED, Money.ofMinor(0L, amount.currency()), null, null,
                "payment:" + orderId + ":capture", traceId, createdAt, createdAt.plus(ttl), null, createdAt, 0L,
                null, bizType, bizId, payerChannelId);
    }

    /** 幂等重放/反序列化入口：从持久化行重建聚合，不改变任何字段。 */
    public static PaymentOrder restore(PublicId orderId, long tenantId, PublicId userId, PublicId walletAccountId,
                                       PublicId payeeAccountId, String merchantId, PaymentChannel channel,
                                       Money amount, PaymentState state, Money refundedAmount,
                                       String channelTransactionId, String failureReason, String traceId,
                                       Instant createdAt, Instant expiresAt, Instant paidAt, Instant updatedAt,
                                       long version, Map<String, String> checkoutParams,
                                       String bizType, PublicId bizId, String payerChannelId) {
        return new PaymentOrder(orderId, tenantId, userId, walletAccountId, payeeAccountId, merchantId, channel,
                amount, state, refundedAmount, channelTransactionId, failureReason,
                "payment:" + orderId + ":capture", traceId, createdAt, expiresAt, paidAt, updatedAt, version,
                checkoutParams, bizType, bizId, payerChannelId);
    }

    public PaymentOrder requirePayable(Instant now) {
        if (!state.payable()) {
            throw ErrorCode.PAYMENT_ORDER_NOT_PAYABLE.of("订单 " + orderId + " 状态 " + state + " 不可支付");
        }
        if (isExpired(now)) {
            throw ErrorCode.PAYMENT_ORDER_NOT_PAYABLE.of("订单 " + orderId + " 已于 " + expiresAt + " 过期");
        }
        return this;
    }

    /** 渠道下单成功：CREATED -> AUTHORIZED，并绑定渠道交易号。 */
    public PaymentOrder authorized(String channelTransactionId, Instant now) {
        return authorized(channelTransactionId, Map.of(), now);
    }

    /**
     * 渠道下单成功并携带收银台参数：参数随订单持久化，客户端轮询详情时才有调起收银台的凭据
     * ——worker 栈帧里的参数在下一次重放时就没了，"参数只在内存里"等于客户端永远拿不到。
     */
    public PaymentOrder authorized(String channelTransactionId, Map<String, String> checkoutParams, Instant now) {
        if (channelTransactionId == null || channelTransactionId.isBlank()) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("渠道未返回交易号，不能置为 AUTHORIZED");
        }
        return withState(PaymentState.AUTHORIZED, channelTransactionId, null, null, refundedAmount, now,
                channel, checkoutParams);
    }

    /** 渠道确认收款：-> PAID。同一渠道交易号重复确认为幂等（仓储层按版本拒绝二次写）。 */
    public PaymentOrder paid(String channelTransactionId, Instant now) {
        requireTransition(PaymentState.PAID);
        if (this.channelTransactionId != null && !this.channelTransactionId.equals(channelTransactionId)) {
            // 两个不同渠道交易号都声称收到这笔钱：属于资金冲突，必须人工裁决而不是覆盖。
            throw ErrorCode.CONFLICT.of("订单 " + orderId + " 已绑定渠道交易号 " + this.channelTransactionId
                    + "，回调携带 " + channelTransactionId);
        }
        return withState(PaymentState.PAID, channelTransactionId, null, Objects
                .requireNonNull(now, "now"), refundedAmount, now);
    }

    public PaymentOrder failed(String reason, Instant now) {
        return withState(PaymentState.FAILED, channelTransactionId, reason, null, refundedAmount, now);
    }

    /** 超时/人工关单：不产生资金事实，因此不清空渠道交易号（留给对账发现"渠道成功本地关单"）。 */
    public PaymentOrder closed(String reason, Instant now) {
        return withState(PaymentState.CLOSED, channelTransactionId, reason, null, refundedAmount, now);
    }

    /** 退款事实确认后单调累加，并按是否退完推进 REFUNDED_PARTIAL / REFUNDED_FULL。 */
    public PaymentOrder recordRefundSettled(Money refundAmount, Instant now) {
        Objects.requireNonNull(refundAmount, "refundAmount");
        if (!state.holdsFunds()) {
            throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of("订单 " + orderId + " 状态 " + state + " 不可退款");
        }
        if (!refundAmount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of("退款金额必须为正: " + refundAmount);
        }
        Money next = refundedAmount.add(refundAmount);
        if (next.isGreaterThan(amount)) {
            throw ErrorCode.REFUND_EXCEEDS_PAID.of(
                    "订单 " + orderId + " 已收 " + amount + "，累计退款将达 " + next);
        }
        PaymentState target = next.equals(amount) ? PaymentState.REFUNDED_FULL : PaymentState.REFUNDED_PARTIAL;
        return withState(target, channelTransactionId, failureReason, paidAt, next, now);
    }

    public PaymentOrder switchChannel(PaymentChannel newChannel, Instant now) {
        if (!state.payable()) {
            throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of("订单 " + orderId + " 状态 " + state + " 不能切换渠道");
        }
        return new PaymentOrder(orderId, tenantId, userId, walletAccountId, payeeAccountId, merchantId, newChannel,
                amount, state, refundedAmount, channelTransactionId, failureReason, captureBusinessEventId, traceId,
                createdAt, expiresAt, paidAt, Objects.requireNonNull(now, "now"), version + 1, checkoutParams,
                bizType, bizId, payerChannelId);
    }

    private PaymentOrder withState(PaymentState newState, String newChannelTransactionId, String newFailureReason,
                                   Instant newPaidAt, Money newRefunded, Instant now) {
        return withState(newState, newChannelTransactionId, newFailureReason, newPaidAt, newRefunded, now, channel,
                checkoutParams);
    }

    private PaymentOrder withState(PaymentState newState, String newChannelTransactionId, String newFailureReason,
                                   Instant newPaidAt, Money newRefunded, Instant now, PaymentChannel newChannel,
                                   Map<String, String> newCheckoutParams) {
        requireTransition(newState);
        return new PaymentOrder(orderId, tenantId, userId, walletAccountId, payeeAccountId, merchantId, newChannel,
                amount, newState, newRefunded, newChannelTransactionId, newFailureReason, captureBusinessEventId,
                traceId, createdAt, expiresAt, newPaidAt, Objects.requireNonNull(now, "now"), version + 1,
                newCheckoutParams, bizType, bizId, payerChannelId);
    }

    private void requireTransition(PaymentState target) {
        if (!state.canTransitionTo(target)) {
            throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of(
                    "订单 " + orderId + " 不允许 " + state + " -> " + target);
        }
    }

    public boolean isExpired(Instant now) {
        return now != null && expiresAt != null && !now.isBefore(expiresAt);
    }

    public boolean matchesChannelTransaction(String transactionId) {
        return channelTransactionId != null && channelTransactionId.equals(transactionId);
    }

    public Money remainingRefundable() {
        return amount.subtractOrNegative(refundedAmount);
    }

    public long expectedVersion() {
        return version;
    }

    public PublicId orderId() {
        return orderId;
    }

    public long tenantId() {
        return tenantId;
    }

    public PublicId userId() {
        return userId;
    }

    /** 用户钱包账户：充值到账目标，也是余额退款的扣减来源。 */
    public PublicId walletAccountId() {
        return walletAccountId;
    }

    /** capture 分录的入账账户（充值为钱包，交易为平台担保户）。 */
    public PublicId payeeAccountId() {
        return payeeAccountId;
    }

    public String merchantId() {
        return merchantId;
    }

    public PaymentChannel channel() {
        return channel;
    }

    public Money amount() {
        return amount;
    }

    public PaymentState state() {
        return state;
    }

    public Money refundedAmount() {
        return refundedAmount;
    }

    public String channelTransactionId() {
        return channelTransactionId;
    }

    /** 渠道收银台调起参数（AUTHORIZED 后有值）；未下单时为空 Map，读侧据此省略字段。 */
    public Map<String, String> checkoutParams() {
        return checkoutParams;
    }

    /** 业务归属（契约 PaymentOrder.bizType 枚举名）；无业务归属的支付为 null。 */
    public String bizType() {
        return bizType;
    }

    /** 业务对象 ID（bizType 对应的业务实体）；无业务归属时为 null。 */
    public PublicId bizId() {
        return bizId;
    }

    /**
     * 渠道侧付款人标识（微信/天阙 JSAPI 下单的 openid）。渠道网关下单必查——缺值说明
     * 入口未解析付款人绑定，宁可在下单时 503 也不向渠道发送无 payer 的必败请求。
     */
    public String payerChannelId() {
        return payerChannelId;
    }

    public String failureReason() {
        return failureReason;
    }

    public String captureBusinessEventId() {
        return captureBusinessEventId;
    }

    public String traceId() {
        return traceId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Instant paidAt() {
        return paidAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }

    @Override
    public String toString() {
        return "PaymentOrder[" + orderId + " " + channel + " " + amount + " " + state + " v" + version + "]";
    }
}
