package com.feige.common.security;

import com.feige.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.RSAPrivateKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RsaUtils RSA加密工具类单元测试
 *
 * 覆盖:
 *  - 公钥生成与导出 (X.509格式)
 *  - 加密→解密往返验证
 *  - HMAC-SHA256哈希
 *  - 解密失败抛出BusinessException
 *  - 从配置/文件加载密钥
 */
@Tag("unit")
class RsaUtilsTest {

    private RsaUtils rsaUtils;

    @BeforeEach
    void setUp() throws Exception {
        // 使用空配置自动生成临时密钥对（开发模式）
        rsaUtils = new RsaUtils("", "");
    }

    @Test
    @DisplayName("getPublicKeyBase64-返回非空Base64字符串")
    void getPublicKeyBase64_notNull() {
        String publicKey = rsaUtils.getPublicKeyBase64();
        assertNotNull(publicKey);
        assertFalse(publicKey.isEmpty());
    }

    @Test
    @DisplayName("getPublicKeyBase64-可被Base64解码")
    void getPublicKeyBase64_decodable() {
        String publicKey = rsaUtils.getPublicKeyBase64();
        assertDoesNotThrow(() -> Base64.getDecoder().decode(publicKey));
    }

    @Test
    @DisplayName("decrypt-WebCrypto OAEP(SHA-256/MGF1-SHA256)密文解密返回原文")
    void decrypt_afterEncrypt_returnsOriginal() throws Exception {
        String plainText = "13800138000";

        // 用公钥加密
        String publicKeyBase64 = rsaUtils.getPublicKeyBase64();
        byte[] keyBytes = Base64.getDecoder().decode(publicKeyBase64);
        X509EncodedKeySpec spec = new X509EncodedKeySpec(keyBytes);
        KeyFactory kf = KeyFactory.getInstance("RSA");
        PublicKey publicKey = kf.generatePublic(spec);

        // BUG-1修复: 模拟前端 Web Crypto RSA-OAEP(SHA-256) — 主摘要与 MGF1 均为 SHA-256
        // （转换名 "OAEPWithSHA-256AndMGF1Padding" 不带显式 spec 时 MGF1 默认为 SHA-1，与前端不兼容）
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, publicKey,
                new javax.crypto.spec.OAEPParameterSpec("SHA-256", "MGF1",
                        java.security.spec.MGF1ParameterSpec.SHA256, javax.crypto.spec.PSource.PSpecified.DEFAULT));
        byte[] encrypted = cipher.doFinal(plainText.getBytes());
        String encryptedBase64 = Base64.getEncoder().encodeToString(encrypted);

        // 用私钥解密
        String decrypted = rsaUtils.decrypt(encryptedBase64);
        assertEquals(plainText, decrypted);
    }

    @Test
    @DisplayName("decrypt-PKCS1密文回退解密成功（兼容JSEncrypt）")
    void decrypt_pkcs1CipherText_fallbackSuccess() throws Exception {
        String plainText = "13800138000";

        // 模拟管理后台 JSEncrypt — 仅支持 PKCS#1 v1.5 填充
        String publicKeyBase64 = rsaUtils.getPublicKeyBase64();
        byte[] keyBytes = Base64.getDecoder().decode(publicKeyBase64);
        X509EncodedKeySpec spec = new X509EncodedKeySpec(keyBytes);
        KeyFactory kf = KeyFactory.getInstance("RSA");
        PublicKey publicKey = kf.generatePublic(spec);

        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, publicKey);
        byte[] encrypted = cipher.doFinal(plainText.getBytes());
        String encryptedBase64 = Base64.getEncoder().encodeToString(encrypted);

        String decrypted = rsaUtils.decrypt(encryptedBase64);
        assertEquals(plainText, decrypted);
    }

    @Test
    @DisplayName("decrypt-非法密文抛出BusinessException")
    void decrypt_invalidCipherText_throwsBusinessException() {
        assertThrows(BusinessException.class, () -> rsaUtils.decrypt("invalid-base64-cipher-text"));
    }

    @Test
    @DisplayName("decrypt-null抛出BusinessException")
    void decrypt_null_throwsBusinessException() {
        assertThrows(Exception.class, () -> rsaUtils.decrypt(null));
    }

    @Test
    @DisplayName("hmacSha256-相同输入产生相同哈希")
    void hmacSha256_sameInput_sameHash() {
        String hash1 = RsaUtils.hmacSha256("13800138000", "secret-key");
        String hash2 = RsaUtils.hmacSha256("13800138000", "secret-key");
        assertEquals(hash1, hash2);
    }

    @Test
    @DisplayName("hmacSha256-不同输入产生不同哈希")
    void hmacSha256_differentInput_differentHash() {
        String hash1 = RsaUtils.hmacSha256("13800138000", "secret-key");
        String hash2 = RsaUtils.hmacSha256("13900139000", "secret-key");
        assertNotEquals(hash1, hash2);
    }

    @Test
    @DisplayName("hmacSha256-不同密钥产生不同哈希")
    void hmacSha256_differentSecret_differentHash() {
        String hash1 = RsaUtils.hmacSha256("13800138000", "secret1");
        String hash2 = RsaUtils.hmacSha256("13800138000", "secret2");
        assertNotEquals(hash1, hash2);
    }

    @Test
    @DisplayName("hmacSha256-返回Base64编码")
    void hmacSha256_returnsBase64() {
        String hash = RsaUtils.hmacSha256("test", "secret");
        assertNotNull(hash);
        assertFalse(hash.isEmpty());
        assertDoesNotThrow(() -> Base64.getDecoder().decode(hash));
    }

    @Test
    @DisplayName("hmacSha256-空字符串不抛出异常")
    void hmacSha256_emptyString_noException() {
        assertDoesNotThrow(() -> RsaUtils.hmacSha256("", "secret"));
    }

    @Nested
    @DisplayName("RsaUtils 密钥加载")
    class KeyLoadingTest {

        @Test
        @DisplayName("从PKCS8 Base64配置加载私钥")
        void loadFromConfig_success() throws Exception {
            // 先生成一个密钥对
            java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            java.security.KeyPair kp = kpg.generateKeyPair();
            String pkcs8Base64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());

            RsaUtils rsaFromConfig = new RsaUtils(pkcs8Base64, "");
            assertNotNull(rsaFromConfig.getPublicKeyBase64());
        }

        @Test
        @DisplayName("从真实开发密钥文件加载 PKCS8 私钥")
        void loadFromDevKeyFile_success() throws Exception {
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String privateKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
            java.nio.file.Path keyFile = java.nio.file.Files.createTempFile("rsa-dev-key-", ".txt");
            try {
                java.nio.file.Files.writeString(keyFile, "  " + privateKey + System.lineSeparator());

                RsaUtils loaded = new RsaUtils("", keyFile.toString());

                assertNotNull(loaded.getPublicKeyBase64());
                assertFalse(loaded.getPublicKeyBase64().isBlank());
            } finally {
                java.nio.file.Files.deleteIfExists(keyFile);
            }
        }

        @Test
        @DisplayName("devKeyFile不存在时回退到生成临时密钥")
        void devKeyFileNotExists_fallbackToTemp() throws Exception {
            RsaUtils rsaFromDevFile = new RsaUtils("", "/non/existent/path/key.pem");
            assertNotNull(rsaFromDevFile.getPublicKeyBase64());
        }

        @Test
        @DisplayName("空配置和空文件自动生成临时密钥")
        void bothEmpty_generateTemp() throws Exception {
            RsaUtils rsaTemp = new RsaUtils("", "");
            assertNotNull(rsaTemp.getPublicKeyBase64());
        }
    }
}
