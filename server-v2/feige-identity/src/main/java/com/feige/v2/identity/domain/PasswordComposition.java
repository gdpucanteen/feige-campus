package com.feige.v2.identity.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 口令组成策略（V88 的四个 {@code password_require_*} 开关的可执行形态）。
 *
 * <p>为什么单独成一个值对象：这四个开关原先只落库、只回显，口令校验里从来没有读者，
 * 于是管理端点开"必须含大写"也不会拦下任何口令——"设置存了但没生效"最典型的一种。
 * 现在把开关解析成这个对象，由 {@code PasswordAcceptance} 逐条执行；缺省值与
 * {@link SecurityPolicyDefaults#defaults()} 的种子完全一致（大小写+数字，特殊字符关闭）。
 *
 * <p>基线不变量：无论开关怎么配，口令至少含一个字母（纯数字/纯符号口令一律拒绝）。
 * 这是比对"必须同时含字母和数字"更宽松、但对"12345678"更严格的下限，属于安全底线，
 * 不交给后台开关决定。
 */
public record PasswordComposition(boolean requireUppercase,
                                  boolean requireLowercase,
                                  boolean requireDigit,
                                  boolean requireSpecialChar) {

    /** 与 security_policy 种子一致：大写、小写、数字必含，特殊字符默认不强制。 */
    public static final PasswordComposition DEFAULTS = new PasswordComposition(true, true, true, false);

    /**
     * 逐条找出当前口令缺失的成分，返回可读中文标签（空列表 = 全部满足）。
     * 只做判定、不抛异常：调用方决定如何映射错误码与文案。
     */
    public List<String> missingIn(String raw) {
        List<String> missing = new ArrayList<>(4);
        if (raw == null || raw.isBlank()) {
            missing.add("字母");
            return missing;
        }
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;
        boolean hasSpecial = false;
        for (int index = 0; index < raw.length(); index++) {
            char ch = raw.charAt(index);
            if (Character.isUpperCase(ch)) {
                hasUpper = true;
            } else if (Character.isLowerCase(ch)) {
                hasLower = true;
            } else if (Character.isDigit(ch)) {
                hasDigit = true;
            } else if (!Character.isWhitespace(ch)) {
                hasSpecial = true;
            }
        }
        boolean hasLetter = hasUpper || hasLower;
        if (!hasLetter) {
            // 基线：至少一个字母。四个开关全关也不能退化成纯数字口令。
            missing.add("字母");
        }
        if (requireUppercase && !hasUpper) {
            missing.add("大写字母");
        }
        if (requireLowercase && !hasLower) {
            missing.add("小写字母");
        }
        if (requireDigit && !hasDigit) {
            missing.add("数字");
        }
        if (requireSpecialChar && !hasSpecial) {
            missing.add("特殊字符");
        }
        return missing;
    }
}
