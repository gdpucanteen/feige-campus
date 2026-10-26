package com.feige.v2.infrastructure.channel;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 微信支付 APIv3 的签名与回调解密原语（V2 只用 JDK 实现，不引入厂商 SDK）。
 *
 * <p>理由：回调安全判定必须逐条可测（验签失败、金额不符、商户号不符分别要能单独构造用例），
 * 厂商 SDK 会把验签、解密与 HTTP 细节打包成一个不透明的 "NotificationParser"，
 * 一旦解析异常就无从区分"伪造"与"版本不兼容"。请求签名同理：只有 5 行明文拼接规则。
 *
 * <p>报文规则（微信官方约定）：
 * <ul>
 *   <li>请求签名串 = {@code method\nurl\ntimestamp\nnonce\nbody\n}，SHA256withRSA + 商户私钥；</li>
 *   <li>回调验签串 = {@code timestamp\nnonce\nciphertext\n}，用平台证书公钥验证；</li>
 *   <li>回调资源 = AES-256-GCM，密钥为 APIv3 key，IV 为 nonce，AAD 为 associated_data，
 *       密文 base64 解出的尾部 16 字节是 GCM tag。</li>
 * </ul>
 */
public final class WechatPayV3Crypto {

    private static final int TAG_BITS = 128;

    private final PublicKey platformCertificatePublicKey;
    private final PrivateKey merchantPrivateKey;
    private final SecretKeySpec apiV3Key;
    private final String merchantId;
    private final String certificateSerialNumber;

    public WechatPayV3Crypto(PublicKey platformCertificatePublicKey,
                             PrivateKey merchantPrivateKey,
                             byte[] apiV3KeyBytes,
                             String merchantId,
                             String certificateSerialNumber) {
        if (apiV3KeyBytes == null || apiV3KeyBytes.length != 32) {
            throw new IllegalArgumentException("APIv3 密钥必须是 32 字节（与商户平台配置一致）");
        }
        if (merchantId == null || merchantId.isBlank()) {
            throw new IllegalArgumentException("商户号不能为空");
        }
        this.platformCertificatePublicKey = platformCertificatePublicKey;
        this.merchantPrivateKey = merchantPrivateKey;
        this.apiV3Key = new SecretKeySpec(apiV3KeyBytes, "AES");
        this.merchantId = merchantId;
        this.certificateSerialNumber = certificateSerialNumber;
    }

    public String merchantId() {
        return merchantId;
    }

    public String certificateSerialNumber() {
        return certificateSerialNumber;
    }

    /** 构造 {@code Authorization: WECHATPAY2-SHA256-RSA2048 ...} 里的 signature 字段。 */
    public String signRequest(String method, String urlPath, long timestamp, String nonce, String body) {
        String message = method.toUpperCase() + "\n" + urlPath + "\n" + timestamp + "\n" + nonce + "\n"
                + (body == null ? "" : body) + "\n";
        return sign(message, merchantPrivateKey);
    }

    /**
     * 小程序调起支付（{@code wx.requestPayment}）的 {@code paySign}：对
     * {@code appId\ntimeStamp\nnonceStr\npackage\n} 的商户私钥 RSA-SHA256 签名
     * （微信支付 V3「小程序调起支付数据签名」，串尾有换行、无 prepayId 字段）。
     */
    public String signClientPayment(String appId, String timeStamp, String nonceStr, String prepayId) {
        String message = appId + "\n" + timeStamp + "\n" + nonceStr + "\n" + "prepay_id=" + prepayId + "\n";
        return sign(message, merchantPrivateKey);
    }

    /** @param signature base64 的平台签名 */
    public boolean verifyCallback(String timestamp, String nonce, String ciphertext, String signature) {
        if (platformCertificatePublicKey == null) {
            throw new IllegalStateException("未配置微信支付平台证书公钥，无法验签");
        }
        if (timestamp == null || nonce == null || ciphertext == null || signature == null) {
            return false;
        }
        String message = timestamp + "\n" + nonce + "\n" + ciphertext + "\n";
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(platformCertificatePublicKey);
            verifier.update(message.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            // 验签异常一律视为失败：绝不允许"解析不了就当通过"
            return false;
        }
    }

    /** 时间戳偏差过大视为重放（微信要求 5 分钟内）。 */
    public boolean timestampWithinWindow(String timestamp, long nowEpochSecond, long toleranceSeconds) {
        try {
            long value = Long.parseLong(timestamp);
            return Math.abs(nowEpochSecond - value) <= toleranceSeconds;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    public String decryptResource(String nonce, String ciphertextBase64, String associatedData) {
        byte[] combined = Base64.getDecoder().decode(ciphertextBase64);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, apiV3Key,
                    new GCMParameterSpec(TAG_BITS, nonce.getBytes(StandardCharsets.UTF_8)));
            if (associatedData != null && !associatedData.isEmpty()) {
                cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            }
            return new String(cipher.doFinal(combined), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("回调解密失败：密钥不匹配或报文被篡改", ex);
        }
    }

    /** 供测试与联调自签：用商户私钥模拟平台签名（生产必须用平台证书私钥）。 */
    public static String sign(String message, PrivateKey privateKey) {
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(message.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("签名失败", ex);
        }
    }
}
