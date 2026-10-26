package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 天阙 PaaS 出站网关的传输层测试：FakeTransport 按队列回放渠道应答（平台私钥签名），
 * 绝不发真网络。密钥复用 {@link WechatPayGatewayTest#generateKeys()} 的进程内材料。
 */
class TianquePaaSGatewayTest {

    private static final String ORG = "60471956";
    private static final String MCH = "399200623916234";
    private static final Instant T0 = Instant.parse("2026-10-24T04:00:00Z");

    private static PrivateKey merchantPrivate;
    private static PrivateKey platformPrivate;
    private static PublicKey platformPublic;

    @BeforeAll
    static void keys() throws Exception {
        WechatPayGatewayTest.generateKeys();
        merchantPrivate = WechatPayGatewayTest.merchantKey.getPrivate();
        platformPrivate = WechatPayGatewayTest.platformKey.getPrivate();
        platformPublic = WechatPayGatewayTest.platformKey.getPublic();
    }

    // ------------------------------------------------------------------ 下单

    @Test
    @DisplayName("统一下单：请求带 mno/元金额/payWay=03/openid，回包五要素进 clientParams")
    void createPaymentMapsRequestAndTicket() {
        RecordingTransport transport = new RecordingTransport(List.of(
                ok(Map.of("bizCode", "0000", "bizMsg", "成功", "uuid", "tq-uuid-9",
                        "ordNo", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f",
                        "payAppId", "wx-app", "payTimeStamp", "1789000000",
                        "paynonceStr", "nonce-1", "payPackage", "prepay_id=wx-prepay-9",
                        "paySignType", "MD5", "paySign", "SIGN-9"))));
        TianquePaaSGateway gateway = gateway(transport);

        PaymentGatewayPort.CheckoutTicket ticket = gateway.createPayment(order("openid-payer-1"));

        assertThat(ticket.channelTransactionId()).isEqualTo("tq-uuid-9");
        assertThat(ticket.clientParams()).containsEntry("timeStamp", "1789000000")
                .containsEntry("nonceStr", "nonce-1")
                .containsEntry("package", "prepay_id=wx-prepay-9")
                .containsEntry("signType", "MD5")
                .containsEntry("paySign", "SIGN-9");
        String request = transport.lastRequestBody;
        assertThat(request)
                .contains("\"mno\":\"" + MCH + "\"")
                .contains("\"amt\":\"25.00\"")
                .contains("\"payWay\":\"03\"")
                .contains("\"payType\":\"WECHAT\"")
                .contains("\"userId\":\"openid-payer-1\"")
                .contains("\"subAppid\":\"wx-mini-app\"");
    }

    @Test
    @DisplayName("缺付款人渠道标识：按能力未配置拒绝，不向渠道发送必败请求")
    void createPaymentWithoutPayerIsRefused() {
        RecordingTransport transport = new RecordingTransport(List.of());
        TianquePaaSGateway gateway = gateway(transport);
        PaymentOrder bare = PaymentOrder.create(PublicId.random(), 7L, PublicId.random(),
                PublicId.random(), PublicId.random(), MCH, PaymentChannel.TIANQUE,
                Money.ofCnyMinor(2500L), Duration.ofMinutes(30), T0, "trace", "WALLET_TOP_UP",
                null, null);
        assertThatThrownBy(() -> gateway.createPayment(bare))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("openid");
        assertThat(transport.lastRequestBody).isNull();
    }

    @Test
    @DisplayName("回包缺收银台参数：按协议漂移拒绝（不能下发永远拉不起收银台的参数）")
    void createPaymentRejectsIncompleteCashierParams() {
        RecordingTransport transport = new RecordingTransport(List.of(
                ok(Map.of("bizCode", "0000", "bizMsg", "成功", "uuid", "tq-uuid-9"))));
        assertThatThrownBy(() -> gateway(transport).createPayment(order("openid-payer-1")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("收银台参数");
    }

    // ------------------------------------------------------------------ 查询与退款

    @Test
    @DisplayName("支付查询：SUCCESS→PAID（金额元→分、北京时间→Instant）；PAYING→unknown")
    void queryPaymentMapsStates() {
        RecordingTransport paid = new RecordingTransport(List.of(ok(Map.of(
                "bizCode", "0000", "tranSts", "SUCCESS", "amt", "25.00",
                "transactionId", "4200001234567890", "payTime", "20261024121122"))));
        PaymentGatewayPort.PaymentStatus status = gateway(paid).queryPayment(order("openid"));
        assertThat(status.outcome()).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PAID);
        assertThat(status.paidAmount().minor()).isEqualTo(2500L);
        assertThat(status.paidAt()).isEqualTo(Instant.parse("2026-10-24T04:11:22Z"));

        RecordingTransport paying = new RecordingTransport(List.of(ok(Map.of(
                "bizCode", "0000", "tranSts", "PAYING"))));
        assertThat(gateway(paying).queryPayment(order("openid")).outcome())
                .isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PENDING);
    }

    @Test
    @DisplayName("退款映射：REFUNDSUC→SUCCEEDED（元→分）、REFUNDING→PROCESSING、REFUNDFAIL→FAILED")
    void refundOutcomeMapping() {
        assertThat(refundReceipt(Map.of("bizCode", "0000", "tranSts", "REFUNDSUC", "uuid", "rf-uuid",
                "amt", "12.34")).outcome())
                .isEqualTo(PaymentGatewayPort.ChannelRefundOutcome.SUCCEEDED);
        assertThat(refundReceipt(Map.of("bizCode", "0000", "tranSts", "REFUNDING", "uuid", "rf-uuid"))
                .outcome()).isEqualTo(PaymentGatewayPort.ChannelRefundOutcome.PROCESSING);
        assertThat(refundReceipt(Map.of("bizCode", "0000", "tranSts", "REFUNDFAIL", "uuid", "rf-uuid"))
                .outcome()).isEqualTo(PaymentGatewayPort.ChannelRefundOutcome.FAILED);
    }

    // ------------------------------------------------------------------ 出站 URL 闸门

    @Test
    @DisplayName("SSRF 闸门：本地/内部域名与非 http(s) 网关地址在构造期拒绝；解析到内网地址在外呼前拒绝")
    void gatewayUrlMustBePublicHttp() {
        for (String url : List.of("http://127.0.0.1:8080", "https://10.1.2.3",
                "https://192.168.1.10", "https://localhost", "ftp://paas.example.com", "not-a-url",
                "https://gateway.example.internal")) {
            assertThatThrownBy(() -> gateway(url, new RecordingTransport(List.of())))
                    .as("网关地址 %s 必须被拒绝", url)
                    .isInstanceOf(V2Exception.class);
        }
        // 域名解析到内网地址（DNS 重绑定形态）：构造期放行（语法合法），外呼前拒绝
        GatewayUrlGuard.DnsResolver rebind = host -> new java.net.InetAddress[] {
                java.net.InetAddress.getByAddress(new byte[] {10, 0, 0, 5})};
        TianquePaaSGateway rebinded = new TianquePaaSGateway(new RecordingTransport(List.of()),
                TimeProvider.fixed(T0), ORG, "https://paas.tianquetech.example", "wx-mini-app",
                "https://campus.example/api/v2/callbacks/tianque/pay", "203.0.113.9",
                pemPrivateKey(merchantPrivate), pemPublicKey(platformPublic), rebind,
                Duration.ofSeconds(2), Duration.ofSeconds(5), 2);
        assertThatThrownBy(() -> rebinded.createPayment(order("openid")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("非公网地址");
    }

    // ------------------------------------------------------------------ 事实构造

    /** 测试解析器：网关域名固定解析到公网地址（93.184.216.34），不碰真 DNS。 */
    private static final GatewayUrlGuard.DnsResolver TEST_DNS = host -> new java.net.InetAddress[] {
            java.net.InetAddress.getByAddress(new byte[] {(byte) 93, (byte) 184, (byte) 216, 34})};

    private static PaymentOrder order(String openid) {
        return PaymentOrder.create(PublicId.random(), 7L, PublicId.random(), PublicId.random(),
                PublicId.random(), MCH, PaymentChannel.TIANQUE, Money.ofCnyMinor(2500L),
                Duration.ofMinutes(30), T0, "trace-1", "WALLET_TOP_UP", null, openid);
    }

    private static TianquePaaSGateway gateway(RecordingTransport transport) {
        return gateway("https://paas.tianquetech.example", transport);
    }

    private static TianquePaaSGateway gateway(String url, RecordingTransport transport) {
        return new TianquePaaSGateway(transport, TimeProvider.fixed(T0), ORG, url, "wx-mini-app",
                "https://campus.example/api/v2/callbacks/tianque/pay", "203.0.113.9",
                pemPrivateKey(merchantPrivate), pemPublicKey(platformPublic), TEST_DNS,
                Duration.ofSeconds(2), Duration.ofSeconds(5), 2);
    }

    private PaymentGatewayPort.RefundReceipt refundReceipt(Map<String, Object> respData) {
        RecordingTransport transport = new RecordingTransport(List.of(ok(respData)));
        return gateway(transport).refund(com.feige.v2.money.domain.payment.RefundOrder.request(
                PublicId.random(), 7L, PublicId.random(), PublicId.random(), PaymentChannel.TIANQUE,
                MCH, Money.ofCnyMinor(1234L), "trace-1", T0));
    }

    /** 渠道成功应答：code=0000 + 平台私钥签名（生产中签名来自天阙平台）。 */
    private static String ok(Map<String, Object> respData) {
        Map<String, Object> body = new TreeMap<>();
        body.put("code", "0000");
        body.put("msg", "操作成功");
        body.put("orgId", ORG);
        body.put("reqId", "req-fixed");
        body.put("respData", respData);
        body.put("signType", "RSA");
        body.put("sign", TianquePaaSCodec.sign(TianquePaaSCodec.canonicalOf(body), platformPrivate));
        return TianquePaaSCodec.toJson(body);
    }

    private static String pemPrivateKey(PrivateKey key) {
        return wrapPem("PRIVATE KEY", Base64.getEncoder().encodeToString(key.getEncoded()));
    }

    private static String pemPublicKey(PublicKey key) {
        return wrapPem("PUBLIC KEY", Base64.getEncoder().encodeToString(key.getEncoded()));
    }

    private static String wrapPem(String label, String base64) {
        StringBuilder pem = new StringBuilder("-----BEGIN " + label + "-----\n");
        for (int i = 0; i < base64.length(); i += 64) {
            pem.append(base64, i, Math.min(base64.length(), i + 64)).append('\n');
        }
        return pem.append("-----END ").append(label).append("-----").toString();
    }

    /** 记录最近一次请求并按队列回放应答的假传输（与微信网关测试的 FakeTransport 同纪律）。 */
    private static final class RecordingTransport implements WechatPayGateway.HttpTransport {

        private final java.util.Queue<String> responses;
        String lastRequestBody;

        RecordingTransport(List<String> responses) {
            this.responses = new java.util.ArrayDeque<>(responses);
        }

        @Override
        public Response send(Request request) throws IOException {
            lastRequestBody = request.body() == null ? null : new String(request.body(),
                    StandardCharsets.UTF_8);
            String next = responses.poll();
            if (next == null) {
                throw new IOException("测试传输没有更多应答可回放");
            }
            return new Response(200, Map.of("Content-Type", "application/json"),
                    next.getBytes(StandardCharsets.UTF_8));
        }
    }
}
