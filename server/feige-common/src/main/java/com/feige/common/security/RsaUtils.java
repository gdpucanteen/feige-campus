package com.feige.common.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import javax.crypto.Cipher;
import java.math.BigInteger;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPrivateKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * RSA-OAEP 工具类 — 用于手机号加密传输
 * 前端公钥加密 → 后端私钥解密
 * 
 * Bug Fix #11: 修复公钥提取逻辑 — 使用RSAPrivateKeySpec获取modulus
 * 而非错误地用RSAPublicKeySpec从私钥中提取
 */
@Slf4j
@Component
public class RsaUtils {

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final String publicKeyBase64;

    public RsaUtils(
            @Value("${rsa.private-key-base64:}") String privateKeyBase64
    ) throws Exception {
        KeyFactory kf = KeyFactory.getInstance("RSA");

        if (privateKeyBase64 != null && !privateKeyBase64.isEmpty()) {
            // 从配置的PKCS8私钥恢复
            byte[] keyBytes = Base64.getDecoder().decode(privateKeyBase64);
            PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(keyBytes);
            this.privateKey = kf.generatePrivate(spec);
            log.info("RSA私钥已从配置加载");
        } else {
            // 开发环境: 自动生成RSA密钥对
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();
            this.privateKey = kp.getPrivate();
            log.warn("RSA私钥未配置，使用临时密钥对（仅限开发环境，生产环境请配置rsa.private-key-base64）");
        }

        // Bug Fix #11: 正确从私钥提取公钥
        // 1. 使用 RSAPrivateKeySpec 获取 modulus
        RSAPrivateKeySpec privateSpec = kf.getKeySpec(privateKey, RSAPrivateKeySpec.class);
        // 2. 用 modulus + 标准公钥指数(65537) 构造公钥
        RSAPublicKeySpec publicSpec = new RSAPublicKeySpec(
            privateSpec.getModulus(),
            BigInteger.valueOf(65537)  // RSA标准公钥指数 F4
        );
        this.publicKey = kf.generatePublic(publicSpec);

        // 3. 编码为X.509格式（前端使用的标准格式）
        this.publicKeyBase64 = Base64.getEncoder().encodeToString(
            publicKey.getEncoded()  // X.509 SubjectPublicKeyInfo 格式
        );
    }

    /**
     * 获取公钥Base64（X.509格式，前端用于加密）
     */
    public String getPublicKeyBase64() {
        return publicKeyBase64;
    }

    /**
     * 使用私钥解密（RSA-OAEP with SHA-256）
     */
    public String decrypt(String encryptedBase64) {
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(encryptedBase64));
            return new String(decrypted);
        } catch (Exception e) {
            log.error("RSA解密失败: {}", e.getMessage());
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "解密失败");
        }
    }

    /**
     * HMAC-SHA256 哈希（用于手机号索引查询）
     * 将手机号生成不可逆哈希，用于数据库等值查询
     */
    public static String hmacSha256(String data, String secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(), "HmacSHA256"));
            byte[] hash = mac.doFinal(data.getBytes());
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "HMAC计算失败");
        }
    }
}
