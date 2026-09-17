package com.feige.service;

import com.feige.service.domain.user.service.PiiEncryptionService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PiiEncryptionService：构造分支（空密钥/短密钥/长密钥/prod 校验）+ encrypt/decrypt 全分支
 */
class PiiEncryptionServiceCoverageTest {

    @Test
    void constructor_branches() {
        // prod 且无密钥 → 抛异常
        assertThrows(IllegalStateException.class,
                () -> new PiiEncryptionService("", "prod"));
        // 非 prod 且无密钥 → 降级
        PiiEncryptionService dev = new PiiEncryptionService("", "dev");
        assertEquals("hello", dev.encrypt("hello"));
        assertEquals("c1", dev.decrypt("c1"));
        // 短密钥 → 补齐 16 字节
        PiiEncryptionService shortKey = new PiiEncryptionService("short", "dev");
        assertNotNull(shortKey.encrypt("x"));
        // 长密钥 → 截断 32 字节
        PiiEncryptionService longKey = new PiiEncryptionService(
                "0123456789abcdef0123456789abcdef-extra-long", "dev");
        assertNotNull(longKey.encrypt("x"));
        // 正常密钥
        PiiEncryptionService normal = new PiiEncryptionService("0123456789abcdef0123456789abcdef", "prod");
        assertNotNull(normal.encrypt("x"));
    }

    @Test
    void encryptDecrypt_roundTripAndNulls() {
        PiiEncryptionService svc = new PiiEncryptionService("0123456789abcdef0123456789abcdef", "prod");
        assertNull(svc.encrypt(null));
        String cipher = svc.encrypt("张三的真实姓名");
        assertNotEquals("张三的真实姓名", cipher);
        assertEquals("张三的真实姓名", svc.decrypt(cipher));
        assertNull(svc.decrypt(null));
        // 非法 base64 → 解密返回 null
        assertNull(svc.decrypt("###not-base64###"));
        // 长度不足的密文 → null
        assertNull(svc.decrypt("YWJj"));
    }

    @Test
    void maskMethods() {
        PiiEncryptionService svc = new PiiEncryptionService("0123456789abcdef0123456789abcdef", "prod");
        assertNull(svc.maskName(null));
        assertNull(svc.maskName(""));
        assertEquals("张", svc.maskName("张"));
        assertTrue(svc.maskName("张三").endsWith("*"));
        assertNull(svc.maskIdNumber(null));
        assertNull(svc.maskIdNumber("123"));
        assertNotNull(svc.maskIdNumber("440106199001011234"));
        assertNull(svc.maskPhone(null));
        assertNotNull(svc.maskPhone("13800138000"));
        assertFalse(svc.isEncrypted("plain"));
        assertFalse(svc.isEncrypted(""));
        assertFalse(svc.isEncrypted("###"));
        assertTrue(svc.isEncrypted(svc.encrypt("secret-value")));
    }
}
