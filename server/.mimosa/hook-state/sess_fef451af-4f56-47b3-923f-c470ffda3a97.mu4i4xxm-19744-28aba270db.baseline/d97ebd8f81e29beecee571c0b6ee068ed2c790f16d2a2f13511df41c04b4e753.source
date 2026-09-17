package com.feige.service.domain.user.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * T2.5: PII 字段加密/脱敏服务 — AES-GCM。
 *
 * <p>用于身份认证实体（UserSchool.realName / idCardUrl 等）的加密存储与脱敏展示。
 * <p>密钥通过配置中心注入（{@code pii.encryption-key}），不入代码仓库。
 * <p>加密格式：Base64(IV(12B) || ciphertext+tag)
 *
 * <p>铁律：不保留明文存储路径，不写兼容性双读分支。
 */
@Slf4j
@Service
public class PiiEncryptionService {

    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;   // GCM 推荐 12 字节 IV
    private static final int TAG_LENGTH = 128; // GCM tag 位数

    private final SecretKeySpec keySpec;
    private final SecureRandom secureRandom = new SecureRandom();
    private final String activeProfile;

    public PiiEncryptionService(
            @Value("${pii.encryption-key:}") String encryptionKey,
            @Value("${spring.profiles.active:dev}") String activeProfile) {
        this.activeProfile = activeProfile;
        if (!StringUtils.hasText(encryptionKey)) {
            // 生产环境必须配置密钥，否则 PII 明文落库
            if ("prod".equals(activeProfile)) {
                throw new IllegalStateException(
                        "生产环境必须配置 pii.encryption-key，不能为空——PII 字段不允许明文存储");
            }
            log.warn("PII加密密钥未配置(pii.encryption-key)，PII字段将不加密存储——仅限开发环境");
            this.keySpec = null;
            return;
        }
        // AES-128/192/256: 密钥长度16/24/32字节
        byte[] keyBytes = encryptionKey.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 16) {
            // 补齐到16字节
            byte[] padded = new byte[16];
            System.arraycopy(keyBytes, 0, padded, 0, keyBytes.length);
            keyBytes = padded;
        } else if (keyBytes.length > 32) {
            // 截取前32字节
            byte[] trimmed = new byte[32];
            System.arraycopy(keyBytes, 0, trimmed, 0, 32);
            keyBytes = trimmed;
        }
        this.keySpec = new SecretKeySpec(keyBytes, ALGORITHM);
        log.info("PII加密服务初始化成功");
    }

    /**
     * 加密明文。密钥未配置时原样返回（仅限开发环境）。
     *
     * @param plaintext 明文，可为 null
     * @return 密文（Base64编码），null 输入返回 null
     */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        if (keySpec == null) {
            // 开发环境降级：密钥未配置时不加密
            return plaintext;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_LENGTH, iv));

            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            // 拼接 IV + ciphertext
            byte[] combined = new byte[IV_LENGTH + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, IV_LENGTH);
            System.arraycopy(ciphertext, 0, combined, IV_LENGTH, ciphertext.length);

            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            // B4(可观测性审计)修复: 只打长度不打明文/密文内容，补全堆栈便于定位密钥/算法问题
            log.error("PII加密失败: plaintextLen={}", plaintext.length(), e);
            throw new RuntimeException("PII加密失败", e);
        }
    }

    /**
     * 解密密文。密钥未配置时原样返回（仅限开发环境）。
     *
     * @param ciphertext 密文（Base64编码），可为 null
     * @return 明文，null 输入返回 null
     */
    public String decrypt(String ciphertext) {
        if (ciphertext == null) {
            return null;
        }
        if (keySpec == null) {
            // 开发环境降级：密钥未配置时直接返回
            return ciphertext;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(ciphertext);
            if (combined.length < IV_LENGTH) {
                log.warn("PII解密失败: 密文长度不足");
                return null;
            }

            byte[] iv = new byte[IV_LENGTH];
            byte[] encrypted = new byte[combined.length - IV_LENGTH];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH);
            System.arraycopy(combined, IV_LENGTH, encrypted, 0, encrypted.length);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_LENGTH, iv));

            byte[] plaintext = cipher.doFinal(encrypted);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // B4(可观测性审计)修复: 只打长度不打密文内容，补全堆栈便于定位密钥/算法问题
            log.error("PII解密失败: ciphertextLen={}", ciphertext.length(), e);
            return null;
        }
    }

    /**
     * 脱敏姓名：保留首字，其余用 * 替换。
     * 例：张三 → 张*，欧阳修 → 欧**
     *
     * @param name 明文姓名，可为 null
     * @return 脱敏后的姓名
     */
    public String maskName(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (name.length() == 1) {
            return name;
        }
        return name.charAt(0) + "*".repeat(name.length() - 1);
    }

    /**
     * 脱敏身份证号：前3后4，中间用 * 填充。
     * 例：110101199001011234 → 110***********1234
     *
     * @param idNumber 明文身份证号，可为 null
     * @return 脱敏后的身份证号
     */
    public String maskIdNumber(String idNumber) {
        if (idNumber == null || idNumber.length() < 7) {
            return null;
        }
        String prefix = idNumber.substring(0, 3);
        String suffix = idNumber.substring(idNumber.length() - 4);
        return prefix + "*".repeat(idNumber.length() - 7) + suffix;
    }

    /**
     * 脱敏手机号：前3后4，中间用 * 填充。
     * 例：13800138000 → 138****8000
     *
     * @param phone 明文手机号，可为 null
     * @return 脱敏后的手机号
     */
    public String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return null;
        }
        String prefix = phone.substring(0, 3);
        String suffix = phone.substring(phone.length() - 4);
        return prefix + "*".repeat(phone.length() - 7) + suffix;
    }

    /**
     * 判断是否已加密（判断：Base64可解码 + 长度 > IV_LENGTH + GCM tag 16字节）
     * SVC-P01修复: 原仅判断 length > IV_LENGTH 可误判普通 Base64 字符串为已加密。
     * 现增加 GCM tag 长度校验 (decoded.length >= IV_LENGTH + TAG_LENGTH/8 + 1)，
     * 即至少 12(IV) + 16(tag) + 1(密文) = 29 字节才认为是密文。
     */
    public boolean isEncrypted(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(value);
            // SVC-P01: 需至少 IV(12) + GCM tag(16) + 1字节密文 = 29字节
            return decoded.length >= IV_LENGTH + (TAG_LENGTH / 8) + 1;
        } catch (Exception e) {
            return false;
        }
    }
}
