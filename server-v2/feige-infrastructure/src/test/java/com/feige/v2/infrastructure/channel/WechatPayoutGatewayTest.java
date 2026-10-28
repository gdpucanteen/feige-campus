package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.port.PayoutGateway;

/**
 * 微信商家转账出款适配器测试（FakeTransport 不发真网络）：
 * 报文形状（appid/out_batch_no/金额分/openid）、受理回执异步语义、
 * 渠道拒绝保持 PENDING 语义（抛 PAYMENT_GATEWAY_UNAVAILABLE）、
 * 响应平台签名验证（错钥拒绝）。密钥复用 WechatPayGatewayTest 进程内材料。
 */
class WechatPayoutGatewayTest {

    private static final Instant T0 = Instant.parse("2026-10-29T00:00:00Z");
    private static final String APP_ID = "wx-app-1";

    private WechatPayoutGatewayTest.FakeTransport lastTransport;

    private PayoutGateway.PayoutRequest request() {
        return new PayoutGateway.PayoutRequest(3301L, PublicId.random(), PublicId.random(),
                Money.ofCnyMinor(9700L), "settle:0198:evt1", "openid-payer-1");
    }

    /** 假传输：记录请求、回放签名响应；badKey 置位时用错钥签（驱动验签失败路径）。 */
    static final class FakeTransport implements WechatPayGateway.HttpTransport {
        final List<Request> requests = new ArrayList<>();
        final java.util.Deque<Response> responses = new java.util.ArrayDeque<>();
        boolean badKey;

        @Override
        public Response send(Request request) {
            requests.add(request);
            return responses.poll();
        }

        void ok(String body) {
            responses.add(signed(200, body));
        }

        void fail(int status, String body) {
            responses.add(signed(status, body));
        }

        private Response signed(int status, String body) {
            java.security.PrivateKey key = badKey
                    ? WechatPayGatewayTest.merchantKey.getPrivate()
                    : WechatPayGatewayTest.platformKey.getPrivate();
            String timestamp = String.valueOf(T0.getEpochSecond());
            String nonce = "nonce-" + status + "-" + body.length();
            String signature = WechatPayV3Crypto.sign(
                    timestamp + "\n" + nonce + "\n" + body + "\n", key);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put(WechatPayGateway.HEADER_TIMESTAMP, timestamp);
            headers.put(WechatPayGateway.HEADER_NONCE, nonce);
            headers.put(WechatPayGateway.HEADER_SIGNATURE, signature);
            headers.put(WechatPayGateway.HEADER_SERIAL, "SERIAL-TEST");
            return new Response(status, headers, body.getBytes(StandardCharsets.UTF_8));
        }
    }

    private WechatPayoutGateway payout(FakeTransport transport) {
        lastTransport = transport;
        WechatPayGateway gateway = new WechatPayGateway(
                new WechatPayV3Crypto(WechatPayGatewayTest.platformKey.getPublic(),
                        WechatPayGatewayTest.merchantKey.getPrivate(),
                        "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8),
                        "1900000001", "SERIAL-TEST"),
                transport, TimeProvider.fixed(T0), APP_ID,
                "https://campus.example/notify/pay", null,
                "https://api.mch.weixin.qq.com", Duration.ofSeconds(2), Duration.ofSeconds(5), 2);
        return new WechatPayoutGateway(gateway, APP_ID);
    }

    @BeforeAll
    static void keys() throws Exception {
        WechatPayGatewayTest.generateKeys();
    }

    @Test
    @DisplayName("出款受理：报文形状（appid/单号/金额分/openid）+ 异步回执 batch_id")
    void payoutMapsRequestAndReturnsAsyncAck() {
        FakeTransport transport = new FakeTransport();
        transport.ok("{\"batch_id\":\"batch-123\",\"out_batch_no\":\"p1\"}");
        PayoutGateway out = payout(transport);

        PayoutGateway.PayoutAck ack = out.payout(request());

        assertThat(ack.status()).isEqualTo(PayoutGateway.Status.ACCEPTED_ASYNC);
        assertThat(ack.channelRef()).isEqualTo("batch-123");
        String sent = new String(lastTransport.requests.get(0).body(), StandardCharsets.UTF_8);
        assertThat(sent).contains("\"appid\":\"wx-app-1\"")
                .contains("\"out_batch_no\":")
                .contains("\"transfer_amount\":9700")
                .contains("\"openid\":\"openid-payer-1\"");
        assertThat(lastTransport.requests.get(0).url())
                .isEqualTo("https://api.mch.weixin.qq.com/v3/transfer/batches");
    }

    @Test
    @DisplayName("渠道拒绝（非 2xx）：抛渠道不可用，语义=结算单保持 PENDING 可重试")
    void channelRejectKeepsPending() {
        FakeTransport transport = new FakeTransport();
        transport.fail(403, "{\"code\":\"NOT_ENOUGH\",\"message\":\"余额不足\"}");
        PayoutGateway out = payout(transport);

        assertThatThrownBy(() -> out.payout(request()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("403");
    }

    @Test
    @DisplayName("响应验签不过（错钥签名）：拒绝采信，不当作受理")
    void badSignatureRejected() {
        FakeTransport transport = new FakeTransport();
        transport.badKey = true;
        transport.ok("{\"batch_id\":\"batch-bad\"}");
        PayoutGateway out = payout(transport);

        assertThatThrownBy(() -> out.payout(request()))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("响应缺 batch_id：协议漂移拒绝")
    void missingBatchIdRejected() {
        FakeTransport transport = new FakeTransport();
        transport.ok("{\"out_batch_no\":\"p1\"}");
        PayoutGateway out = payout(transport);
        assertThatThrownBy(() -> out.payout(request()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("batch_id");
    }
}
