package com.feige.service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import jakarta.annotation.PostConstruct;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * School表敏感字段(AppSecret)加密配置
 * <p>
 * #179修复: 微信AppSecret不再明文存储在School表，使用AES加密。
 * 加密密钥从环境变量 SCHOOL_ENCRYPT_AES_KEY 注入。
 * <p>
 * 加密方案: AES-256-CBC（审查修复: 从 ECB 改为 CBC + 随机 IV）
 * - 加密: 生成随机 IV(16字节)，加密后 Base64(IV + cipherText)，加 ENC: 前缀
 * - 解密: 去除 ENC: 前缀，Base64 解码，前16字节为 IV，剩余为 cipherText
 * - CBC 模式下相同明文 + 不同 IV → 不同密文，防御模式分析攻击
 * <p>
 * 兼容性修复: 使用 JDK 标准 Cipher 替代 Hutool AES，避免 Hutool 5.8.x
 * encrypt(byte[], byte[]) 方法签名不兼容问题。
 */
@Configuration
public class SchoolEncryptConfig {

    @Value("${school.encrypt.aes-key:}")
    private String aesKey;

    private SecretKeySpec secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/CBC/PKCS5Padding";

    @PostConstruct
    public void init() {
        if (StringUtils.hasText(aesKey)) {
            byte[] keyBytes = padKey(aesKey);
            this.secretKey = new SecretKeySpec(keyBytes, ALGORITHM);
        }
    }

    /**
     * 加密明文
     * @param plainText 明文
     * @return ENC:Base64(IV + cipherText)，如未配置密钥则返回原文（降级）
     */
    public String encrypt(String plainText) {
        if (secretKey == null || !StringUtils.hasText(plainText)) {
            return plainText;
        }
        // 如果已经是密文（以ENC:开头），不再重复加密
        if (plainText.startsWith("ENC:")) {
            return plainText;
        }
        try {
            // 生成随机 16 字节 IV
            byte[] iv = new byte[16];
            secureRandom.nextBytes(iv);
            // 使用 IV 加密
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new IvParameterSpec(iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            // 将 IV 前置到密文中: IV(16) + cipherText
            byte[] combined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherText, 0, combined, iv.length, cipherText.length);
            return "ENC:" + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new RuntimeException("AES加密失败", e);
        }
    }

    /**
     * 解密密文
     * @param cipherText ENC:Base64(IV + cipherText)
     * @return 明文，如未配置密钥或非密文格式则返回原文
     */
    public String decrypt(String cipherText) {
        if (secretKey == null || !StringUtils.hasText(cipherText)) {
            return cipherText;
        }
        if (!cipherText.startsWith("ENC:")) {
            // 非加密格式，返回原文（兼容历史明文数据）
            return cipherText;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(cipherText.substring(4));
            // 提取前16字节作为 IV
            if (combined.length < 16) {
                // 数据太短，无法包含 IV，可能是旧 ECB 数据
                String legacy = decryptLegacyEcb(cipherText.substring(4));
                return legacy != null ? legacy : cipherText;
            }
            byte[] iv = new byte[16];
            byte[] actualCipherText = new byte[combined.length - 16];
            System.arraycopy(combined, 0, iv, 0, 16);
            System.arraycopy(combined, 16, actualCipherText, 0, actualCipherText.length);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new IvParameterSpec(iv));
            byte[] decrypted = cipher.doFinal(actualCipherText);
            String result = new String(decrypted, StandardCharsets.UTF_8);
            // 如果解密结果包含不可见控制字符，可能是误判旧 ECB 数据
            if (result.contains("\u0000") || result.contains("\uFFFD")) {
                String legacy = decryptLegacyEcb(cipherText.substring(4));
                return legacy != null ? legacy : cipherText;
            }
            return result;
        } catch (Exception e) {
            // CBC 解密失败，尝试旧 ECB 方式（兼容历史数据）
            String legacy = decryptLegacyEcb(cipherText.substring(4));
            return legacy != null ? legacy : cipherText;
        }
    }

    /**
     * 兼容旧 ECB 模式解密（历史数据迁移用）
     * @return 解密后的明文，失败时返回 null（由调用方决定降级策略）
     */
    private String decryptLegacyEcb(String base64CipherText) {
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey);
            byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(base64CipherText));
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // 旧 ECB 解密也失败，返回 null 让调用方降级
            return null;
        }
    }

    /**
     * 补齐或截断密钥到16/24/32字节
     */
    private byte[] padKey(String key) {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length >= 32) {
            byte[] result = new byte[32];
            System.arraycopy(keyBytes, 0, result, 0, 32);
            return result;
        } else if (keyBytes.length >= 24) {
            byte[] result = new byte[24];
            System.arraycopy(keyBytes, 0, result, 0, 24);
            return result;
        } else {
            byte[] result = new byte[16];
            System.arraycopy(keyBytes, 0, result, 0, Math.min(keyBytes.length, 16));
            return result;
        }
    }

    public boolean isEncryptionEnabled() {
        return secretKey != null;
    }
}
