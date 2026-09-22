package com.feige.v2.infrastructure.channel;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 天阙渠道回调验签适配器（契约 {@code tianquePayCallback}，
 * {@code x-provider-verification: tianque-md5-signature}）：把天阙历史协议的
 * MD5 排序签名验签与报文翻译接到 {@link CallbackSignatureVerifier} 端口上。
 *
 * <p>判定顺序：渠道归属 → 报文是 JSON 对象 → 必备字段齐备
 * （notifyId/outTradeNo/totalFeeMinor/currency/tradeStatus/sign）→ 全字段重算 MD5
 * （{@link TianqueCodec#sign}：key 字典序 {@code k=v&} 连接 + {@code key=merchantKey}，
 * 空值参数不参与）→ 常量时间比对 → 状态归一。签名基于<b>原始报文的字段集</b>：
 * 报文多一个字段、少一个字段、改任何一个值，重算签名都对不上。
 *
 * <p>与微信验签器的三点不同（协议事实，不是实现偏好）：
 * <ul>
 *   <li>没有证书：MD5 历史协议无平台证书可钉扎，验签通过后以
 *       {@link #VERIFIED_MARKER} 作为 {@code certificateSerial} 透传——网关口的二次确认
 *       （{@code TianqueChannelGateway#verifySignature}）只核对这枚标记，即
 *       "该事实来自验签入口"，MD5 协议本就没有第二份可确认的材料；</li>
 *   <li>没有报文内商户号：翻译出的 {@code merchantId} 是<b>配置的本渠道商户号</b>
 *       （单商户渠道），它必须登记进 {@code merchant-tenants} 才能归属租户；</li>
 *   <li>没有时间戳窗口：防重放靠收件箱 (渠道, 交易号, 摘要) 判重，伪造报文进不了这一步。</li>
 * </ul>
 *
 * <p>交易状态归一：{@code TRADE_SUCCESS} 映射 PAID；{@code TRADE_CLOSED}/{@code TRADE_FAIL}
 * 映射 FAILED；其余（含缺失）按协议漂移拒收——中间态语义留给终态回调，绝不臆测资金结论。
 */
public final class TianqueCallbackVerifier implements CallbackSignatureVerifier {

    /** 验签通过的钉扎标记：网关二次确认只认它（MD5 协议无证书序列号）。 */
    public static final String VERIFIED_MARKER = "tianque-md5-verified";

    private final String merchantId;
    private final String merchantKey;
    private final ObjectMapper mapper;

    public TianqueCallbackVerifier(String merchantId, String merchantKey) {
        this(merchantId, merchantKey, new ObjectMapper());
    }

    public TianqueCallbackVerifier(String merchantId, String merchantKey, ObjectMapper mapper) {
        this.merchantId = requireText(merchantId, "merchantId");
        if (merchantKey == null || merchantKey.isEmpty()) {
            throw new IllegalArgumentException("天阙商户密钥不得为空");
        }
        this.merchantKey = merchantKey;
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public Translation verify(RawCallback callback) {
        if (callback.channel() != PaymentChannel.TIANQUE) {
            return Translation.reject("渠道 " + callback.channel() + " 不属于天阙验签器");
        }
        JsonNode payload;
        try {
            payload = mapper.readTree(callback.body());
        } catch (Exception ex) {
            return Translation.reject("通知报文不是合法 JSON");
        }
        if (payload == null || !payload.isObject()) {
            return Translation.reject("通知报文不是 JSON 对象");
        }
        String sign = payload.path("sign").asText(null);
        if (isBlank(sign)) {
            return Translation.reject("通知缺少 sign 字段，无法验签");
        }
        // 全字段（除 sign 本身）重算：与签名生成共用同一套规范化（字典序、空值不参与）。
        Map<String, String> signedFields = new TreeMap<>();
        var fields = payload.fields();
        while (fields.hasNext()) {
            var field = fields.next();
            JsonNode value = field.getValue();
            if ("sign".equals(field.getKey())) {
                continue;
            }
            if (!value.isValueNode()) {
                return Translation.reject("通知含非标量字段，超出历史协议范围");
            }
            String text = value.asText();
            if (text != null && !text.isEmpty()) {
                signedFields.put(field.getKey(), text);
            }
        }
        String expected = TianqueCodec.sign(signedFields, merchantKey);
        if (!constantTimeEquals(expected, sign)) {
            return Translation.reject("签名与报文不一致");
        }

        String notificationId = payload.path("notifyId").asText(null);
        if (isBlank(notificationId)) {
            return Translation.reject("通知缺少 notifyId，无法派生幂等键");
        }
        String outTradeNo = firstNonBlank(payload.path("outTradeNo").asText(null),
                payload.path("out_trade_no").asText(null));
        if (isBlank(outTradeNo)) {
            return Translation.reject("通知缺少商户单号");
        }
        long totalFeeMinor = payload.path("totalFeeMinor").asLong(-1L);
        String currency = payload.path("currency").asText(null);
        if (totalFeeMinor < 0) {
            return Translation.reject("通知缺少按分上报的实付金额");
        }
        if (isBlank(currency)) {
            return Translation.reject("通知缺少币种");
        }
        String tradeStatus = firstNonBlank(payload.path("tradeStatus").asText(null),
                payload.path("trade_status").asText(null));
        PaymentGatewayPort.ChannelPayOutcome outcome = mapOutcome(tradeStatus);
        if (outcome == null) {
            return Translation.reject("未知交易状态，按协议漂移拒收");
        }
        return new Translation(true, VERIFIED_MARKER, null, notificationId,
                payloadDigest(notificationId, callback.body()), merchantId, outTradeNo, outTradeNo,
                Money.ofMinor(totalFeeMinor, currency.trim()), outcome);
    }

    /** 交易状态归一：终态失败映射 FAILED，其余未知取值按协议漂移拒收。 */
    private static PaymentGatewayPort.ChannelPayOutcome mapOutcome(String tradeStatus) {
        if (isBlank(tradeStatus)) {
            return null;
        }
        return switch (tradeStatus.trim().toUpperCase()) {
            case "TRADE_SUCCESS", "TRADE_FINISHED" -> PaymentGatewayPort.ChannelPayOutcome.PAID;
            case "TRADE_CLOSED", "TRADE_FAIL", "TRADE_FAILED" -> PaymentGatewayPort.ChannelPayOutcome.FAILED;
            default -> null;
        };
    }

    /** 收件箱判重摘要：通知 ID + 原始报文，重放投递必然得到同一摘要（与微信验签器同口径）。 */
    private static String payloadDigest(String notificationId, String body) {
        return AesGcmCipher.sha256Hex((notificationId + '\n' + body).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 常量时间比对且不区分大小写：MD5 十六进制的 suppliers 大小写历史上两种都出现过。 */
    private static boolean constantTimeEquals(String expected, String provided) {
        return java.security.MessageDigest.isEqual(
                expected.toLowerCase().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                provided.trim().toLowerCase().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private static String firstNonBlank(String first, String second) {
        return !isBlank(first) ? first : second;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("天阙回调验签器缺少 " + field);
        }
        return value.trim();
    }
}
