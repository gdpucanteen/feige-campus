package com.feige.v2.infrastructure.ratelimit;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.UnaryOperator;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 限流桶主体的 HMAC-SHA256 摘要器：把"谁在打这个桶"的原始标识（登录态是 actorId UUID，
 * 匿名是客户端 IP）变成 64 位十六进制，供 {@code rate_limit_bucket.principal_hash} 列与桶 key 使用。
 *
 * <p>为什么必须 HMAC 而不是普通 SHA-256：匿名档位的输入是 IP，无密钥摘要可被离线彩虹表反推，
 * 桶表一旦脱库就成了"哪些 IP 在什么时间活跃"的地图；HMAC 让这条映射只有持钥者能验证。
 * 交付层只认 {@code UnaryOperator<String>}（{@code com.feige.v2.web} 不得依赖本模块类型），
 * 装配层负责把这个类接成过滤器依赖的算子。
 *
 * <p>密钥域分离：与 {@link com.feige.v2.infrastructure.security.HmacIndexer} 复用
 * {@code PHONE_HMAC_SECRET}，但消息侧加了 {@code rate-limit} 前缀做域分隔——同一把密钥服务两种用途时，
 * 任何一侧的摘要值都不能在另一侧的库/日志里被误认成可对撞的索引。
 */
public final class HmacPrincipalHasher implements UnaryOperator<String> {

    private static final byte[] DOMAIN_PREFIX = "rate-limit\0".getBytes(StandardCharsets.UTF_8);

    private final SecretKeySpec key;

    public HmacPrincipalHasher(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length < 32) {
            throw new IllegalArgumentException("限流 HMAC 密钥长度不得小于 32 字节");
        }
        this.key = new SecretKeySpec(keyBytes, "HmacSHA256");
    }

    /** @param rawPrincipal 原始主体标识（actorId UUID 或客户端 IP），不得为空 */
    @Override
    public String apply(String rawPrincipal) {
        Objects.requireNonNull(rawPrincipal, "rawPrincipal");
        if (rawPrincipal.isBlank()) {
            throw new IllegalArgumentException("限流主体标识不能为空");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(DOMAIN_PREFIX);
            mac.update(rawPrincipal.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal());
        } catch (Exception ex) {
            throw new IllegalStateException("限流主体摘要失败", ex);
        }
    }
}
