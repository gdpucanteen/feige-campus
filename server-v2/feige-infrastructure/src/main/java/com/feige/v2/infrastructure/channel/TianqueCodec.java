package com.feige.v2.infrastructure.channel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 天阙渠道的报文编解码：请求签名、统一下单/退款请求体、下单响应解析。
 * 移植自 V1 {@code PaymentServiceImpl#generateTianQueSign} 与统一下单/退款两段报文构造
 * （协议事实以 V1 生产实现为准，本类不做"顺手改进"——MD5 是天阙开放平台的强制约束，
 * 见 V1 P2-4 说明；接入网关与密钥装配归基础设施配置层）。
 *
 * <p>协议要点（V1 实测口径）：
 * <ul>
 *   <li>签名：参数按 key 字典序排成 {@code k1=v1&k2=v2&…&key=merchantKey} 后取
 *       MD5 大写十六进制；<b>空值参数不参与签名</b>；金额一律传分（字符串十进制）。</li>
 *   <li>统一下单：JSAPI；响应 {@code code} 为 {@code "0"} 或 {@code "SUCCESS"} 视为受理，
 *       携带 {@code prepayId} 与 {@code paySign}（客户端调起收银台用）。</li>
 *   <li>退款：比下单少 body/openId/notifyUrl/tradeType，多 {@code outRefundNo} 与
 *       {@code refundFee}（分）；{@code outRefundNo} 由调用方确定性生成，重复受理靠它去重。</li>
 *   <li>回调：天阙转发微信支付通知（微信 V3 格式），验签复用微信 V3 验签器，
 *       本类不重复实现。</li>
 * </ul>
 */
public final class TianqueCodec {

    /** 下单响应的受理码：天阙历史上两种都出现过，缺一不可。 */
    private static final String CODE_OK = "0";
    private static final String CODE_OK_TEXT = "SUCCESS";

    private TianqueCodec() {
    }

    /**
     * 统一下单（JSAPI）请求体，含 {@code sign} 字段。
     * 返回有序 Map（TreeMap）：直接序列化即得到与签名次序一致的 JSON。
     */
    public static Map<String, String> unifiedOrderRequest(String merchantId, String outTradeNo, long totalFeeFen,
                                                          String body, String openId, String notifyUrl,
                                                          String merchantKey) {
        requireText(merchantId, "merchantId");
        requireText(outTradeNo, "outTradeNo");
        requirePositive(totalFeeFen, "totalFeeFen");
        requireText(openId, "openId");
        requireText(notifyUrl, "notifyUrl");
        requireText(merchantKey, "merchantKey");
        Map<String, String> params = sorted();
        params.put("merchantId", merchantId);
        params.put("outTradeNo", outTradeNo);
        params.put("totalFee", String.valueOf(totalFeeFen));
        params.put("body", body == null || body.isBlank() ? "校园订单" : body);
        params.put("openId", openId);
        params.put("notifyUrl", notifyUrl);
        params.put("tradeType", "JSAPI");
        params.put("sign", sign(params, merchantKey));
        return params;
    }

    /** 渠道退款请求体，含 {@code sign} 字段；{@code outRefundNo} 由调用方确定性生成。 */
    public static Map<String, String> refundRequest(String merchantId, String outTradeNo, long refundFeeFen,
                                                    long totalFeeFen, String outRefundNo, String merchantKey) {
        requireText(merchantId, "merchantId");
        requireText(outTradeNo, "outTradeNo");
        requirePositive(refundFeeFen, "refundFeeFen");
        requirePositive(totalFeeFen, "totalFeeFen");
        requireText(outRefundNo, "outRefundNo");
        requireText(merchantKey, "merchantKey");
        if (refundFeeFen > totalFeeFen) {
            throw ErrorCode.VALIDATION_FAILED.of("退款金额 " + refundFeeFen + " 分超过原单 " + totalFeeFen + " 分");
        }
        Map<String, String> params = sorted();
        params.put("merchantId", merchantId);
        params.put("outTradeNo", outTradeNo);
        params.put("refundFee", String.valueOf(refundFeeFen));
        params.put("totalFee", String.valueOf(totalFeeFen));
        params.put("outRefundNo", outRefundNo);
        params.put("sign", sign(params, merchantKey));
        return params;
    }

    /**
     * V1 协议签名：key 字典序 {@code k=v&} 连接 + {@code key=merchantKey}，MD5 大写十六进制。
     * 空值参数不参与；对返回的请求体 Map 重算必须得到相同结果（签名输入不含 sign 自身）。
     *
     * <p><b>MD5 为天阙渠道协议强制</b>（V1 规范的 sign 算法，不是本系统的加密选型）——
     * 安全扫描按 CWE-327/328 报弱哈希属协议受限的已评审接受项，勿"顺手升级"：
     * 换算法等于让全部天阙商户验签失败；升级须由渠道方发版并双方同步切换。
     */
    public static String sign(Map<String, String> params, String merchantKey) {
        Objects.requireNonNull(merchantKey, "merchantKey");
        if (merchantKey.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙商户密钥不得为空");
        }
        StringBuilder canonical = new StringBuilder();
        new TreeMap<>(params).entrySet().stream()
                .filter(entry -> !("sign".equals(entry.getKey())))
                .filter(entry -> entry.getValue() != null && !entry.getValue().isEmpty())
                .forEach(entry -> canonical.append(entry.getKey()).append('=').append(entry.getValue()).append('&'));
        canonical.append("key=").append(merchantKey);
        return md5UpperHex(canonical.toString());
    }

    /**
     * 统一下单响应解析：受理返回 {@code prepayId}/{@code paySign}（收银台调起参数）；
     * 未受理抛 {@code PAYMENT_GATEWAY_UNAVAILABLE}（可重试），detail 带天阙 msg。
     */
    public static TianqueUnifiedOrder parseUnifiedOrderResponse(String responseBody) {
        requireText(responseBody, "responseBody");
        Map<String, Object> raw = parseJsonObject(responseBody);
        String code = String.valueOf(raw.getOrDefault("code", ""));
        String msg = String.valueOf(raw.getOrDefault("msg", ""));
        if (!CODE_OK.equals(code) && !CODE_OK_TEXT.equalsIgnoreCase(code)) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙统一下单未受理: " + msg);
        }
        String prepayId = String.valueOf(raw.getOrDefault("prepayId", ""));
        String paySign = String.valueOf(raw.getOrDefault("paySign", ""));
        if (prepayId.isEmpty() || "null".equals(prepayId)) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙统一下单响应缺少 prepayId");
        }
        return new TianqueUnifiedOrder(prepayId, paySign);
    }

    /** 渠道受理结论：{@code code ∈ {"0","SUCCESS"}}（大小写不敏感）。 */
    public static boolean isAcceptedResponse(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return false;
        }
        String code = String.valueOf(parseJsonObject(responseBody).getOrDefault("code", ""));
        return CODE_OK.equals(code) || CODE_OK_TEXT.equalsIgnoreCase(code);
    }

    /** 统一下单受理结果：{@code paySign} 原样透传给收银台，本侧不解析其内容。 */
    public record TianqueUnifiedOrder(String prepayId, String paySign) {
    }

    private static Map<String, Object> parseJsonObject(String json) {
        try {
            Object parsed = new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                    json, Object.class);
            if (!(parsed instanceof Map<?, ?> map)) {
                throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙响应不是 JSON 对象");
            }
            return (Map<String, Object>) map;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙响应 JSON 解析失败", ex);
        }
    }

    private static TreeMap<String, String> sorted() {
        return new TreeMap<>();
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙请求字段 " + field + " 不得为空");
        }
    }

    private static void requirePositive(long value, String field) {
        if (value <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙请求字段 " + field + " 必须为正（单位分）");
        }
    }

    private static String md5UpperHex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString().toUpperCase();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 MD5", ex);
        }
    }
}
