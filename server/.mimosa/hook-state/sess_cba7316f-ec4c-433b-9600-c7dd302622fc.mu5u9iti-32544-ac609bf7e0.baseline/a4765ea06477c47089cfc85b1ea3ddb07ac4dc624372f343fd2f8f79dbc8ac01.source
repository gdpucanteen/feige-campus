package com.feige.service;

import com.feige.service.config.SchoolEncryptConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SchoolEncryptConfig：init/encrypt/decrypt/decryptLegacyEcb/isEncryptionEnabled 全分支
 */
class SchoolEncryptConfigCoverageTest {

    private SchoolEncryptConfig config;

    @BeforeEach
    void setUp() {
        config = new SchoolEncryptConfig();
    }

    private void initWith(String key) {
        ReflectionTestUtils.setField(config, "aesKey", key);
        config.init();
    }

    @Test
    void init_keyAbsentAndPresent() {
        initWith("");
        assertFalse(config.isEncryptionEnabled());
        initWith("0123456789abcdef0123456789abcdef"); // 32 字节
        assertTrue(config.isEncryptionEnabled());
        initWith("0123456789abcdef01234567"); // 24 字节
        assertTrue(config.isEncryptionEnabled());
        initWith("short"); // <24 → 16 字节
        assertTrue(config.isEncryptionEnabled());
    }

    @Test
    void encrypt_allBranches() {
        // 未配置密钥 → 原样（全新实例，避免 secretKey 残留）
        SchoolEncryptConfig noKey = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(noKey, "aesKey", "");
        noKey.init();
        assertEquals("plain", noKey.encrypt("plain"));
        // 空文本 → 原样
        initWith("0123456789abcdef0123456789abcdef");
        assertEquals("", config.encrypt(""));
        // 已是 ENC: 前缀 → 原样
        assertEquals("ENC:xxx", config.encrypt("ENC:xxx"));
        // 正常加密
        String enc = config.encrypt("appSecret123");
        assertTrue(enc.startsWith("ENC:"));
        // 解密回原文
        assertEquals("appSecret123", config.decrypt(enc));
    }

    @Test
    void decrypt_allBranches() {
        initWith("");
        assertEquals("cipher", config.decrypt("cipher"));
        initWith("0123456789abcdef0123456789abcdef");
        // 非 ENC 前缀 → 原样
        assertEquals("plain-data", config.decrypt("plain-data"));
        // 非法 base64 → 原样
        assertEquals("ENC:!!!not-base64!!!", config.decrypt("ENC:!!!not-base64!!!"));
        // 太短数据 → 原样
        assertEquals("ENC:AA==", config.decrypt("ENC:AA=="));
        // 正常解密已覆盖（encrypt_allBranches）
    }

    @Test
    void decryptLegacyEcb_successAndFailure() {
        initWith("0123456789abcdef0123456789abcdef");
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "AES"));
            byte[] enc = cipher.doFinal("legacy-data".getBytes(StandardCharsets.UTF_8));
            String b64 = Base64.getEncoder().encodeToString(enc);
            // 反射调用私有 decryptLegacyEcb：成功路径
            String ok = (String) ReflectionTestUtils.invokeMethod(config, "decryptLegacyEcb", b64);
            assertEquals("legacy-data", ok);
            // 失败路径：非法 base64 → null
            String fail = (String) ReflectionTestUtils.invokeMethod(config, "decryptLegacyEcb", "!!!bad!!!");
            assertNull(fail);
        } catch (Exception e) {
            fail("不应抛异常: " + e.getMessage());
        }
    }

    @Test
    void decrypt_legacyFallbackOnCbcFailure() {
        initWith("0123456789abcdef0123456789abcdef");
        // 用不同密钥加密的 CBC 数据 → CBC 解密抛异常 → legacy 也失败 → 原样返回
        String foreign = encryptWith("abcdefghijklmnopqrstuvwxyz123456", "some secret");
        String result = config.decrypt(foreign);
        assertNotNull(result);
    }

    private String encryptWith(String key, String plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            byte[] iv = new byte[16];
            new java.security.SecureRandom().nextBytes(iv);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"),
                    new javax.crypto.spec.IvParameterSpec(iv));
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[16 + ct.length];
            System.arraycopy(iv, 0, combined, 0, 16);
            System.arraycopy(ct, 0, combined, 16, ct.length);
            return "ENC:" + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
