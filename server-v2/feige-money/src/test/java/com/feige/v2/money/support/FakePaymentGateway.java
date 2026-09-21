package com.feige.v2.money.support;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.ReconciliationPort;

/**
 * 可编程渠道替身：只负责计数与按脚本返回结果，不做任何资金判定。
 *
 * <p>计数器是测试的关键断言工具——"重复回调不得重复调用渠道""失败重试有上限"
 * 只能通过调用次数被观察到。
 */
public final class FakePaymentGateway implements PaymentGatewayPort {

    public static final String VALID_SIGNATURE = "sig-valid";

    private final List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<PublicId> refundedOrders = new java.util.concurrent.CopyOnWriteArrayList<>();

    private boolean signatureValid = true;
    private boolean createUnavailable;
    private boolean refundUnavailable;
    private boolean lateRefundUnavailable;
    private boolean statementUnavailable;
    private boolean channelMayHaveAccepted;
    private RuntimeException nextCreateFailure;
    private String channelTransactionPrefix = "CH-TX-";
    private ChannelPayOutcome queryOutcome = ChannelPayOutcome.PENDING;
    private ChannelRefundOutcome refundOutcome = ChannelRefundOutcome.PROCESSING;
    private ChannelRefundOutcome queryRefundOutcome = ChannelRefundOutcome.PROCESSING;
    private ChannelRefundOutcome lateRefundOutcome = ChannelRefundOutcome.SUCCEEDED;
    private List<ReconciliationPort.ChannelStatementLine> statementLines = List.of();
    private final java.util.concurrent.atomic.AtomicInteger createCalls = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger queryCalls = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger refundCalls = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger queryRefundCalls = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger lateRefundCalls = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger statementFetchCalls = new java.util.concurrent.atomic.AtomicInteger();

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
        createCalls.incrementAndGet();
        calls.add("create:" + order.orderId());
        if (nextCreateFailure != null) {
            RuntimeException scripted = nextCreateFailure;
            nextCreateFailure = null;
            throw scripted;
        }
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
        queryCalls.incrementAndGet();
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
        refundCalls.incrementAndGet();
        calls.add("refund:" + refund.refundId());
        refundedOrders.add(refund.refundId());
        if (refundUnavailable) {
            throw new GatewayUnavailableException("渠道退款不可用", new IllegalStateException("down"),
                    channelMayHaveAccepted);
        }
        return new RefundReceipt("CH-REFUND-" + refundCalls.get(), refundOutcome, refund.amount(), "SCRIPTED");
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        queryRefundCalls.incrementAndGet();
        calls.add("queryRefund:" + outRefundNo);
        if (refundUnavailable) {
            throw new GatewayUnavailableException("渠道退款查询不可用", new IllegalStateException("down"), false);
        }
        return new RefundReceipt("CH-REFUND-Q" + queryRefundCalls.get(), queryRefundOutcome, null, "SCRIPTED");
    }

    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        lateRefundCalls.incrementAndGet();
        calls.add("lateRefund:" + order.orderId());
        if (lateRefundUnavailable) {
            throw new GatewayUnavailableException("渠道晚付退款不可用", new IllegalStateException("down"), false);
        }
        return new RefundReceipt("CH-REFUND-L" + lateRefundCalls.get(), lateRefundOutcome, order.amount(), "SCRIPTED");
    }

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId,
                                        java.time.LocalDate statementDate, String cursor) {
        statementFetchCalls.incrementAndGet();
        calls.add("statement:" + statementDate);
        if (statementUnavailable) {
            throw new GatewayUnavailableException("渠道账单不可用（尚未生成）", new IllegalStateException("down"),
                    true);
        }
        return new StatementPage(statementLines, null);
    }

    @Override
    public boolean canImportStatements() {
        return true;
    }

    // ---- 脚本控制与观测 ----

    public void queryRefundAnswersWith(ChannelRefundOutcome outcome) {
        this.queryRefundOutcome = outcome;
    }

    public void lateRefundAnswersWith(ChannelRefundOutcome outcome) {
        this.lateRefundOutcome = outcome;
    }

    public void lateRefundUnavailable(boolean unavailable) {
        this.lateRefundUnavailable = unavailable;
    }

    public void statementUnavailable(boolean unavailable) {
        this.statementUnavailable = unavailable;
    }

    public void statementContains(List<ReconciliationPort.ChannelStatementLine> lines) {
        this.statementLines = List.copyOf(lines);
    }

    public int queryRefundCalls() {
        return queryRefundCalls.get();
    }

    public int lateRefundCalls() {
        return lateRefundCalls.get();
    }

    public int statementFetchCalls() {
        return statementFetchCalls.get();
    }

    public void signaturesValid(boolean valid) {
        this.signatureValid = valid;
    }

    public void failNextCreate(boolean unavailable, boolean channelMayHaveAccepted) {
        this.createUnavailable = unavailable;
        this.channelMayHaveAccepted = channelMayHaveAccepted;
    }

    /**
     * 让下一次 {@code createPayment} 抛出一个<b>非领域</b>异常（不是 {@code V2Exception} 族）。
     *
     * <p>这不是想象出来的形状，微信适配器就在这么抛：{@code WechatPayV3Crypto.sign} 在
     * {@code GeneralSecurityException} 上抛 {@code IllegalStateException("签名失败")}（下单前），
     * {@code verifyCallback} 在平台证书公钥未配置时抛
     * {@code IllegalStateException("未配置微信支付平台证书公钥，无法验签")}（下单已发出、响应到手之后），
     * {@code PublicId.parse} 对非 UUID 抛 {@code IllegalArgumentException}。
     * worker 遇到它们时的反应决定整批任务是走完预算，还是被一张坏行永久卡住。
     */
    public void failNextCreateWith(RuntimeException failure) {
        this.nextCreateFailure = Objects.requireNonNull(failure, "failure");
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
        return createCalls.get();
    }

    public int queryCalls() {
        return queryCalls.get();
    }

    public int refundCalls() {
        return refundCalls.get();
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
