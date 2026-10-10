package com.feige.v2.kernel.text;

/**
 * 手机号脱敏的唯一规则源：11 位保留前 3 后 4（138****5678），其余长度保留前 3 后 2，
 * 过短号码遮无可遮时全掩码（露出大半比全遮更不诚实）。
 *
 * <p>联系方式明文只在服务端内存中转（字段级密文解出后立即消费），任何响应/日志/错误
 * 信息里只允许出现本类的产出。
 */
public final class PhoneMask {

    private PhoneMask() {
    }

    /** 脱敏结果；{@code null}/空串进、{@code null} 出，调用方按"未绑定"呈现，不得伪造号码。 */
    public static String mask(String plain) {
        if (plain == null || plain.isEmpty()) {
            return null;
        }
        int length = plain.length();
        if (length == 11) {
            return plain.substring(0, 3) + "****" + plain.substring(7);
        }
        if (length >= 6) {
            return plain.substring(0, 3) + "****" + plain.substring(length - 2);
        }
        return "***";
    }
}
