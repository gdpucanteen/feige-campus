package com.feige.v2.bootstrap.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * V2 密钥与令牌参数的启动期校验（主执行文档 §13：密钥只能由 Secret/KMS 注入，禁止进镜像、日志与 Git）。
 *
 * <p>为什么必须在启动期炸掉而不是首次使用时炸：适配器构造器（{@code JwtTokenAdapter}、
 * {@code AesGcmCipher}、{@code HmacIndexer}）各自也会拒绝弱参数，但那要等到第一个登录请求才触发——
 * 生产上表现为"部署成功、健康检查绿、一放量就 500"。启动期校验把故障压回发布窗口之前。
 *
 * <p>{@link #toString()} 不打印任何密钥内容，只打印长度：日志采集链路通常比应用更宽松，
 * 一旦密钥进了 INFO 级日志就等于进了第三方系统。
 *
 * @param jwt   access 令牌 HMAC 密钥，≥32 字节
 * @param jwt  refresh 令牌摘要用的域分离密钥，≥32 字节；与 access 不同，避免一把密钥签两种用途
 * @param jwt            令牌签发方
 * @param jwt         access 有效期，必须 >0 且 ≤15 分钟
 * @param jwt        refresh 有效期，必须 > jwt.accessTtl()
 * @param crypto      字段加密密钥，base64 解出来必须正好 32 字节（AES-256）
 * @param crypto   手机号/学号 HMAC 索引密钥，base64 解出来 ≥32 字节
 */
@ConfigurationProperties(prefix = "feige.v2.security")
public record V2Secrets(Jwt jwt, Crypto crypto) {

    /** 绑定 {@code feige.v2.security.jwt.*}。 */
    public record Jwt(String accessSecret, String refreshSecret, String issuer, Duration accessTtl,
                      Duration refreshTtl) {
    }

    /** 绑定 {@code feige.v2.security.crypto.*}。 */
    public record Crypto(String schoolEncryptKey, String phoneHmacKey) {
    }

    private static final int MIN_SECRET_BYTES = 32;
    private static final int AES_KEY_BYTES = 32;
    private static final Duration MAX_ACCESS_TTL = Duration.ofMinutes(15);

    public V2Secrets {
        requireBytes("JWT_ACCESS_SECRET", jwt.accessSecret(), MIN_SECRET_BYTES, false, false);
        requireBytes("JWT_REFRESH_SECRET", jwt.refreshSecret(), MIN_SECRET_BYTES, false, false);
        // 必须用 Arrays.equals：byte[] 的 equals 是身份比较，两个不同实例永远不相等，
        // 用它做"两把密钥是否相同"的守卫会静默恒假。
        if (java.util.Arrays.equals(utf8(jwt.accessSecret()), utf8(jwt.refreshSecret()))) {
            throw invalid("JWT_ACCESS_SECRET 与 JWT_REFRESH_SECRET 不得相同：一把密钥同时签 access 与派生 refresh 摘要，会让两种用途互相泄漏");
        }
        if (jwt.issuer() == null || jwt.issuer().isBlank()) {
            throw invalid("feige.v2.security.jwt.issuer 必填，令牌缺少签发方就无法拒绝跨环境重放");
        }
        requireTtl(jwt.accessTtl(), "access-ttl");
        if (jwt.accessTtl().compareTo(MAX_ACCESS_TTL) > 0) {
            throw invalid("access 令牌有效期不得超过 " + MAX_ACCESS_TTL + "，实际 " + jwt.accessTtl());
        }
        if (jwt.refreshTtl() == null || jwt.refreshTtl().isZero() || jwt.refreshTtl().isNegative()) {
            throw invalid("refresh-ttl 必须为正，实际 " + jwt.refreshTtl());
        }
        if (jwt.refreshTtl().compareTo(jwt.accessTtl()) <= 0) {
            throw invalid("refresh-ttl 必须长于 access-ttl，否则刷新窗口为负");
        }
        requireBytes("SCHOOL_ENCRYPT_AES_KEY", crypto.schoolEncryptKey(), AES_KEY_BYTES, true, true);
        requireBytes("PHONE_HMAC_SECRET", crypto.phoneHmacKey(), MIN_SECRET_BYTES, true, false);
    }

    /** AES 密钥按 base64 解码后的原始 32 字节使用，不是按字符串字节。 */
    public byte[] aesKey() {
        return decode(crypto.schoolEncryptKey(), "SCHOOL_ENCRYPT_AES_KEY");
    }

    public byte[] phoneHmacKey() {
        return decode(crypto.phoneHmacKey(), "PHONE_HMAC_SECRET");
    }

    public byte[] jwtAccessKey() {
        return utf8(jwt.accessSecret());
    }

    /** 令牌签发方；去掉首尾空白，避免多环境配置里的换行把 issuer 变成两个不同值。 */
    public String issuer() {
        return jwt.issuer().trim();
    }

    public Duration accessTtl() {
        return jwt.accessTtl();
    }

    public Duration refreshTtl() {
        return jwt.refreshTtl();
    }

    public byte[] jwtRefreshKey() {
        return utf8(jwt.refreshSecret());
    }

    private static void requireBytes(String name, String value, int requiredBytes, boolean base64, boolean exact) {
        if (value == null || value.isBlank()) {
            throw invalid(name + " 未配置：V2 不允许以空密钥启动（开发环境也必须显式注入）");
        }
        int length = base64 ? decode(value, name).length : utf8(value).length;
        if (exact && requiredBytes != length) {
            throw invalid(name + " base64 解码后必须正好 " + requiredBytes + " 字节，实际 " + length);
        }
        if (!exact && length < requiredBytes) {
            throw invalid(name + " 至少 " + requiredBytes + " 字节，实际 " + length);
        }
    }

    private static void requireTtl(Duration ttl, String label) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw invalid(label + " 必须为正，实际 " + ttl);
        }
    }

    private static byte[] decode(String base64, String name) {
        try {
            return Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException ex) {
            throw invalid(name + " 不是合法 base64");
        }
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static IllegalStateException invalid(String message) {
        return new IllegalStateException("V2 启动配置不合规：" + message);
    }

    @Override
    public String toString() {
        return "V2Secrets{accessKeyBytes=" + safeLength(jwt.accessSecret())
                + ", refreshKeyBytes=" + safeLength(jwt.refreshSecret())
                + ", jwt.issuer()=" + jwt.issuer() + ", jwt.accessTtl()=" + jwt.accessTtl() + ", jwt.refreshTtl()=" + jwt.refreshTtl()
                + ", aesKeyBytes=" + safeBase64Length(crypto.schoolEncryptKey())
                + ", hmacKeyBytes=" + safeBase64Length(crypto.phoneHmacKey()) + '}';
    }

    private static int safeLength(String value) {
        return value == null ? 0 : utf8(value).length;
    }

    private static int safeBase64Length(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return decode(value, "probe").length;
        } catch (RuntimeException ex) {
            return -1;
        }
    }
}
