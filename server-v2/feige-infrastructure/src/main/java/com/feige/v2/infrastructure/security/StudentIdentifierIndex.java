package com.feige.v2.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 学号/证件号这类敏感标识的"摘要 + 索引"实现，满足 {@code identity.port.HmacIndexer}。
 *
 * <p>两个输出刻意使用不同体系，轮换其一不会影响另一个：
 * <ul>
 *   <li>{@link #digest(String)}：无密钥 SHA-256，与密文列配对，用来校验"加密内容有没有被换过"；
 *       它是确定性的，所以也可以做导入逐行 checksum。</li>
 *   <li>{@link #index(String)}：带密钥 HMAC-SHA256，用来做等值查询（"这个学号是否已被占用"）。
 *       学号取值空间小，HMAC 可被离线字典攻击还原，因此它只能判同，
 *       不得当成脱敏结果展示、不得进事件负载、不得写进日志。</li>
 * </ul>
 *
 * <p>与 {@link HmacIndexer}（纯密码学原语封装）分开：那个类不关心业务归一化，
 * 这里负责把"前后空格 + 全角字母数字 + 大小写"归一，避免同一学号产生两个索引值。
 */
public final class StudentIdentifierIndex implements com.feige.v2.identity.port.HmacIndexer {

    private final HmacIndexer keyed;

    public StudentIdentifierIndex(byte[] indexKey) {
        this.keyed = new HmacIndexer(indexKey);
    }

    @Override
    public String digest(String plaintext) {
        String normalized = normalize(plaintext);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("摘要计算不可用", ex);
        }
    }

    @Override
    public String index(String plaintext) {
        return keyed.index(normalize(plaintext));
    }

    /** 定长比较：索引查询走 SQL 等值，这里只用于导入校验与测试断言。 */
    public boolean matches(String plaintext, String storedIndex) {
        if (storedIndex == null) {
            return false;
        }
        byte[] actual = index(plaintext).getBytes(StandardCharsets.UTF_8);
        byte[] expected = storedIndex.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(actual, expected);
    }

    private static String normalize(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("敏感标识不得为空");
        }
        String trimmed = plaintext.trim();
        StringBuilder builder = new StringBuilder(trimmed.length());
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            // 全角 ASCII（U+FF01..U+FF5E）转半角：手工录入的学号里混入全角字符是常态。
            if (c >= '！' && c <= '～') {
                c = (char) (c - 0xFEE0);
            }
            if (c >= 'A' && c <= 'Z') {
                c = (char) (c + 32);
            }
            builder.append(c);
        }
        return builder.toString();
    }
}
