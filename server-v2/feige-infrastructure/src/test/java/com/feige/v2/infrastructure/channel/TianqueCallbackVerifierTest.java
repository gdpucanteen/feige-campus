package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 天阙回调验签适配器（契约 {@code tianquePayCallback}，
 * {@code x-provider-verification: tianque-md5-signature}）：金样报文由
 * {@link TianqueCodec#sign}（与统一下单同一套 V1 协议规范化：key 字典序、空值不参与、
 * MD5 大写十六进制）现算签名，钉住"验签通过 ⟺ 签名与全字段重算一致"；
 * 篡改任一字段、缺字段、非 JSON、未知状态都必须在收件箱之前拒收。
 */
@DisplayName("天阙回调 MD5 验签与报文翻译")
class TianqueCallbackVerifierTest {

    private static final String MERCHANT_ID = "TQ-MCH-001";
    private static final String MERCHANT_KEY = "tianque-merchant-key";

    private final TianqueCallbackVerifier verifier = new TianqueCallbackVerifier(MERCHANT_ID, MERCHANT_KEY);

    @Test
    @DisplayName("TRADE_SUCCESS 金样：验签通过，金额/单号/币种翻译成 V2 中立事实")
    void validSuccessNotificationTranslates() {
        String body = payload(Map.of(
                "notifyId", "tq-20260301-0001",
                "out_trade_no", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f",
                "totalFeeMinor", 1200,
                "currency", "CNY",
                "trade_status", "TRADE_SUCCESS",
                "gmt_payment", "2026-03-01 12:00:00"));

        CallbackSignatureVerifier.Translation translated =
                verifier.verify(new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(), body));

        assertThat(translated.verified()).isTrue();
        assertThat(translated.notificationId()).isEqualTo("tq-20260301-0001");
        assertThat(translated.outTradeNo()).isEqualTo("0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f");
        assertThat(translated.channelTransactionId()).isEqualTo(translated.outTradeNo());
        assertThat(translated.merchantId()).isEqualTo(MERCHANT_ID);
        assertThat(translated.paidAmount()).isEqualTo(Money.ofMinor(1200, "CNY"));
        assertThat(translated.outcome()).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PAID);
        // MD5 协议无证书：钉扎标记供网关二次确认核对"事实来自验签入口"
        assertThat(translated.certificateSerial()).isEqualTo(TianqueCallbackVerifier.VERIFIED_MARKER);
        assertThat(translated.payloadDigest()).isNotBlank();
    }

    @Test
    @DisplayName("同一报文重放：摘要稳定（收件箱判重的根基）")
    void digestIsStableAcrossReplays() {
        String body = payload(Map.of(
                "notifyId", "tq-1", "outTradeNo", "order-1", "totalFeeMinor", 500,
                "currency", "CNY", "trade_status", "TRADE_SUCCESS"));
        CallbackSignatureVerifier.RawCallback notification =
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(), body);

        CallbackSignatureVerifier.Translation first = verifier.verify(notification);
        CallbackSignatureVerifier.Translation second = verifier.verify(notification);

        assertThat(second.payloadDigest()).isEqualTo(first.payloadDigest());
    }

    @Test
    @DisplayName("篡改任一字段（金额翻倍）后签名对不上：验签拒绝")
    void tamperedAmountFailsSignature() {
        String body = payload(Map.of(
                "notifyId", "tq-1", "outTradeNo", "order-1", "totalFeeMinor", 1200,
                "currency", "CNY", "trade_status", "TRADE_SUCCESS"));
        String tampered = body.replace("\"totalFeeMinor\":1200", "\"totalFeeMinor\":12000");

        CallbackSignatureVerifier.Translation translated = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(), tampered));

        assertThat(translated.verified()).isFalse();
        assertThat(translated.failureReason()).contains("签名与报文不一致");
    }

    @Test
    @DisplayName("缺少 sign 字段：直接拒绝，不做任何翻译")
    void missingSignIsRejected() {
        CallbackSignatureVerifier.Translation translated = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(),
                        "{\"notifyId\":\"tq-1\",\"out_trade_no\":\"order-1\",\"totalFeeMinor\":500,"
                                + "\"currency\":\"CNY\",\"trade_status\":\"TRADE_SUCCESS\"}"));

        assertThat(translated.verified()).isFalse();
    }

    @Test
    @DisplayName("报文不是 JSON：拒绝（失败原因只描述类别，不携带报文片段）")
    void nonJsonBodyIsRejected() {
        CallbackSignatureVerifier.Translation translated = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(), "<html>502</html>"));

        assertThat(translated.verified()).isFalse();
        assertThat(translated.failureReason()).doesNotContain("html");
    }

    @Test
    @DisplayName("未知交易状态按协议漂移拒收；TRADE_CLOSED 映射 FAILED")
    void unknownTradeStateIsRejectedAndClosedMapsFailed() {
        assertThat(outcomeOf("TRADE_UNKNOWN")).isNull();
        assertThat(outcomeOf("TRADE_CLOSED")).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.FAILED);
    }

    @Test
    @DisplayName("非天阙渠道的报文不归本验签器：交给渠道路由去拒绝")
    void foreignChannelIsRejected() {
        CallbackSignatureVerifier.Translation translated = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.WECHAT, Map.of(),
                        payload(Map.of("notifyId", "tq-1", "outTradeNo", "order-1", "totalFeeMinor", 500,
                                "currency", "CNY", "trade_status", "TRADE_SUCCESS"))));

        assertThat(translated.verified()).isFalse();
    }

    @Test
    @DisplayName("商户密钥为空的验签器拒绝构造（fail-closed，无默认密钥兜底）")
    void blankMerchantKeyIsRejected() {
        try {
            new TianqueCallbackVerifier(MERCHANT_ID, "");
            throw new AssertionError("应当拒绝构造");
        } catch (IllegalArgumentException expected) {
            assertThat(expected).hasMessageContaining("密钥");
        }
    }

    // ------------------------------------------------------------------ 金样构造

    /** 用天阙协议的同一套规范化现算签名，组装带 sign 的完整通知原文。 */
    private static String payload(Map<String, Object> fields) {
        java.util.TreeMap<String, String> signed = new java.util.TreeMap<>();
        fields.forEach((key, value) -> signed.put(key, String.valueOf(value)));
        String sign = TianqueCodec.sign(signed, MERCHANT_KEY);
        StringBuilder json = new StringBuilder("{");
        signed.forEach((key, value) -> {
            if (json.length() > 1) {
                json.append(',');
            }
            json.append('"').append(key).append("\":");
            json.append(value.chars().allMatch(Character::isDigit) ? value : "\"" + value + "\"");
        });
        json.append(",\"sign\":\"").append(sign).append("\"}");
        return json.toString();
    }

    private PaymentGatewayPort.ChannelPayOutcome outcomeOf(String tradeStatus) {
        CallbackSignatureVerifier.Translation translated = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(),
                        payload(Map.of("notifyId", "tq-1", "outTradeNo", "order-1", "totalFeeMinor", 500,
                                "currency", "CNY", "trade_status", tradeStatus))));
        return translated.verified() ? translated.outcome() : null;
    }
}
