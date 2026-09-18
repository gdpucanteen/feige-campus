package com.feige.v2.identity.domain;

import java.util.Locale;
import java.util.regex.Pattern;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 学号明文：只在一次提交的调用栈里存活，用于格式校验与散列/HMAC 计算。
 *
 * <p>它不落进 {@link StudentVerification}，也不出现在任何 record 字段、事件或日志里；
 * domain 之外能看到的只有摘要与 HMAC 索引。toString 强制掩码，避免有人图省事把对象拼进日志。
 */
public record StudentNumber(String plaintext) {

    private static final Pattern ALLOWED = Pattern.compile("[0-9A-Za-z][0-9A-Za-z_-]{3,31}");

    public StudentNumber {
        // 裸 if：null 与格式非法都走同一个 VALIDATION_FAILED。写成 requireState 时，
        // 静态分析看不见抛出，会把下面的 toUpperCase/日志路径报成可能的 NPE。
        if (plaintext == null || !ALLOWED.matcher(plaintext).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("学号格式非法（4~32 位字母/数字/_/-，且首字符为字母或数字）");
        }
        plaintext = plaintext.toUpperCase(Locale.ROOT);
    }

    public static StudentNumber of(String plaintext) {
        return new StudentNumber(plaintext == null ? null : plaintext.trim());
    }

    /** 管理端展示用的末四位掩码：审核时足够定位人，截图外流也不足以还原学号。 */
    public String masked() {
        int keep = Math.min(4, plaintext.length());
        return "*".repeat(plaintext.length() - keep) + plaintext.substring(plaintext.length() - keep);
    }

    @Override
    public String toString() {
        return masked();
    }
}
