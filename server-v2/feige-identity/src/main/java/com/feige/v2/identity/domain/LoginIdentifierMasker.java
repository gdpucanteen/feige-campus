package com.feige.v2.identity.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 登录标识的展示/审计脱敏（PII 最小化）。
 *
 * <p>背景：{@code login_audit.identifier} 此前原样落库（手机号/邮箱明文），管理端登录日志
 * 又把它原样下发；安全告警正文也带明文登录名。脱敏规则按"可识别到个人"的程度取值：
 * <ul>
 *   <li>手机号（可带 {@code +86}/{@code 0086} 国家码与常见分隔符）：保留前 3 后 4，
 *       中段固定 4 个星号——{@code 138****1234}；</li>
 *   <li>邮箱：本地部分只留首字符，域名保留——{@code a***@example.com}；</li>
 *   <li>其它（学号/昵称型登录名）：没有稳定的 PII 判定规则，保持原样，避免把业务诊断键
 *       一并抹掉；真正的强 PII（手机/邮箱）已在上两条覆盖。</li>
 * </ul>
 *
 * <p>本类只做展示层脱敏，不改变任何按登录名查找的逻辑（查找走 HMAC 索引，明文从不下沉到索引键）。
 * 返回 null/blank 时原样返回，调用方无需额外判空。
 */
public final class LoginIdentifierMasker {

    /** 大陆手机号的常见书写形态：可带国家码（+86/0086/86）与空格/连字符分隔。 */
    private static final Pattern MAINLAND_PHONE =
            Pattern.compile("^(?:(?:\\+|00)?86[\\s-]?)?(1\\d{2})[\\s-]?(\\d{4})[\\s-]?(\\d{4})$");

    private static final Pattern EMAIL =
            Pattern.compile("^([^@\\s])[^@\\s]*@([^@\\s]+\\.[^@\\s]+)$");

    private LoginIdentifierMasker() {
    }

    /** 脱敏一个登录标识；null/空白原样返回，未知形态原样返回（见类注释）。 */
    public static String mask(String identifier) {
        if (identifier == null) {
            return null;
        }
        String value = identifier.trim();
        if (value.isEmpty()) {
            return value;
        }
        var phone = MAINLAND_PHONE.matcher(value);
        if (phone.matches()) {
            return phone.group(1) + "****" + phone.group(3);
        }
        var email = EMAIL.matcher(value);
        if (email.matches()) {
            String domain = email.group(2).toLowerCase(Locale.ROOT);
            return email.group(1) + "***@" + domain;
        }
        return value;
    }
}
