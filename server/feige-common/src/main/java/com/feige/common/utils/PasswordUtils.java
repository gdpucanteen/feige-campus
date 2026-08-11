package com.feige.common.utils;

/**
 * 密码工具类 — 消除 AuthController 与 AdminController 中的重复逻辑
 *
 * INFRA-029修复 / COMPAT-001: MD5迁移截止期(2025-12-31)已过，移除所有MD5相关方法。
 * 所有用户密码应已通过渐进式迁移转为BCrypt格式。
 * 如仍有MD5密码残留，需通过数据库脚本手动迁移或要求用户重置密码。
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
}
