package com.feige.v2.infrastructure.channel;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Objects;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 微信支付 APIv3 回调验签适配器：把 {@link WechatPayV3Crypto} 的签名/解密原语接到
 * {@link CallbackSignatureVerifier} 端口上，并完成"通知报文 → V2 中立事实"的翻译。
 *
 * <p>判定顺序（每一步失败都要能被单独构造用例，出错表现各不相同）：
 * 渠道归属 → 头部齐备 → 证书序列号钉扎 → 时间戳窗口（防重放）→ RSA 验签 →
 * 报文解析 → AES-GCM 解密 → 明文解析 → 状态归一。验签必须先于解密：
 * 伪造报文永远拿不到明文，解密失败只可能来自密钥漂移或渠道侧异常。
 *
 * <p>失败原因只描述类别，不携带报文片段；原始报文经 {@code payloadDigest} 参与收件箱判重，
 * 明文与密文都不进日志、不进响应。
 */
public final class WechatPayV3CallbackVerifier implements CallbackSignatureVerifier {

    public static final String HEADER_TIMESTAMP = "Wechatpay-Timestamp";
    public static final String HEADER_NONCE = "Wechatpay-Nonce";
    public static final String HEADER_SIGNATURE = "Wechatpay-Signature";
    public static final String HEADER_SERIAL = "Wechatpay-Serial";

    /** 微信官方建议的 5 分钟窗口；超窗按疑似重放拒收。 */
    public static final long DEFAULT_TIMESTAMP_TOLERANCE_SECONDS = 300;

    private final WechatPayV3Crypto crypto;
    private final TimeProvider time;
    private final ObjectMapper mapper;
    private final long toleranceSeconds;

    public WechatPayV3CallbackVerifier(WechatPayV3Crypto crypto, TimeProvider time) {
        this(crypto, time, new ObjectMapper(), DEFAULT_TIMESTAMP_TOLERANCE_SECONDS);
    }

    public WechatPayV3CallbackVerifier(WechatPayV3Crypto crypto, TimeProvider time, ObjectMapper mapper,
                                       long toleranceSeconds) {
        this.crypto = Objects.requireNonNull(crypto, "crypto");
        this.time = Objects.requireNonNull(time, "time");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        if (toleranceSeconds <= 0) {
            throw new IllegalArgumentException("时间戳容忍窗口必须为正秒数");
        }
        this.toleranceSeconds = toleranceSeconds;
    }

    @Override
    public Translation verify(RawCallback callback) {
        if (callback.channel() != PaymentChannel.WECHAT) {
            return Translation.reject("渠道 " + callback.channel() + " 不属于微信验签器");
        }
        String timestamp = callback.header(HEADER_TIMESTAMP);
        String nonce = callback.header(HEADER_NONCE);
        String signature = callback.header(HEADER_SIGNATURE);
        String serial = callback.header(HEADER_SERIAL);
        if (isBlank(timestamp) || isBlank(nonce) || isBlank(signature)) {
            return Translation.reject("缺少微信验签头（Timestamp/Nonce/Signature）");
        }
        if (!crypto.certificateSerialNumber().equals(serial)) {
            return Translation.reject("证书序列号与钉扎的平台证书不一致");
        }
        if (!crypto.timestampWithinWindow(timestamp, time.now().getEpochSecond(), toleranceSeconds)) {
            return Translation.reject("时间戳超出容忍窗口，按疑似重放拒收");
        }
        if (!crypto.verifyCallback(timestamp, nonce, callback.body(), signature)) {
            return Translation.reject("签名与报文不一致");
        }

        JsonNode envelope;
        try {
            envelope = mapper.readTree(callback.body());
        } catch (Exception ex) {
            return Translation.reject("通知报文不是合法 JSON");
        }
        String notificationId = envelope.path("id").asText(null);
        if (isBlank(notificationId)) {
            return Translation.reject("通知缺少唯一 ID，无法派生幂等键");
        }
        JsonNode resource = envelope.path("resource");
        String ciphertext = resource.path("ciphertext").asText(null);
        String resourceNonce = resource.path("nonce").asText(null);
        String associatedData = resource.path("associated_data").asText(null);
        if (isBlank(ciphertext) || isBlank(resourceNonce)) {
            return Translation.reject("通知缺少加密资源，无法取得交易事实");
        }

        String plaintext;
        try {
            plaintext = crypto.decryptResource(resourceNonce, ciphertext, associatedData);
        } catch (RuntimeException ex) {
            // 解密异常不得携带异常消息（可能含密钥信息），只报类别。
            return Translation.reject("回调解密失败：密钥不匹配或资源被篡改");
        }
        JsonNode fact;
        try {
            fact = mapper.readTree(plaintext);
        } catch (Exception ex) {
            return Translation.reject("解密明文不是合法 JSON");
        }

        String outTradeNo = fact.path("out_trade_no").asText(null);
        String merchantId = fact.path("mchid").asText(null);
        String tradeState = fact.path("trade_state").asText(null);
        long totalMinor = fact.path("amount").path("total").asLong(-1L);
        String currency = fact.path("amount").path("currency").asText(null);
        if (isBlank(outTradeNo)) {
            return Translation.reject("通知缺少商户单号");
        }
        if (isBlank(merchantId)) {
            return Translation.reject("通知缺少商户号");
        }
        if (totalMinor < 0 || isBlank(currency)) {
            return Translation.reject("通知缺少实付金额或币种");
        }
        PaymentGatewayPort.ChannelPayOutcome outcome = mapOutcome(tradeState);
        if (outcome == null) {
            return Translation.reject("未知交易状态，按协议漂移拒收");
        }
        return new Translation(true, crypto.certificateSerialNumber(), null, notificationId,
                payloadDigest(notificationId, callback.body()), merchantId, outTradeNo, outTradeNo,
                Money.ofMinor(totalMinor, currency.trim()), outcome);
    }

