package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 微信回调验签适配器：用自生成 RSA/AES 密钥把"合法通知"整条构造出来（与微信报文规则逐字一致），
 * 让验签通过、篡改、超窗、序列号不符、报文损坏、解密失败与状态归一分别可测——
 * 每一种失败在生产上的处置都不同（拒收/告警/人工），不允许混成一个布尔值。
 */
@DisplayName("微信回调验签适配器")
class WechatPayV3CallbackVerifierTest {

    private static final byte[] API_V3_KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER_KEY = "fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8);
    private static final String MERCHANT_ID = "1900000001";
    private static final String SERIAL = "SERIAL-WECHAT-1";
    private static final long NOW_EPOCH_SECOND = 1_789_000_000L;
    private static final String NONCE = "abcdef123456";

    private TimeProvider.MutableTimeProvider clock;
    private WechatPayV3CallbackVerifier verifier;
    private KeyPair platform;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        platform = generator.generateKeyPair();
        clock = TimeProvider.mutable(Instant.ofEpochSecond(NOW_EPOCH_SECOND));
        WechatPayV3Crypto crypto = new WechatPayV3Crypto(platform.getPublic(), platform.getPrivate(),
                API_V3_KEY, MERCHANT_ID, SERIAL);
        verifier = new WechatPayV3CallbackVerifier(crypto, clock);
    }

    @Test
    @DisplayName("合法通知整条通过：解密出订单号/商户号/金额/状态，交易号锚取商户单号")
    void acceptsGenuineNotificationAndTranslatesFacts() {
        CallbackSignatureVerifier.Translation result = verifier.verify(
                signedNotification("notify-1", SUCCESS_PLAINTEXT.formatted(MERCHANT_ID), NOW_EPOCH_SECOND));

        assertThat(result.verified()).isTrue();
        assertThat(result.notificationId()).isEqualTo("notify-1");
        assertThat(result.merchantId()).isEqualTo(MERCHANT_ID);
        assertThat(result.outTradeNo()).isEqualTo("out-1");
        assertThat(result.channelTransactionId()).as("交易号锚与下单侧一致").isEqualTo("out-1");
        assertThat(result.paidAmount()).isEqualTo(Money.ofMinor(1200L, "CNY"));
        assertThat(result.outcome()).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PAID);
        assertThat(result.certificateSerial()).isEqualTo(SERIAL);
        assertThat(result.payloadDigest()).hasSize(64);
    }

    @Test
    @DisplayName("报文被改即验签失败；同一通知重放得到同一摘要（收件箱判重锚）")
    void tamperedBodyFailsAndDigestIsStable() {
        CallbackSignatureVerifier.RawCallback genuine =
                signedNotification("notify-1", SUCCESS_PLAINTEXT.formatted(MERCHANT_ID), NOW_EPOCH_SECOND);
        assertThat(verifier.verify(genuine).verified()).isTrue();

        // 签名不变、正文被改动一个字符：RSA 验签必须失败。
        String body = genuine.body();
        CallbackSignatureVerifier.RawCallback manipulated = new CallbackSignatureVerifier.RawCallback(
                PaymentChannel.WECHAT,
                headersOf(NOW_EPOCH_SECOND, SERIAL,
                        genuine.headers().get(WechatPayV3CallbackVerifier.HEADER_SIGNATURE)),
                body.substring(0, body.length() - 2) + '}');

        CallbackSignatureVerifier.Translation rejected = verifier.verify(manipulated);
        assertThat(rejected.verified()).isFalse();
        assertThat(rejected.failureReason()).contains("签名与报文不一致");
        assertThat(rejected.payloadDigest()).isNull();

        // 同一报文再验两次：摘要逐字节一致。
        assertThat(verifier.verify(genuine).payloadDigest())
                .isEqualTo(verifier.verify(genuine).payloadDigest());
    }

    @Test
    @DisplayName("序列号不符、超窗、缺头分别被拒，失败原因各不相同")
    void pinningReplayAndMissingHeadersAreDistinct() {
        CallbackSignatureVerifier.RawCallback wellFormed =
                signedNotification("notify-1", SUCCESS_PLAINTEXT.formatted(MERCHANT_ID), NOW_EPOCH_SECOND);
        String genuineSignature = wellFormed.headers().get(WechatPayV3CallbackVerifier.HEADER_SIGNATURE);

        // 签名头必须在场（缺头检查先于序列号钉扎），但签名本身不会被验——两个场景分别在
        // 序列号钉扎与时间窗检查处被拒，失败原因才能各不相同。
        CallbackSignatureVerifier.Translation wrongSerial = verifier.verify(new CallbackSignatureVerifier.RawCallback(
                PaymentChannel.WECHAT, headersOf(NOW_EPOCH_SECOND, "SERIAL-ATTACKER", genuineSignature),
                wellFormed.body()));
        assertThat(wrongSerial.verified()).isFalse();
        assertThat(wrongSerial.failureReason()).contains("序列号");

        clock.advance(Duration.ofMinutes(6));
        CallbackSignatureVerifier.Translation stale = verifier.verify(new CallbackSignatureVerifier.RawCallback(
                PaymentChannel.WECHAT, headersOf(NOW_EPOCH_SECOND, SERIAL, genuineSignature), wellFormed.body()));
        assertThat(stale.verified()).isFalse();
        assertThat(stale.failureReason()).contains("重放");
        clock.advance(Duration.ofMinutes(-6));

        CallbackSignatureVerifier.Translation missing = verifier.verify(new CallbackSignatureVerifier.RawCallback(
                PaymentChannel.WECHAT,
                Map.of(WechatPayV3CallbackVerifier.HEADER_TIMESTAMP, String.valueOf(NOW_EPOCH_SECOND),
                        WechatPayV3CallbackVerifier.HEADER_SERIAL, SERIAL),
                wellFormed.body()));
        assertThat(missing.verified()).isFalse();
        assertThat(missing.failureReason()).contains("缺少微信验签头");
    }

    @Test
    @DisplayName("签名合法但报文损坏：JSON 解析失败可辨识，且不产出任何业务事实")
    void corruptPayloadNeverYieldsFacts() {
        String garbage = "this is not json";
        String signature = WechatPayV3Crypto.sign(NOW_EPOCH_SECOND + "\n" + NONCE + "\n" + garbage + "\n",
                platform.getPrivate());
        CallbackSignatureVerifier.Translation unparseable = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.WECHAT,
                        headersOf(NOW_EPOCH_SECOND, SERIAL, signature), garbage));

        assertThat(unparseable.verified()).isFalse();
        assertThat(unparseable.failureReason()).contains("不是合法 JSON");
        assertThat(unparseable.outTradeNo()).isNull();
    }

    @Test
    @DisplayName("交易状态归一：SUCCESS→PAID，PAYERROR/CLOSED→FAILED，中间态→PENDING，未知状态拒收")
    void mapsTradeStates() {
        assertThat(verifiedOutcomeOf("SUCCESS")).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PAID);
        assertThat(verifiedOutcomeOf("PAYERROR")).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.FAILED);
        assertThat(verifiedOutcomeOf("CLOSED")).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.FAILED);
        assertThat(verifiedOutcomeOf("REVOKED")).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.FAILED);
        assertThat(verifiedOutcomeOf("USERPAYING")).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PENDING);
        assertThat(verifiedOutcomeOf("SOMETHING-NEW")).as("协议漂移必须显式拒收而不是臆测")
                .isNull();
    }

    @Test
    @DisplayName("非微信渠道的报文不归本验签器管")
    void foreignChannelIsRejected() {
        CallbackSignatureVerifier.Translation result = verifier.verify(new CallbackSignatureVerifier.RawCallback(
                PaymentChannel.WECHAT_FALLBACK, Map.of(), "{}"));
        assertThat(result.verified()).isFalse();
        assertThat(result.failureReason()).contains("微信验签器");
    }

    // ------------------------------------------------------------------ 脚手架

    private static final String SUCCESS_PLAINTEXT =
            "{\"mchid\":\"%s\",\"out_trade_no\":\"out-1\",\"transaction_id\":\"wx-tx-1\","
                    + "\"trade_state\":\"SUCCESS\",\"amount\":{\"total\":1200,\"payer_total\":1200,"
                    + "\"currency\":\"CNY\"}}";

    private PaymentGatewayPort.ChannelPayOutcome verifiedOutcomeOf(String tradeState) {
        String plaintext = "{\"mchid\":\"" + MERCHANT_ID + "\",\"out_trade_no\":\"out-" + tradeState + "\","
                + "\"trade_state\":\"" + tradeState + "\",\"amount\":{\"total\":100,\"currency\":\"CNY\"}}";
        CallbackSignatureVerifier.Translation result = verifier.verify(
                signedNotification("notify-" + tradeState, plaintext, NOW_EPOCH_SECOND));
        return result.verified() ? result.outcome() : null;
    }

    private Map<String, String> headersOf(long timestampEpochSecond, String serial, String signature) {
        java.util.HashMap<String, String> headers = new java.util.HashMap<>();
        headers.put(WechatPayV3CallbackVerifier.HEADER_TIMESTAMP, String.valueOf(timestampEpochSecond));
        headers.put(WechatPayV3CallbackVerifier.HEADER_NONCE, NONCE);
        headers.put(WechatPayV3CallbackVerifier.HEADER_SERIAL, serial);
        if (signature != null) {
            headers.put(WechatPayV3CallbackVerifier.HEADER_SIGNATURE, signature);
        }
        return headers;
    }

    /** 构造一次"微信服务器视角"的合法通知：加密 resource → 组信封 → 按官方报文规则签名。 */
    private CallbackSignatureVerifier.RawCallback signedNotification(String notificationId, String plaintext,
                                                                     long timestampEpochSecond) {
        try {
            String sealed = Base64.getEncoder().encodeToString(
                    encrypt(plaintext.getBytes(StandardCharsets.UTF_8), NONCE, "transaction", API_V3_KEY));
            String body = "{\"id\":\"" + notificationId + "\",\"create_time\":\"2026-09-19T00:00:00+08:00\","
                    + "\"event_type\":\"TRANSACTION.SUCCESS\",\"resource_type\":\"encrypt-resource\","
                    + "\"summary\":\"支付成功\","
                    + "\"resource\":{\"original_type\":\"transaction\",\"algorithm\":\"AEAD_AES_256_GCM\","
                    + "\"ciphertext\":\"" + sealed + "\",\"associated_data\":\"transaction\","
                    + "\"nonce\":\"" + NONCE + "\"}}";
            String signature = WechatPayV3Crypto.sign(
                    timestampEpochSecond + "\n" + NONCE + "\n" + body + "\n", platform.getPrivate());
            return new CallbackSignatureVerifier.RawCallback(PaymentChannel.WECHAT,
                    headersOf(timestampEpochSecond, SERIAL, signature), body);
        } catch (Exception ex) {
            throw new IllegalStateException("测试脚手架加密失败", ex);
        }
    }

    private static byte[] encrypt(byte[] plain, String nonce, String associatedData, byte[] key) throws Exception {
        Cipher encryptor = Cipher.getInstance("AES/GCM/NoPadding");
        encryptor.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
        if (associatedData != null) {
            encryptor.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
        }
        return encryptor.doFinal(plain);
    }
}
