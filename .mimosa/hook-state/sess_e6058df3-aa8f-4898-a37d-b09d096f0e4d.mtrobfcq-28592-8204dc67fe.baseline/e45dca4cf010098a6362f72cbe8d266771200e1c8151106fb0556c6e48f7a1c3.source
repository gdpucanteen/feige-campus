package com.feige.service;

import com.feige.service.domain.course.util.ZhengfangRsaEncryptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 正方教务系统 RSA 加密工具单元测试。
 *
 * <p>通过本地生成的 RSA 密钥对验证：用 modulus/exponent（Base64）公钥加密后，
 * 私钥解密应还原明文，等价于正方前端 JS 的 {@code hex2b64(rsaKey.encrypt(password))} 逻辑。
 */
@Tag("unit")
class ZhengfangRsaEncryptorUnitTest {

    @Test
    @DisplayName("公钥加密后私钥可解密还原明文")
    void encrypt_thenDecrypt_returnsOriginal() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String exponentB64 = Base64.getEncoder().encodeToString(publicKey.getPublicExponent().toByteArray());

        String password = "mySecretP@ss123";
        String cipherB64 = ZhengfangRsaEncryptor.encrypt(password, modulusB64, exponentB64);

        assertNotNull(cipherB64);
        assertNotEquals(password, cipherB64);

        assertEquals(password, decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("exponent 为空时使用默认 65537 仍可解密还原")
    void encrypt_blankExponent_usesDefault() throws Exception {
        KeyPair keyPair = generateKeyPair(); // 默认公钥指数即 65537
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());

        String password = "test123";
        String cipherB64 = ZhengfangRsaEncryptor.encrypt(password, modulusB64, null);

        assertEquals(password, decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("中文密码加密后可正确还原")
    void encrypt_chinesePassword_roundTrip() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String exponentB64 = Base64.getEncoder().encodeToString(publicKey.getPublicExponent().toByteArray());

        String password = "密码abc123";
        String cipherB64 = ZhengfangRsaEncryptor.encrypt(password, modulusB64, exponentB64);

        assertEquals(password, decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("modulus 为空时抛出 IllegalArgumentException")
    void encrypt_blankModulus_throws() {
        assertThrows(IllegalArgumentException.class,
                () -> ZhengfangRsaEncryptor.encrypt("pwd", "", null));
    }

    @Test
    @DisplayName("password 为 null 时抛出 IllegalArgumentException")
    void encrypt_nullPassword_throws() {
        assertThrows(IllegalArgumentException.class,
                () -> ZhengfangRsaEncryptor.encrypt(null, "modulus", null));
    }

    @Test
    @DisplayName("空字符串密码加密后可正确还原")
    void encrypt_emptyPassword_roundTrip() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String exponentB64 = Base64.getEncoder().encodeToString(publicKey.getPublicExponent().toByteArray());
        String cipherB64 = ZhengfangRsaEncryptor.encrypt("", modulusB64, exponentB64);
        assertEquals("", decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("超长密码加密后可正确还原")
    void encrypt_longPassword_roundTrip() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String exponentB64 = Base64.getEncoder().encodeToString(publicKey.getPublicExponent().toByteArray());
        String password = "a".repeat(100);
        String cipherB64 = ZhengfangRsaEncryptor.encrypt(password, modulusB64, exponentB64);
        assertEquals(password, decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("特殊字符密码加密后可正确还原")
    void encrypt_specialCharsPassword_roundTrip() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String exponentB64 = Base64.getEncoder().encodeToString(publicKey.getPublicExponent().toByteArray());
        String password = "P@ssw0rd!#$%^&*()";
        String cipherB64 = ZhengfangRsaEncryptor.encrypt(password, modulusB64, exponentB64);
        assertEquals(password, decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("modulus为空白时抛出IllegalArgumentException")
    void encrypt_whitespaceModulus_throws() {
        assertThrows(IllegalArgumentException.class,
                () -> ZhengfangRsaEncryptor.encrypt("pwd", "  ", null));
    }

    @Test
    @DisplayName("exponent解析失败时使用默认65537")
    void encrypt_invalidExponent_usesDefault() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String cipherB64 = ZhengfangRsaEncryptor.encrypt("test123", modulusB64, "!!!invalid!!!");
        assertEquals("test123", decrypt(cipherB64, keyPair));
    }

    @Test
    @DisplayName("加密结果为合法Base64格式")
    void encrypt_resultIsBase64() throws Exception {
        KeyPair keyPair = generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String modulusB64 = Base64.getEncoder().encodeToString(publicKey.getModulus().toByteArray());
        String exponentB64 = Base64.getEncoder().encodeToString(publicKey.getPublicExponent().toByteArray());
        String cipherB64 = ZhengfangRsaEncryptor.encrypt("test", modulusB64, exponentB64);
        assertNotNull(cipherB64);
        assertDoesNotThrow(() -> Base64.getDecoder().decode(cipherB64));
    }

    private String decrypt(String cipherB64, KeyPair keyPair) throws Exception {
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.DECRYPT_MODE, keyPair.getPrivate());
        byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(cipherB64));
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    private KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(1024);
        return gen.generateKeyPair();
    }
}
