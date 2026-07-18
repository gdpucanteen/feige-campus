package com.feige.common.utils;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 密码工具类 — 消除 AuthController 与 AdminController 中的重复逻辑
 *
 * 方法:
 * - isBcryptHash: 判断密码是否已经是BCrypt哈希格式
 * - isMd5Hash: 判断密码是否为MD5格式（32位十六进制）
 * - md5Hex: 计算字符串的MD5哈希
 *
 * M14修复: MD5兼容代码设置迁移截止期
 * MD5仅用于旧密码渐进式迁移验证，迁移完成后应移除本方法。
 * 迁移截止期: 2025-12-31 — 届时所有MD5密码应已迁移为BCrypt。
 */
public final class PasswordUtils {

    private PasswordUtils() {}

    /**
     * 检查密码是否已经是BCrypt哈希格式
     */
    public static boolean isBcryptHash(String password) {
        return password != null
                && password.length() == 60
                && (password.startsWith("$2a$")
                    || password.startsWith("$2b$")
                    || password.startsWith("$2y$"));
    }

    /**
     * 检查密码是否为MD5格式（32位十六进制）
     */
    public static boolean isMd5Hash(String password) {
        return password != null
                && password.length() == 32
                && password.matches("^[0-9a-fA-F]{32}$");
    }

    /**
     * 计算字符串的MD5哈希（用于旧密码验证）
     * M14修复: 标记为Deprecated，迁移截止期后移除
     * @deprecated 仅用于旧密码渐进式迁移，2025-12-31后移除
     */
    @Deprecated(since = "2024-01-01", forRemoval = true)
    @SuppressWarnings("java:S4790") // MD5仅用于旧密码渐进式迁移验证，非新密码存储，2025-12-31后移除
    public static String md5Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "MD5计算失败");
        }
    }
}
