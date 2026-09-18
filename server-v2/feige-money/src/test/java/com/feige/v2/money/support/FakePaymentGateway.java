package com.feige.v2.money.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 可编程渠道替身：只负责计数与按脚本返回结果，不做任何资金判定。
 *
 * <p>计数器是测试的关键断言工具——"重复回调不得重复调用渠道""失败重试有上限"
 * 只能通过调用次数被观察到。
 */
public final class FakePaymentGateway implements PaymentGatewayPort {

    public static final String VALID_SIGNATURE = "sig-valid";

    private final List<String> calls = new ArrayList<>();
    private final List<PublicId> refundedOrders = new ArrayList<>();

    private boolean signatureValid = true;
    private boolean createUnavailable;
    private boolean refundUnavailable;
    private boolean channelMayHaveAccepted;
    private String channelTransactionPrefix = "CH-TX-";
    private ChannelPayOutcome queryOutcome = ChannelPayOutcome.PENDING;
    private ChannelRefundOutcome refundOutcome = ChannelRefundOutcome.PROCESSING;
    private int createCalls;
    private int queryCalls;
    private int refundCalls;

    @Override
    public boolean supports(PaymentChannel channel) {
        return true;
    }

    @Override
    public boolean verifySignature(ChannelCallback callback) {
        calls.add("verify:" + callback.channelTransactionId());
        return signatureValid && VALID_SIGNATURE.equals(callback.signature());
    }

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        createCalls++;
        calls.add("create:" + order.orderId());
        if (createUnavailable) {
            throw new GatewayUnavailableException("渠道下单不可用", new IllegalStateException("down"),
                    channelMayHaveAccepted);
        }
        // V2 微信约定（见 CallbackSignatureVerifier.Translation）：渠道交易号锚固定取 out_trade_no
        // （= 本地支付订单号字符串），下单与回调两侧一致；prepayId 等渠道自建标识留在附件里。
        return new CheckoutTicket(order.orderId().value(), order.expiresAt(),
                java.util.Map.of("prepayId", channelTransactionPrefix + createCalls));
    }

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        queryCalls++;
        calls.add("query:" + order.orderId());
        if (createUnavailable) {
            throw new GatewayUnavailableException("渠道查询不可用", new IllegalStateException("down"), false);
        }
        return queryOutcome == null
                ? PaymentStatus.unknown()
                // paidAt 交给应用层用 TimeProvider 补齐：替身不持有钟表。
                : new PaymentStatus(queryOutcome, order.channelTransactionId(), order.amount(), null);
    }

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        refundCalls++;
        calls.add("refund:" + refund.refundId());
        refundedOrders.add(refund.refundId());
        if (refundUnavailable) {
            throw new GatewayUnavailableException("渠道退款不可用", new IllegalStateException("down"),
                    channelMayHaveAccepted);
        }
        return new RefundReceipt("CH-REFUND-" + refundCalls, refundOutcome, refund.amount(), "SCRIPTED");
    }

    // ---- 脚本控制与观测 ----

    public void signaturesValid(boolean valid) {
        this.signatureValid = valid;
    }

    public void failNextCreate(boolean unavailable, boolean channelMayHaveAccepted) {
        this.createUnavailable = unavailable;
        this.channelMayHaveAccepted = channelMayHaveAccepted;
    }

    public void failNextRefund(boolean unavailable) {
        this.refundUnavailable = unavailable;
    }

    public void answerWith(ChannelPayOutcome outcome) {
        this.queryOutcome = outcome;
    }

    public void refundAnswersWith(ChannelRefundOutcome outcome) {
        this.refundOutcome = outcome;
    }

    public void channelTransactionPrefix(String prefix) {
        this.channelTransactionPrefix = prefix;
    }

    public int createCalls() {
        return createCalls;
    }

    public int queryCalls() {
        return queryCalls;
    }

    public int refundCalls() {
        return refundCalls;
    }

    public List<String> callLog() {
        return List.copyOf(calls);
    }

    public List<PublicId> refundedIds() {
        return List.copyOf(refundedOrders);
    }

    public String channelTransactionIdFor(int nthCall) {
        return channelTransactionPrefix + nthCall;
    }
}
