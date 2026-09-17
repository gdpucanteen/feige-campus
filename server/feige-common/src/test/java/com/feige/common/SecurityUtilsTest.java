package com.feige.common;

import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * JWT和RSA工具类测试
 */
@Tag("unit")
class SecurityUtilsTest {

    @Test
    @DisplayName("JWT生成和验证")
    void testJwtGenerateAndVerify() {
        JwtUtils jwtUtils = new JwtUtils(
            "test-access-secret-key-32bytes!!", "test-refresh-secret-key-32bytes!!", 1800, 604800,
            "feige-campus", "feige-api"
        );

        String accessToken = jwtUtils.generateAccessToken("user123", "user", 1L);
        assertNotNull(accessToken);
        assertTrue(jwtUtils.isValid(accessToken));
        assertEquals("user123", jwtUtils.getUserId(accessToken));
        assertEquals("user", jwtUtils.getRole(accessToken));
        assertEquals(1L, jwtUtils.getSchoolId(accessToken));
    }

    @Test
    @DisplayName("JWT无效Token")
    void testJwtInvalid() {
        JwtUtils jwtUtils = new JwtUtils(
            "test-access-secret-key-32bytes!!", "test-refresh-secret-key-32bytes!!", 1800, 604800,
            "feige-campus", "feige-api"
        );
        assertFalse(jwtUtils.isValid("invalid-token"));
        assertNull(jwtUtils.getUserId("invalid-token"));
    }

    @Test
    @DisplayName("RSA加解密")
    void testRsaEncryptDecrypt() throws Exception {
        RsaUtils rsaUtils = new RsaUtils("", "");
        String publicKey = rsaUtils.getPublicKeyBase64();
        assertNotNull(publicKey);

        // 用公钥加密
        String plainText = "13800138000";
        java.security.spec.X509EncodedKeySpec spec = new java.security.spec.X509EncodedKeySpec(
            java.util.Base64.getDecoder().decode(publicKey)
        );
        java.security.KeyFactory kf = java.security.KeyFactory.getInstance("RSA");
        java.security.PublicKey pubKey = kf.generatePublic(spec);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        // 与前端 Web Crypto RSA-OAEP(SHA-256) 对齐：显式固定 MGF1=SHA-256
        // （不传 spec 时 MGF1 默认落 SHA-1，与 RsaUtils.decrypt 的 OAEP-SHA256/MGF1-256 分支不兼容）
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, pubKey,
            new javax.crypto.spec.OAEPParameterSpec("SHA-256", "MGF1",
                java.security.spec.MGF1ParameterSpec.SHA256, javax.crypto.spec.PSource.PSpecified.DEFAULT));
        byte[] encrypted = cipher.doFinal(plainText.getBytes());
        String encryptedBase64 = java.util.Base64.getEncoder().encodeToString(encrypted);

        // 用私钥解密
        String decrypted = rsaUtils.decrypt(encryptedBase64);
        assertEquals(plainText, decrypted);
    }

    @Test
    @DisplayName("HMAC-SHA256哈希")
    void testHmacSha256() {
        String hash1 = RsaUtils.hmacSha256("test", "secret");
        String hash2 = RsaUtils.hmacSha256("test", "secret");
        assertEquals(hash1, hash2); // 相同输入应产生相同哈希

        String hash3 = RsaUtils.hmacSha256("test2", "secret");
        assertNotEquals(hash1, hash3); // 不同输入应产生不同哈希
    }
}
