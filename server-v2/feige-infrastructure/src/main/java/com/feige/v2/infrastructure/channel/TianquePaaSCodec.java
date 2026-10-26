package com.feige.v2.infrastructure.channel;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

import com.feige.v2.kernel.error.ErrorCode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 天阙 PaaS 开放平台协议编解码（paas.tianquetech.com/docs「公共定义」）。
 *
 * <p>与 {@link TianqueCodec} 的 MD5 历史协议是<b>两套并列协议</b>：PaaS 通用报文
 * {@code {orgId, reqId, reqData, timestamp, version, signType, sign}}，签名是
 * RSA-SHA256（合作方私钥加签、平台公钥验签），金额单位<b>元</b>（两位小数字符串）。
 * 签名串规则：去掉 {@code sign}，其余顶层参数按 key 的 ASCII 升序拼
 * {@code k1=v1&k2=v2&…}——复合值（{@code reqData}/{@code respData}）取其<b>紧凑 JSON 串</b>参与，
 * 各项之间以 {@code &} 分隔且无尾缀（没有历史协议的 {@code key=密钥} 尾巴）。
 *
 * <p>验签基于「解析后重序列化」的紧凑 JSON：与文档示例一致；渠道若按其他排版发送，
 * 验签失败按协议漂移拒绝（fail-closed），由联调暴露而不是静默放行。
 */
public final class TianquePaaSCodec {

    /** 通用应答的受理码（code == "0000" 才有 respData/sign）。 */
    public static final String CODE_OK = "0000";

    private static final JsonMapper MAPPER = new JsonMapper();

    private TianquePaaSCodec() {
    }

    // ------------------------------------------------------------------ 请求封包

    /**
     * 组装并签署通用请求报文：reqData 用紧凑 JSON 内嵌，签名覆盖除 sign 外全部顶层字段。
     *
     * @param timestamp yyyyMMddHHmmss（14 位北京时间），调用方生成以便测试注入
     */
    public static String signedRequest(String orgId, String reqId, Map<String, Object> reqData,
                                       String timestamp, PrivateKey privateKey) {
        requireText(orgId, "orgId");
        requireText(reqId, "reqId");
        requireText(timestamp, "timestamp");
        Objects.requireNonNull(reqData, "reqData");
        Objects.requireNonNull(privateKey, "privateKey");
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("orgId", orgId);
        envelope.put("reqData", reqData);
        envelope.put("reqId", reqId);
        envelope.put("signType", "RSA");
        envelope.put("timestamp", timestamp);
        envelope.put("version", "1.0");
        envelope.put("sign", sign(canonicalOf(envelope), privateKey));
        return toJson(envelope);
    }

    /** 32 位以内的唯一请求 ID：UUID 去横线（文档要求 ≤32 位且合作方内唯一）。 */
    public static String newReqId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    // ------------------------------------------------------------------ 应答/通知验签

