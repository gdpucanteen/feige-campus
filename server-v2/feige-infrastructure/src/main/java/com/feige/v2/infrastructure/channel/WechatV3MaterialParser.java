package com.feige.v2.infrastructure.channel;

import java.io.ByteArrayInputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.config.PaymentChannelConfigManager;

/**
 * 微信 V3 凭据束 → {@link WechatPayV3Crypto}：与装配层的 env 解析同一规则
 * （X.509 平台证书 + PKCS#8 商户私钥 + base64 APIv3 密钥），只是输入从配置属性
 * 换成了保险柜/保存请求的明文束。解析失败抛 {@code VALIDATION_FAILED}——
 * 坏材料在保存时被拒绝，进不了保险柜。
 */
final class WechatV3MaterialParser {

    private WechatV3MaterialParser() {
    }

    static WechatPayV3Crypto cryptoOf(PaymentChannelConfigManager.WechatCredentialBundle bundle) {
        try {
            PublicKey platformKey = parsePlatformKey(bundle.platformCertificatePem());
            PrivateKey merchantKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder()
                            .decode(pemBody(bundle.merchantPrivateKeyPem(), "PRIVATE KEY"))));
            byte[] apiV3Key = Base64.getDecoder().decode(bundle.apiV3KeyBase64().trim());
            return new WechatPayV3Crypto(platformKey, merchantKey, apiV3Key,
                    bundle.merchantId().trim(), bundle.certificateSerial().trim());
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("微信材料解析失败（平台证书/商户私钥/APIv3 密钥格式非法）: "
                    + ex.getMessage());
        }
    }

    /**
     * 平台侧材料优先按 X.509 CERTIFICATE 解析（生产行为，与装配层同规则）；
     * 兼容裸 PUBLIC KEY 段——同一把公钥的等价形态，验证语义完全一致。
     */
    private static PublicKey parsePlatformKey(String pem) throws GeneralSecurityException {
        if (pem != null && pem.contains("BEGIN CERTIFICATE")) {
            return CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Base64.getMimeDecoder()
                            .decode(pemBody(pem, "CERTIFICATE"))))
                    .getPublicKey();
        }
        return KeyFactory.getInstance("RSA")
                .generatePublic(new java.security.spec.X509EncodedKeySpec(Base64.getMimeDecoder()
                        .decode(pemBody(pem, "PUBLIC KEY"))));
    }

    private static String pemBody(String pem, String label) {
        if (pem == null || !pem.contains("BEGIN " + label)) {
            throw ErrorCode.VALIDATION_FAILED.of("PEM 缺少 " + label + " 段");
        }
        return pem.replaceAll("-----BEGIN [A-Z0-9 ]+-----", "")
                .replaceAll("-----END [A-Z0-9 ]+-----", "")
                .replaceAll("\\s", "");
    }
}
