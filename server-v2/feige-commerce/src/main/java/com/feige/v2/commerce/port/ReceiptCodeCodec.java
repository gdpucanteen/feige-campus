package com.feige.v2.commerce.port;

/**
 * 收货码编解码端口：明文的生成与 constant-time 哈希比对都收敛到实现里，
 * 领域与应用层只拿"四位码"与"是否匹配"的结论，不接触摘要算法细节。
 * 实现必须使用口令哈希（BCrypt/PBKDF2/argon2 家族），不得用裸 SHA 摘要存四位码。
 */
public interface ReceiptCodeCodec {

    /** 生成四位 ASCII 数字码（1000–9999，避免前导零在 UI 输入框被吃掉）。 */
    String generate();

    /** 摘要（BCrypt 自带盐，每次不同）。 */
    String hash(String plainCode);

    /** constant-time 比对；任何格式异常都返回 false 而不是抛异常。 */
    boolean matches(String plainCode, String hash);

    /** 四位 ASCII 数字校验：拒绝空格、中文数字、负数、小数、超长输入。 */
    static boolean isWellFormed(String code) {
        if (code == null || code.length() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /** 参数版本标记（落库 salt_version，哈希算法/强度升级时可区分旧行）。 */
    String saltVersion();
}
