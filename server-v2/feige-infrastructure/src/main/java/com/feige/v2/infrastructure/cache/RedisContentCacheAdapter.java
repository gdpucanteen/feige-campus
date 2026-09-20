package com.feige.v2.infrastructure.cache;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.kernel.id.PublicId;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * {@link ContentCachePort} 的 Redis 实现：值体是<b>已脱敏投影</b>的 JSON，TTL 透传。
 *
 * <p>与拒绝式 {@link UnconfiguredContentCacheAdapter} 的分工由装配层的
 * {@code feige.v2.cache.enabled} 决定：开了就用本类，没开就用拒绝式。默认是拒绝式——
 * "以为接了其实没接"比"明确不接"危险得多（详情/列表会静默零缓存打在 MySQL 上）。
 *
 * <p>三条刻意的取舍：
 * <ul>
 *   <li><b>读失败 ≠ 缓存未命中</b>：Redis 不可用（连接被拒、超时）时上抛，让请求显式失败，
 *       而不是把所有请求都变成穿透；只有"值体坏了"才算未命中（见下条）。</li>
 *   <li><b>坏值一律未命中并顺手删除</b>：反序列化失败说明写入方版本与本类不一致（滚动发布期间
 *       新旧节点共存），此时按无权/未命中处理最安全——绝不猜字段默认值，
 *       猜错就等于把别人的投影文本端给当前读者。</li>
 *   <li><b>{@code ttl<=0} 直接不写</b>：负数或零 TTL 在 Redis 侧语义是"永久"，
 *       一条永久缓存的脱敏投影就是策略降级后仍在漏内容的活化石。</li>
 * </ul>
 *
 * <p>权限判定所需的 {@code policyVersion}/{@code verificationClass}/{@code allowed} 都在值体里，
 * 读取方（{@code ContentOutletService}）会用 {@code consistentWith} 复核——本类不做权限判断，
 * 只在两处之间搬运事实。
 */
public final class RedisContentCacheAdapter implements ContentCachePort {

    private static final Logger log = LoggerFactory.getLogger(RedisContentCacheAdapter.class);

    private final Values values;
    private final ObjectMapper mapper;

    public RedisContentCacheAdapter(StringRedisTemplate redis, ObjectMapper mapper) {
        this(new RedisValues(redis), mapper);
    }

    RedisContentCacheAdapter(Values values, ObjectMapper mapper) {
        this.values = values;
        this.mapper = mapper;
    }

    @Override
    public Optional<CachedProjection> get(String key) {
        String raw = values.read(key);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(decode(mapper.readTree(raw)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException corrupt) {
            // 坏值不能变成 500：那会让一次滚动发布把整条详情路径打挂；但也不能留着——
            // 它可能是旧版本写的、字段含义已经不同的投影，读到一次就应该清掉。
            log.warn("内容缓存值体不可解析，按未命中处理并删除: key={} reason={}", key, corrupt.getMessage());
            values.remove(List.of(key));
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, CachedProjection value, Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            log.warn("跳过内容缓存写入（TTL 非正，写入即等于永久缓存）: key={} ttl={}", key, ttl);
            return;
        }
        try {
            values.write(key, mapper.writeValueAsString(encode(value)), ttl);
        } catch (com.fasterxml.jackson.core.JsonProcessingException impossible) {
            // 值体全是字符串/数字/布尔，序列化不会失败；真失败说明值体形状变了，
            // 这里显式抛出比"缓存静默不生效"更容易被发现。
            throw new IllegalStateException("内容缓存投影无法序列化: " + key, impossible);
        }
    }

    @Override
    public void evict(Collection<String> keys) {
        if (keys != null && !keys.isEmpty()) {
            values.remove(keys);
        }
    }

    private static Wire encode(CachedProjection value) {
        return new Wire(value.contentId().value(), value.policyVersion(), value.verificationClass(),
                value.allowed(), value.authorMasked(), value.projectedText(),
                value.exposedAuthorId() == null ? null : value.exposedAuthorId().value(),
                value.authorHandle(), value.authorVerification(),
                value.cachedAt() == null ? 0 : value.cachedAt().toEpochMilli());
    }

    /**
     * 反序列化后经 {@link CachedProjection} 的构造期不变量复检：
     * "放行的投影必须有公开作者标识""被拒的投影不得带作者标识""文本不得为 null"——
     * 坏值在这里被拒，与写入侧同一套规则，不靠字段默许。
     */
    private static CachedProjection decode(com.fasterxml.jackson.databind.JsonNode node) {
        return new CachedProjection(PublicId.parse(requireText(node, "contentId")),
                node.path("policyVersion").asLong(), requireText(node, "verificationClass"),
                node.path("allowed").asBoolean(), node.path("authorMasked").asBoolean(),
                requireText(node, "projectedText"),
                node.hasNonNull("exposedAuthorId") ? PublicId.parse(node.get("exposedAuthorId").asText()) : null,
                node.hasNonNull("authorHandle") ? node.get("authorHandle").asText() : null,
                node.hasNonNull("authorVerification") ? node.get("authorVerification").asText() : null,
                Instant.ofEpochMilli(node.path("cachedAt").asLong()));
    }

    private static String requireText(com.fasterxml.jackson.databind.JsonNode node, String field) {
        if (!node.hasNonNull(field)) {
            throw new IllegalArgumentException("缓存值体缺少字段 " + field);
        }
        return node.get(field).asText();
    }

    /** 与 Redis 的最小交互面：让"未命中/坏值/TTL"这些语义可以在不起真库的情况下被验证。 */
    interface Values {
        String read(String key);

        void write(String key, String value, Duration ttl);

        void remove(Collection<String> keys);
    }

    private record Wire(String contentId, long policyVersion, String verificationClass, boolean allowed,
                        boolean authorMasked, String projectedText, String exposedAuthorId, String authorHandle,
                        String authorVerification, long cachedAt) {
    }

    private static final class RedisValues implements Values {

        private final StringRedisTemplate redis;

        RedisValues(StringRedisTemplate redis) {
            this.redis = redis;
        }

        @Override
        public String read(String key) {
            return redis.opsForValue().get(key);
        }

        @Override
        public void write(String key, String value, Duration ttl) {
            redis.opsForValue().set(key, value, ttl);
        }

        @Override
        public void remove(Collection<String> keys) {
            redis.delete(keys);
        }
    }
}