    /**
     * 交易状态归一：SUCCESS 之外的终态失败（PAYERROR/CLOSED/REVOKED）映射为 FAILED；
     * 中间态与退款态映射为 PENDING，由后续终态回调或主动查询收敛，绝不臆测资金结论。
     */
    private static PaymentGatewayPort.ChannelPayOutcome mapOutcome(String tradeState) {
        if (isBlank(tradeState)) {
            return null;
        }
        return switch (tradeState.trim().toUpperCase()) {
            case "SUCCESS" -> PaymentGatewayPort.ChannelPayOutcome.PAID;
            case "PAYERROR", "CLOSED", "REVOKED" -> PaymentGatewayPort.ChannelPayOutcome.FAILED;
            case "NOTPAY", "USERPAYING", "ACCEPT", "REFUND" -> PaymentGatewayPort.ChannelPayOutcome.PENDING;
            default -> null;
        };
    }

    /** 收件箱判重摘要：通知 ID + 原始报文，重放投递必然得到同一摘要。 */
    private static String payloadDigest(String notificationId, String body) {
        return AesGcmCipher.sha256Hex((notificationId + '\n' + body).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 由部署配置构造：平台证书（X.509 PEM，取其公钥做验签钉扎）+ 商户私钥（PKCS#8 PEM）+
     * APIv3 密钥（32 字节）。仅支持 PKCS#8：PKCS#1 需要额外解析器，供应商控制台可直接导出 PKCS#8。
     */
    public static WechatPayV3CallbackVerifier fromPem(String platformCertificatePem,
                                                      String merchantPrivateKeyPkcs8Pem,
                                                      byte[] apiV3Key,
                                                      String merchantId,
                                                      String certificateSerial,
                                                      TimeProvider time) {
        try {
            String certBody = pemBody(platformCertificatePem, "CERTIFICATE");
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            PublicKey platformKey = factory.generateCertificate(
                    new java.io.ByteArrayInputStream(Base64.getMimeDecoder().decode(certBody))).getPublicKey();
            String keyBody = pemBody(merchantPrivateKeyPkcs8Pem, "PRIVATE KEY");
            PrivateKey merchantKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(keyBody)));
            WechatPayV3Crypto crypto = new WechatPayV3Crypto(platformKey, merchantKey, apiV3Key, merchantId,
                    certificateSerial);
            return new WechatPayV3CallbackVerifier(crypto, time);
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("微信支付回调验签器初始化失败：证书或私钥无法解析", ex);
        }
    }

    private static String pemBody(String pem, String label) {
        if (pem == null || !pem.contains("BEGIN " + label)) {
            throw new IllegalStateException("PEM 缺少 " + label + " 段");
        }
        return pem.replaceAll("-----BEGIN [A-Z0-9 ]+-----", "")
                .replaceAll("-----END [A-Z0-9 ]+-----", "")
                .replaceAll("\\s", "");
    }
}
