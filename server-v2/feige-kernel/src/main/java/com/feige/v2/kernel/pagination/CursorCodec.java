package com.feige.v2.kernel.pagination;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 带签名与过期时间的游标编解码。
 *
 * <p>客户端只能原样回传游标，不得自行构造排序字段：签名不匹配、格式非法或已过期一律拒绝，
 * 防止通过伪造 cursor 绕过排序、翻页越界或读取被策略隐藏的记录。
 */
public final class CursorCodec {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String SEPARATOR = ".";
    private static final int MAX_PAYLOAD_LENGTH = 512;

    private final byte[] secret;
    private final Duration ttl;

    public CursorCodec(byte[] secret, Duration ttl) {
        Objects.requireNonNull(secret, "secret");
        Objects.requireNonNull(ttl, "ttl");
        if (secret.length < 16) {
            throw new IllegalArgumentException("游标签名密钥长度不得小于 16 字节");
        }
        this.secret = secret.clone();
        this.ttl = ttl;
    }

    /**
     * @param payload  排序键序列化结果（不含用户可控的任意 SQL 片段）
     * @param issuedAt 签发时间，由 {@code TimeProvider} 提供
     */
    public String encode(String payload, Instant issuedAt) {
        Objects.requireNonNull(payload, "payload");
        if (payload.isBlank() || payload.length() > MAX_PAYLOAD_LENGTH) {
            throw new IllegalArgumentException("游标负载长度非法: " + payload.length());
        }
        long expiresAtEpochSecond = issuedAt.plus(ttl).getEpochSecond();
        String body = Base64.getUrlEncoder().withoutPadding()
                .encodeToString((expiresAtEpochSecond + SEPARATOR + payload).getBytes(StandardCharsets.UTF_8));
        return body + SEPARATOR + sign(body);
    }

    /** @return 游标负载 @throws IllegalArgumentException 签名错误、格式非法或游标过期 */
    public String decode(String cursor, Instant now) {
        Objects.requireNonNull(cursor, "cursor");
        int split = cursor.lastIndexOf(SEPARATOR);
        if (split <= 0 || split == cursor.length() - 1) {
            throw new IllegalArgumentException("游标格式非法");
        }
        String body = cursor.substring(0, split);
        String signature = cursor.substring(split + 1);
        if (!constantTimeEquals(sign(body), signature)) {
            throw new IllegalArgumentException("游标签名校验失败");
        }
        String decoded;
        try {
            decoded = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("游标编码非法", ex);
        }
        int separator = decoded.indexOf(SEPARATOR);
        if (separator <= 0) {
            throw new IllegalArgumentException("游标负载非法");
        }
        long expiresAtEpochSecond;
        try {
            expiresAtEpochSecond = Long.parseLong(decoded.substring(0, separator));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("游标过期时间非法", ex);
        }
        if (now.getEpochSecond() >= expiresAtEpochSecond) {
            throw new IllegalStateException("游标已过期，请从第一页重新加载");
        }
        String payload = decoded.substring(separator + 1);
        if (payload.isBlank() || payload.length() > MAX_PAYLOAD_LENGTH) {
            throw new IllegalArgumentException("游标负载非法");
        }
        return payload;
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("游标签名失败", ex);
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = actual.getBytes(StandardCharsets.UTF_8);
        if (a.length != b.length) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= a[i] ^ b[i];
        }
        return diff == 0;
    }
}
