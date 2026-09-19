package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.GatewayUnavailableException;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * {@link WechatPayGateway} 的传输接缝单测：假 {@link HttpTransport} 记录请求、按队列回响应，
 * <b>绝不发真网络请求</b>。覆盖成功、5xx 重试边界、读超时（结果未知）、响应验签失败四条资金边界。
 */
class WechatPayGatewayTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final String MCHID = "1900000001";
    private static final String SERIAL = "SERIAL-2026-001";

    private static KeyPair merchantKey;
    private static KeyPair platformKey;
    private static WechatPayV3Crypto crypto;

    private FakeTransport transport;
    private WechatPayGateway gateway;

    @BeforeAll
    static void generateKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048, new SecureRandom());
        merchantKey = generator.generateKeyPair();
        platformKey = generator.generateKeyPair();
        crypto = new WechatPayV3Crypto(platformKey.getPublic(), merchantKey.getPrivate(),
                "0123456789abcdef0123456789abcdef".getBytes(), MCHID, SERIAL);
    }

    private void wire(FakeTransport transport) {
        this.transport = transport;
        this.gateway = new WechatPayGateway(crypto, transport, TimeProvider.system(), "wx-app-id",
                "https://campus.example/notify/pay", "https://campus.example/notify/refund",
                "https://api.mch.weixin.qq.com", Duration.ofSeconds(2), Duration.ofSeconds(5), 2);
    }

    @Test
    @DisplayName("下单成功：Authorization 携带 SHA256-RSA 签名与商户号，单号即渠道交易锚")
    void createPaymentSignsRequestAndReturnsTicket() {
        wire(new FakeTransport(List.of(signed(200, "{\"prepay_id\":\"wx-prepay-1\"}"))));
        PaymentOrder order = newOrder();

        PaymentGatewayPort.CheckoutTicket ticket = gateway.createPayment(order);

        assertThat(ticket.channelTransactionId())
                .as("V2 契约：渠道交易锚 = out_trade_no = 本地订单号")
                .isEqualTo(order.orderId().value());
        assertThat(ticket.clientParams()).containsEntry("prepayId", "wx-prepay-1");
        String authorization = transport.requests.get(0).headers().get(WechatPayGateway.HEADER_AUTHORIZATION);
        assertThat(authorization).startsWith("WECHATPAY2-SHA256-RSA2048").contains(MCHID, SERIAL);
        assertThat(new String(transport.requests.get(0).body())).contains(order.orderId().value())
                .contains("\"total\":2500");
    }

    @Test
    @DisplayName("5xx 在重试预算内重试后成功：同单号重发安全（渠道按单号幂等）")
    void serverErrorRetriesWithinBudget() {
        wire(new FakeTransport(List.of(
                signed(500, "{\"code\":\"SYSTEM_ERROR\"}"),
                signed(200, "{\"prepay_id\":\"wx-prepay-2\"}"))));

        PaymentGatewayPort.CheckoutTicket ticket = gateway.createPayment(newOrder());

        assertThat(ticket.clientParams()).containsEntry("prepayId", "wx-prepay-2");
        assertThat(transport.requests).hasSize(2);
    }

    @Test
    @DisplayName("5xx 耗尽重试预算：抛渠道不可用（非资金失败），请求未被受理")
    void serverErrorBeyondBudgetIsGatewayUnavailable() {
        wire(new FakeTransport(List.of(
                signed(500, "{\"code\":\"SYSTEM_ERROR\"}"),
                signed(500, "{\"code\":\"SYSTEM_ERROR\"}"),
                signed(500, "{\"code\":\"SYSTEM_ERROR\"}"))));

        assertThatThrownBy(() -> gateway.createPayment(newOrder()))
                .isInstanceOf(GatewayUnavailableException.class)
                .satisfies(ex -> assertThat(((GatewayUnavailableException) ex).channelMayHaveAccepted()).isFalse());
        assertThat(transport.requests).as("进程内重试上限 2 次后停手").hasSize(3);
    }

    @Test
    @DisplayName("读超时：请求可能已被受理——绝不进程内重发，只能走查询路径")
    void timeoutMeansUnknownNotFailure() {
        wire(new FakeTransport(List.of(), new IOException("read timeout")));

        assertThatThrownBy(() -> gateway.createPayment(newOrder()))
                .isInstanceOf(GatewayUnavailableException.class)
                .satisfies(ex -> assertThat(((GatewayUnavailableException) ex).channelMayHaveAccepted())
                        .as("结果未知 → 补偿必须先查询").isTrue());
        assertThat(transport.requests).as("未知状态下禁止同进程重发扣款请求").hasSize(1);
    }

    @Test
    @DisplayName("响应验签失败：内容不可采信，按结果未知处理")
    void tamperedResponseIsRejected() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(WechatPayGateway.HEADER_TIMESTAMP, String.valueOf(T0.getEpochSecond()));
        headers.put(WechatPayGateway.HEADER_NONCE, "nonce-1");
        headers.put(WechatPayGateway.HEADER_SIGNATURE, Base64.getEncoder()
                .encodeToString("not-a-valid-signature".getBytes()));
        headers.put(WechatPayGateway.HEADER_SERIAL, SERIAL);
        wire(new FakeTransport(List.of(new FakeTransport.Response(200, headers,
                "{\"prepay_id\":\"wx-prepay-3\"}".getBytes()))));

        assertThatThrownBy(() -> gateway.createPayment(newOrder()))
                .isInstanceOf(GatewayUnavailableException.class);
    }

    @Test
    @DisplayName("查询：SUCCESS 归一为 PAID 并携带金额；ORDERNOTEXIST 不判失败（用户可能还没付）")
    void queryPaymentMapsTradeStates() {
        wire(new FakeTransport(List.of(
                signed(200, "{\"trade_state\":\"SUCCESS\",\"amount\":{\"total\":2500,\"currency\":\"CNY\"},"
                        + "\"success_time\":\"2026-09-19T02:01:00+00:00\"}"))));
        PaymentOrder order = newOrder();

        PaymentGatewayPort.PaymentStatus paid = gateway.queryPayment(order);

        assertThat(paid.isPaid()).isTrue();
        assertThat(paid.paidAmount()).isEqualTo(Money.ofCnyMinor(2500L));
        assertThat(paid.paidAt()).isNotNull();

        wire(new FakeTransport(List.of(
                signed(200, "{\"trade_state\":\"ORDERNOTEXIST\"}"))));
        assertThat(gateway.queryPayment(order).outcome())
                .as("ORDERNOTEXIST ≠ 支付失败：用户可能还没付，只能返回未知继续等/查").isNull();
    }

    @Test
    @DisplayName("退款：先查原单取实付总额再提交；响应 status 归一为退款回执")
    void refundQueriesOriginalTotalThenSubmits() {
        PaymentOrder order = newOrder().paid("wx-tx-1", T0.plusSeconds(60));
        RefundOrder refund = RefundOrder.request(PublicId.random(), order.tenantId(), order.orderId(),
                order.walletAccountId(), PaymentChannel.WECHAT, MCHID, Money.ofCnyMinor(800L), "trace", T0);
        wire(new FakeTransport(List.of(
                signed(200, "{\"trade_state\":\"SUCCESS\",\"amount\":{\"total\":2500,\"currency\":\"CNY\"}}"),
                signed(200, "{\"refund_id\":\"wx-refund-1\",\"status\":\"PROCESSING\"}"))));

        PaymentGatewayPort.RefundReceipt receipt = gateway.refund(refund);

        assertThat(receipt.outcome()).isEqualTo(PaymentGatewayPort.ChannelRefundOutcome.PROCESSING);
        assertThat(receipt.channelRefundId()).isEqualTo("wx-refund-1");
        String refundBody = new String(transport.requests.get(1).body());
        assertThat(refundBody).as("微信要求 total=原订单实付金额")
                .contains("\"total\":2500", "\"refund\":800", order.orderId().value());
    }

    @Test
    @DisplayName("原单不可退（渠道已关单）：稳定 409 而不是提交退款请求")
    void refundRejectedWhenOriginalOrderNotPayable() {
        PaymentOrder order = newOrder();
        RefundOrder refund = RefundOrder.request(PublicId.random(), order.tenantId(), order.orderId(),
                order.walletAccountId(), PaymentChannel.WECHAT, MCHID, Money.ofCnyMinor(800L), "trace", T0);
        wire(new FakeTransport(List.of(signed(200, "{\"trade_state\":\"CLOSED\"}"))));

        assertThatThrownBy(() -> gateway.refund(refund))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.PAYMENT_ORDER_NOT_PAYABLE);
        assertThat(transport.requests).as("退款请求绝不发出").hasSize(1);
    }

    @Test
    @DisplayName("回调二次确认：signature 携带已验签的钉扎证书序列号，一致才放行")
    void callbackVerificationChecksPinnedSerial() {
        wire(new FakeTransport(List.of()));

        PaymentGatewayPort.ChannelCallback callback = new PaymentGatewayPort.ChannelCallback(3301L,
                PublicId.random(), PaymentChannel.WECHAT, "ch-tx-1", MCHID, Money.ofCnyMinor(100L),
                PaymentGatewayPort.ChannelPayOutcome.PAID, T0, "notify-1", "d".repeat(64), "{}", SERIAL);
        PaymentGatewayPort.ChannelCallback forged = new PaymentGatewayPort.ChannelCallback(3301L,
                PublicId.random(), PaymentChannel.WECHAT, "ch-tx-1", MCHID, Money.ofCnyMinor(100L),
                PaymentGatewayPort.ChannelPayOutcome.PAID, T0, "notify-1", "d".repeat(64), "{}", "FORGED-SERIAL");

        assertThat(gateway.verifySignature(callback)).isTrue();
        assertThat(gateway.verifySignature(forged)).isFalse();
    }

    // ---------------------------------------------------------------- 工具

    private static PaymentOrder newOrder() {
        return PaymentOrder.create(PublicId.random(), 3301L, PublicId.random(), PublicId.random(),
                PublicId.random(), MCHID, PaymentChannel.WECHAT, Money.ofCnyMinor(2500L),
                Duration.ofMinutes(30), T0, "trace-g");
    }

    /** 用平台证书私钥对响应签名（生产中签名来自微信平台；测试自签以驱动同一验签路径）。 */
    private static FakeTransport.Response signed(int status, String body) {
        String timestamp = String.valueOf(T0.getEpochSecond());
        String nonce = "nonce-" + status + "-" + body.length();
        String signature = WechatPayV3Crypto.sign(timestamp + "\n" + nonce + "\n" + body + "\n",
                platformKey.getPrivate());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(WechatPayGateway.HEADER_TIMESTAMP, timestamp);
        headers.put(WechatPayGateway.HEADER_NONCE, nonce);
        headers.put(WechatPayGateway.HEADER_SIGNATURE, signature);
        headers.put(WechatPayGateway.HEADER_SERIAL, SERIAL);
        return new FakeTransport.Response(status, headers, body.getBytes());
    }

    /** 假传输：记录请求、按队列回响应，耗尽后抛给定 IOException（模拟读超时）。 */
    private static final class FakeTransport implements WechatPayGateway.HttpTransport {

        private final List<Response> responses;
        private final IOException failure;
        final List<Request> requests = new ArrayList<>();

        private FakeTransport(List<Response> responses) {
            this(responses, null);
        }

        private FakeTransport(List<Response> responses, IOException failure) {
            this.responses = new ArrayList<>(responses);
            this.failure = failure;
        }

        @Override
        public Response send(Request request) throws IOException {
            requests.add(request);
            if (failure != null) {
                throw failure;
            }
            return responses.remove(0);
        }
    }
}
