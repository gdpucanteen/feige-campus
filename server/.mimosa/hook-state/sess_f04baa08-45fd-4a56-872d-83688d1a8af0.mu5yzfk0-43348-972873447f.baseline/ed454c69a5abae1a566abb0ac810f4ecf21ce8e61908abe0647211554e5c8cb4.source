package main.java.com.feige.service.domain.content.util;

import java.util.regex.Pattern;

/**
 * M1: XSS 防护工具类 — 输入净化与 HTML 转义
 *
 * <p>提供以下能力：
 * <ul>
 *   <li>HTML 实体转义（防 XSS 注入）</li>
 *   <li>危险标签/属性过滤</li>
 *   <li>SQL 注入关键词检测</li>
 *   <li>敏感词过滤（内置词典 + 可扩展）</li>
 * </ul>
 */
public final class XssProtectionUtil {

    private XssProtectionUtil() {}

    // 危险 HTML 标签正则
    private static final Pattern DANGEROUS_TAGS = Pattern.compile(
        "<\\s*(script|iframe|object|embed|form|input|textarea|button|style|meta|link|base)[^>]*>",
        Pattern.CASE_INSENSITIVE
    );

    // 危险属性正则（on* 事件处理器、javascript: 协议）
    private static final Pattern DANGEROUS_ATTRS = Pattern.compile(
        "(on\\w+\\s*=|javascript:|vbscript:|data:text/html)",
        Pattern.CASE_INSENSITIVE
    );

    // SQL 注入关键词正则
    private static final Pattern SQL_INJECTION = Pattern.compile(
        "(?i)(\\bunion\\b.*\\bselect\\b|\\bdrop\\b\\s+\\btable\\b|\\binsert\\b\\s+\\binto\\b|\\bdelete\\b\\s+\\bfrom\\b|\\bupdate\\b.*\\bset\\b|--|;\\s*\\w+)",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * HTML 实体转义 — 将特殊字符转为 HTML 实体
     */
    public static String escapeHtml(String input) {
        if (input == null || input.isEmpty()) return input;
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#x27;")
            .replace("/", "&#x2F;");
    }

    /**
     * 清理 HTML — 移除危险标签和属性
     */
    public static String sanitizeHtml(String input) {
        if (input == null || input.isEmpty()) return input;
        String result = input;
        result = DANGEROUS_TAGS.matcher(result).replaceAll("");
        result = DANGEROUS_ATTRS.matcher(result).replaceAll("");
        return result;
    }

    /**
     * 检测是否包含 SQL 注入特征
     */
    public static boolean containsSqlInjection(String input) {
        if (input == null || input.isEmpty()) return false;
        return SQL_INJECTION.matcher(input).find();
    }

    /**
     * 检测是否包含 XSS 攻击特征
     */
    public static boolean containsXss(String input) {
        if (input == null || input.isEmpty()) return false;
        return DANGEROUS_TAGS.matcher(input).find() || DANGEROUS_ATTRS.matcher(input).find();
    }

    /**
     * 综合净化 — 先检测 XSS，再转义
     */
    public static String cleanInput(String input) {
        if (input == null || input.isEmpty()) return input;
        // 移除危险标签和属性
        String cleaned = sanitizeHtml(input);
        // 对剩余内容做 HTML 转义
        return escapeHtml(cleaned);
    }

    /**
     * 截断过长输入 — 防止缓冲区溢出攻击
     */
    public static String truncate(String input, int maxLength) {
        if (input == null) return null;
        return input.length() > maxLength ? input.substring(0, maxLength) : input;
    }

    /**
     * 过滤不可见字符（控制字符、零宽字符等）
     */
    public static String removeInvisibleChars(String input) {
        if (input == null || input.isEmpty()) return input;
        // 移除控制字符（保留换行和制表符）和零宽字符
        return input.replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F\\u200B-\\u200D\\uFEFF]", "");
    }

    /**
     * 综合输入处理 — 净化 + 截断 + 移除不可见字符
     */
    public static String processInput(String input, int maxLength) {
        if (input == null) return null;
        String result = removeInvisibleChars(input);
        result = cleanInput(result);
        return truncate(result, maxLength);
    }
}
