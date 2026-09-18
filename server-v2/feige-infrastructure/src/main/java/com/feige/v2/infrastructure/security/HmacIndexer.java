package com.feige.v2.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA256 索引器：学号、手机号这类"只能精确匹配、不得模糊查询、不得可逆"的字段用它的摘要列建索引。
 *
 * <p>索引值与密文分开存放：摘要用于查找，密文用于读取，两者都由各自的密钥保护；
 * 轮换 HMAC 密钥时必须整表重算（见 CONFIGURATION.md 轮换章节）。
 */
public final class HmacIndexer {

    private final SecretKeySpec key;

    public HmacIndexer(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length < 32) {
            throw new IllegalArgumentException("HMAC 密钥长度不得小于 32 字节");
        }
        this.key = new SecretKeySpec(keyBytes, "HmacSHA256");
    }

    public static HmacIndexer fromBase64(String base64Key) {
        return new HmacIndexer(Base64.getDecoder().decode(base64Key));
    }

    public String index(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("索引值不能为空");
        }
        return index(value.getBytes(StandardCharsets.UTF_8));
    }

    /** 归一化后再索引：手机号去掉空格、国家码前缀和 + 后统一为 11 位数字。 */
    public String indexNormalizedPhone(String phone) {
        if (phone == null) {
            throw new IllegalArgumentException("手机号不能为空");
        }
        String digits = phone.replaceAll("[\\s+-]", "");
        if (digits.startsWith("86") && digits.length() == 13) {
            digits = digits.substring(2);
        }
        if (!digits.matches("1\\d{10}")) {
            throw new IllegalArgumentException("手机号格式非法");
        }
        return index(digits);
    }

    public String index(byte[] value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(value));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC 索引失败", ex);
        }
    }

    /** 定长比较，避免通过响应时间探测索引前缀。 */
    public boolean matches(String value, String storedIndex) {
        if (value == null || storedIndex == null) {
            return false;
        }
        byte[] actual = index(value).getBytes(StandardCharsets.UTF_8);
        byte[] expected = storedIndex.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(actual, expected);
    }
}
