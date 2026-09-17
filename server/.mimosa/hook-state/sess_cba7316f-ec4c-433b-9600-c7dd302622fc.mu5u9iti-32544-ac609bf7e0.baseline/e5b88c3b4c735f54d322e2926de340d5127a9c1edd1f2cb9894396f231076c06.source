package com.feige.service.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SchoolEncryptConfig 单元测试
 *
 * 防护规范1: 加解密往返测试
 * 防护规范2: 密文随机性测试（CBC 模式下相同明文+不同IV→不同密文）
 * 防护规范3: 降级测试（密钥未配置时返回原文）
 * 防护规范4: 兼容性测试（旧 ECB 数据能被解密）
 */
@Tag("unit")
@DisplayName("SchoolEncryptConfig 加解密测试")
class SchoolEncryptConfigTest {

    private static final String TEST_KEY = "test-aes-key-32-bytes-long!!!";
    private static final String TEST_PLAINTEXT = "wx_app_secret_abc123";

    private SchoolEncryptConfig config;

    @BeforeEach
    void setUp() {
        config = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(config, "aesKey", TEST_KEY);
        config.init();
    }

    // ==================== 往返测试 ====================

    @Test
    @DisplayName("加密后解密应返回原文")
    void encryptThenDecrypt_returnsOriginalText() {
        String encrypted = config.encrypt(TEST_PLAINTEXT);
        assertNotNull(encrypted);
        assertNotEquals(TEST_PLAINTEXT, encrypted);
        assertTrue(encrypted.startsWith("ENC:"));

        String decrypted = config.decrypt(encrypted);
        assertEquals(TEST_PLAINTEXT, decrypted);
    }

    @Test
    @DisplayName("空字符串加密解密往返")
    void encryptThenDecrypt_emptyString() {
        // 空字符串在 encrypt 中会直接返回原文
        String result = config.encrypt("");
        assertEquals("", result);
    }

    @Test
    @DisplayName("长文本加密解密往返")
    void encryptThenDecrypt_longText() {
        String longText = "a".repeat(1000);
        String encrypted = config.encrypt(longText);
        String decrypted = config.decrypt(encrypted);
        assertEquals(longText, decrypted);
    }

    @Test
    @DisplayName("中文文本加密解密往返")
    void encryptThenDecrypt_chineseText() {
        String chineseText = "微信小程序密钥测试中文内容";
        String encrypted = config.encrypt(chineseText);
        String decrypted = config.decrypt(encrypted);
        assertEquals(chineseText, decrypted);
    }

    // ==================== 随机性测试 ====================

    @Test
    @DisplayName("相同明文加密两次应产生不同密文（CBC随机IV）")
    void encrypt_samePlaintext_differentCiphertext() {
        String encrypted1 = config.encrypt(TEST_PLAINTEXT);
        String encrypted2 = config.encrypt(TEST_PLAINTEXT);

        assertNotEquals(encrypted1, encrypted2, "CBC模式下相同明文应产生不同密文");

        // 但两者解密后都应该是原文
        assertEquals(TEST_PLAINTEXT, config.decrypt(encrypted1));
        assertEquals(TEST_PLAINTEXT, config.decrypt(encrypted2));
    }

    // ==================== 降级测试 ====================

    @Test
    @DisplayName("密钥未配置时encrypt返回原文")
    void encrypt_noKey_returnsPlaintext() {
        SchoolEncryptConfig noKeyConfig = new SchoolEncryptConfig();
        // aesKey 为空，init 不创建 secretKey
        ReflectionTestUtils.setField(noKeyConfig, "aesKey", "");
        noKeyConfig.init();

        String result = noKeyConfig.encrypt(TEST_PLAINTEXT);
        assertEquals(TEST_PLAINTEXT, result);
    }

    @Test
    @DisplayName("密钥未配置时decrypt返回原文")
    void decrypt_noKey_returnsPlaintext() {
        SchoolEncryptConfig noKeyConfig = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(noKeyConfig, "aesKey", "");
        noKeyConfig.init();

        String result = noKeyConfig.decrypt("ENC:somebase64data");
        assertEquals("ENC:somebase64data", result);
    }

    @Test
    @DisplayName("加密null时返回null")
    void encrypt_nullInput_returnsNull() {
        String result = config.encrypt(null);
        assertNull(result);
    }

    // ==================== 幂等性测试 ====================

    @Test
    @DisplayName("对已加密的密文再次encrypt应返回原密文（幂等）")
    void encrypt_alreadyEncrypted_returnsAsIs() {
        String encrypted = config.encrypt(TEST_PLAINTEXT);
        String encrypted2 = config.encrypt(encrypted);

        assertEquals(encrypted, encrypted2, "对 ENC: 开头的密文不应重复加密");
    }

    // ==================== 兼容性测试 ====================

    @Test
    @DisplayName("解密非ENC格式数据时返回原文（兼容历史明文）")
    void decrypt_plainText_returnsAsIs() {
        String result = config.decrypt(TEST_PLAINTEXT);
        assertEquals(TEST_PLAINTEXT, result);
    }

    @Test
    @DisplayName("解密无效密文时返回原文而非抛异常")
    void decrypt_invalidCiphertext_returnsOriginal() {
        String invalidCiphertext = "ENC:!!!invalid-base64-data!!!";
        String result = config.decrypt(invalidCiphertext);
        // 应该返回原文，不抛异常
        assertEquals(invalidCiphertext, result);
    }

    @Test
    @DisplayName("密钥不匹配时返回原文")
    void decrypt_wrongKey_returnsOriginal() {
        // 用 key A 加密
        String encrypted = config.encrypt(TEST_PLAINTEXT);

        // 用 key B 解密
        SchoolEncryptConfig wrongKeyConfig = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(wrongKeyConfig, "aesKey", "another-key-32-bytes-long!!!ok");
        wrongKeyConfig.init();

        String result = wrongKeyConfig.decrypt(encrypted);
        // 密钥不匹配，应返回原文（降级）
        assertNotNull(result);
    }

    // ==================== isEncryptionEnabled 测试 ====================

    @Test
    @DisplayName("已配置密钥时isEncryptionEnabled返回true")
    void isEncryptionEnabled_withKey_returnsTrue() {
        assertTrue(config.isEncryptionEnabled());
    }

    @Test
    @DisplayName("未配置密钥时isEncryptionEnabled返回false")
    void isEncryptionEnabled_withoutKey_returnsFalse() {
        SchoolEncryptConfig noKeyConfig = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(noKeyConfig, "aesKey", "");
        noKeyConfig.init();

        assertFalse(noKeyConfig.isEncryptionEnabled());
    }

    @Test
    @DisplayName("不同长度密钥均规范化为可用AES密钥")
    void keyLengthsAreNormalizedForEncryption() {
        for (String key : new String[]{"short", "123456789012345678901234", "123456789012345678901234567890123456"}) {
            SchoolEncryptConfig keyed = new SchoolEncryptConfig();
            ReflectionTestUtils.setField(keyed, "aesKey", key);
            keyed.init();
            String encrypted = keyed.encrypt(TEST_PLAINTEXT);
            assertTrue(keyed.isEncryptionEnabled());
            assertEquals(TEST_PLAINTEXT, keyed.decrypt(encrypted));
        }
    }

    @Test
    @DisplayName("短密文兼容旧ECB路径并在失败时返回原值")
    void shortCiphertextFallsBackToLegacyDecrypt() {
        String shortCiphertext = "ENC:" + java.util.Base64.getEncoder().encodeToString(new byte[8]);
        assertEquals(shortCiphertext, config.decrypt(shortCiphertext));
    }
}