    /**
     * 验签并解包通用应答：code != 0000 视为渠道拒绝（抛 {@code PAYMENT_GATEWAY_UNAVAILABLE}）；
     * code == 0000 但验签不过按协议漂移拒绝。验签通过返回 respData（业务数据）。
     */
    public static Map<String, Object> verifyResponse(String responseBody, PublicKey platformKey) {
        requireText(responseBody, "responseBody");
        Objects.requireNonNull(platformKey, "platformKey");
        Map<String, Object> body = parseObject(responseBody);
        String code = text(body.get("code"));
        if (!CODE_OK.equals(code)) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of(
                    "天阙 PaaS 应答未受理: code=" + code + " msg=" + text(body.get("msg")));
        }
        if (!verifySignedObject(body, platformKey)) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS 应答验签失败（协议漂移，拒绝采信）");
        }
        Object respData = body.get("respData");
        if (!(respData instanceof Map<?, ?> map)) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS 应答缺少 respData（code=0000 时必返）");
        }
        return (Map<String, Object>) map;
    }

    /**
     * 通知（扁平报文）验签：去掉 sign 后对全部顶层字段按同一规则验签。
     * PaaS 仅在交易成功时推送支付通知，通过即视为 PAID 事实（业务字段翻译在调用方）。
     */
    public static boolean verifyNotification(String rawBody, PublicKey platformKey) {
        requireText(rawBody, "rawBody");
        Objects.requireNonNull(platformKey, "platformKey");
        return verifySignedObject(parseObject(rawBody), platformKey);
    }

    /** 解析 JSON 对象报文（验签前的统一入口；非对象报文直接按协议漂移拒绝）。 */
    public static Map<String, Object> parseObject(String json) {
        try {
            Object parsed = MAPPER.readValue(json, Object.class);
            if (!(parsed instanceof Map<?, ?> map)) {
                throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS 报文不是 JSON 对象");
            }
            return (Map<String, Object>) map;
        } catch (JacksonException ex) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS 报文 JSON 解析失败", ex);
        }
    }

    // ------------------------------------------------------------------ 签名核心

    /**
     * 待签名字符串：除 {@code sign} 外全部顶层字段按 key ASCII 升序拼 {@code k=v&…}；
     * 复合值（Map/List）取紧凑 JSON，null/缺席字段不参与，标量按字符串原样。
     */
    public static String canonicalOf(Map<String, Object> fields) {
        Objects.requireNonNull(fields, "fields");
        List<String> parts = new ArrayList<>();
        new TreeMap<>(fields).forEach((key, value) -> {
            if ("sign".equals(key) || value == null) {
                return;
            }
            String rendered = value instanceof String text ? text : toJson(value);
            if (rendered.isEmpty()) {
                return;
            }
            parts.add(key + "=" + rendered);
        });
        return String.join("&", parts);
    }

    /** RSA-SHA256 签名，Base64 输出（PaaS 通用报文的 sign 字段格式）。 */
    public static String sign(String canonical, PrivateKey privateKey) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(canonical.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception ex) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS 签名计算失败", ex);
        }
    }

    private static boolean verifySignedObject(Map<String, Object> body, PublicKey platformKey) {
        Object sign = body.get("sign");
        if (!(sign instanceof String signatureText) || signatureText.isBlank()) {
            return false;
        }
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(platformKey);
            signature.update(canonicalOf(body).getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signatureText));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            // 验签任何异常形态都按失败处理（fail-closed），绝不向上抛渠道侧构造的异常
            return false;
        }
    }

    // ------------------------------------------------------------------ 金额（协议单位：元）

    /**
     * 分（minor long）→ 元字符串（两位小数）。BigDecimal 只出现在渠道边界，
     * {@code movePointRight(2)} 的整数结果回填 Money，链路其余位置仍是 long 分。
     */
    public static String yuanOf(long minor) {
        if (minor < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙 PaaS 金额必须非负（分）：" + minor);
        }
        return BigDecimal.valueOf(minor, 2).toPlainString();
    }

    /** 元字符串 → 分；非法格式/负数/超过两位小数一律拒绝（渠道报文不能带歧义进账）。 */
    public static long minorOf(String yuan) {
        requireText(yuan, "yuan");
        try {
            return new BigDecimal(yuan.trim()).movePointRight(2).longValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS 金额格式非法（元）: " + yuan);
        }
    }

    // ------------------------------------------------------------------ PEM 密钥

    /** PKCS#8 PEM（去头尾/换行）→ RSA 私钥。 */
    public static PrivateKey parsePrivateKey(String pem) {
        requireText(pem, "privateKeyPem");
        try {
            byte[] der = decodePem(pem);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception ex) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙 PaaS 商户私钥 PEM 解析失败（需 PKCS#8）", ex);
        }
    }

    /** X.509 PEM（去头尾/换行）→ RSA 公钥（平台公钥）。 */
    public static PublicKey parsePublicKey(String pem) {
        requireText(pem, "platformPublicKeyPem");
        try {
            byte[] der = decodePem(pem);
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception ex) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙 PaaS 平台公钥 PEM 解析失败（需 X.509）", ex);
        }
    }

    private static byte[] decodePem(String pem) {
        String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }

    // ------------------------------------------------------------------ 工具

    /** 紧凑 JSON 序列化（复合值参与签名的唯一合法形态）。 */
    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("天阙 PaaS JSON 序列化失败", ex);
        }
    }

    public static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("天阙 PaaS 字段 " + field + " 不得为空");
        }
    }
}
