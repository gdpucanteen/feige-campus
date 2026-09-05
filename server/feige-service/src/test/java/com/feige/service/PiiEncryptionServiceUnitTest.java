package com.feige.service;

import com.feige.service.domain.user.service.PiiEncryptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T2.5: PII 加密/脱敏服务单元测试
 *
 * 覆盖:
 *  - encrypt: 加密后密文与明文不同
 *  - decrypt: 解密后恢复明文
 *  - maskName: 姓名脱敏（保留首字）
 *  - maskIdNumber: 身份证号脱敏（前3后4）
 *  - 库中存储值非明文: 加密后不含原始明文
 *  - 展示值脱敏: maskName/maskIdNumber 输出不含完整 PII
 */
@Tag("unit")
@DisplayName("T2.5: PiiEncryptionService 加密/脱敏")
class PiiEncryptionServiceUnitTest {

    private PiiEncryptionService piiEncryptionService;

    @BeforeEach
    void setUp() {
        // 使用测试密钥创建实例
        piiEncryptionService = new PiiEncryptionService("test-encryption-key-32chars-ok!!", "dev");
    }

    @Nested
    @DisplayName("加密/解密")
    class EncryptDecryptTests {

        @Test
        @DisplayName("加密后密文与明文不同")
        void encryptedValue_differsFromPlaintext() {
            String plaintext = "张三";
            String encrypted = piiEncryptionService.encrypt(plaintext);
            assertNotNull(encrypted);
            assertNotEquals(plaintext, encrypted);
        }

        @Test
        @DisplayName("解密后恢复明文")
        void decrypt_recoversPlaintext() {
            String plaintext = "110101199001011234";
            String encrypted = piiEncryptionService.encrypt(plaintext);
            String decrypted = piiEncryptionService.decrypt(encrypted);
            assertEquals(plaintext, decrypted);
        }

        @Test
        @DisplayName("库中存储值非明文: 加密后不含原始明文")
        void storedValue_notContainPlaintext() {
            String plaintext = "李四五";
            String encrypted = piiEncryptionService.encrypt(plaintext);
            assertNotNull(encrypted);
            assertFalse(encrypted.contains("李"));
            assertFalse(encrypted.contains("四"));
            assertFalse(encrypted.contains("五"));
        }

        @Test
        @DisplayName("null输入返回null")
        void nullInput_returnsNull() {
            assertNull(piiEncryptionService.encrypt(null));
            assertNull(piiEncryptionService.decrypt(null));
        }

        @Test
        @DisplayName("每次加密产生不同密文（随机IV）")
        void eachEncryption_producesDifferentCiphertext() {
            String plaintext = "测试数据";
            String encrypted1 = piiEncryptionService.encrypt(plaintext);
            String encrypted2 = piiEncryptionService.encrypt(plaintext);
            assertNotEquals(encrypted1, encrypted2);
            // 但两者都能解密回相同明文
            assertEquals(plaintext, piiEncryptionService.decrypt(encrypted1));
            assertEquals(plaintext, piiEncryptionService.decrypt(encrypted2));
        }

        @Test
        @DisplayName("展示值脱敏: maskName 输出不含完整姓名")
        void maskName_outputNotContainFullName() {
            String masked = piiEncryptionService.maskName("张三丰");
            assertEquals("张**", masked);
            assertFalse(masked.contains("三"));
            assertFalse(masked.contains("丰"));
        }

        @Test
        @DisplayName("身份证号脱敏: 前3后4，中间星号")
        void maskIdNumber_correctFormat() {
            String masked = piiEncryptionService.maskIdNumber("110101199001011234");
            assertEquals("110***********1234", masked);
        }

        @Test
        @DisplayName("T2.8: 手机号脱敏: 前3后4，中间星号")
        void maskPhone_correctFormat() {
            String masked = piiEncryptionService.maskPhone("13800138000");
            assertEquals("138****8000", masked);
        }

        @Test
        @DisplayName("T2.8: 报名手机号加密后库中无明文")
        void signUpPhone_encrypted_notPlaintext() {
            String phone = "13800138000";
            String encrypted = piiEncryptionService.encrypt(phone);
            assertNotNull(encrypted);
            assertNotEquals(phone, encrypted);
            // 确定性断言: Base64 解码后的密文字节不含明文 UTF-8 字节序列。
            // 旧断言对 Base64 字符串做 contains 判断存在概率性 flaky
            // (随机 IV/密文的 Base64 编码可能偶然包含 "138"/"8000" 子串)
            byte[] raw = java.util.Base64.getDecoder().decode(encrypted);
            String rawAsLatin1 = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
            assertFalse(rawAsLatin1.contains(phone));
        }
    }

    @Nested
    @DisplayName("密钥未配置（开发环境降级）")
    class NoKeyTests {

        @Test
        @DisplayName("生产环境密钥未配置时抛出IllegalStateException")
        void prodNoKey_throwsException() {
            assertThrows(IllegalStateException.class,
                    () -> new PiiEncryptionService("", "prod"));
        }

        @Test
        @DisplayName("密钥未配置时encrypt返回原值（开发环境降级）")
        void noKey_encryptReturnsPlaintext() {
            PiiEncryptionService noKeyService = new PiiEncryptionService("", "dev");
            String plaintext = "张三";
            String result = noKeyService.encrypt(plaintext);
            assertEquals(plaintext, result);
        }

        @Test
        @DisplayName("密钥未配置时decrypt返回原值（开发环境降级）")
        void noKey_decryptReturnsInput() {
            PiiEncryptionService noKeyService = new PiiEncryptionService("", "dev");
            String input = "some-data";
            String result = noKeyService.decrypt(input);
            assertEquals(input, result);
        }
    }

    @Test
    void maskingAndEncryptedDetectionHandleBoundariesAndMalformedValues() {
        assertNull(piiEncryptionService.maskName(null));
        assertNull(piiEncryptionService.maskName(""));
        assertEquals("Z", piiEncryptionService.maskName("Z"));
        assertNull(piiEncryptionService.maskIdNumber(null));
        assertNull(piiEncryptionService.maskIdNumber("123456"));
        assertNull(piiEncryptionService.maskPhone(null));
        assertNull(piiEncryptionService.maskPhone("123456"));

        String encrypted = piiEncryptionService.encrypt("boundary");
        assertTrue(piiEncryptionService.isEncrypted(encrypted));
        assertFalse(piiEncryptionService.isEncrypted(null));
        assertFalse(piiEncryptionService.isEncrypted(""));
        assertFalse(piiEncryptionService.isEncrypted("not-base64"));
        assertFalse(piiEncryptionService.isEncrypted(java.util.Base64.getEncoder().encodeToString(new byte[28])));
        assertNull(piiEncryptionService.decrypt("not-base64"));
        assertNull(piiEncryptionService.decrypt(java.util.Base64.getEncoder().encodeToString(new byte[11])));
    }
}
