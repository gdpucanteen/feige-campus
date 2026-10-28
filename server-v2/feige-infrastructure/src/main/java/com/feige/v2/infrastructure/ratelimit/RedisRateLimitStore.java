package com.feige.v2.infrastructure.ratelimit;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.platform.port.RateLimitDecision;
import com.feige.v2.platform.port.RateLimitStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Redis 热路径令牌桶（附录 B Task 13 的另一半：端口注释"Redis 优先，{@code rate_limit_bucket} 表兜底"）。
 *
 * <p>语义与 {@link com.feige.v2.infrastructure.db.JooqRateLimitStore} / {@link RateLimitPolicy.TokenBucket#take}
 * <b>逐位对齐</b>：Lua 在 Redis 单线程内完成"补满 → 扣减 → 回写"，天然原子，不需要 DB 的读-改-CAS-重试。
 * 桶 key 与 DB 侧同一形状（{@link RateLimitPolicy#bucketKey}），所以两种后端之间切换不会换桶。
 *
 * <p><b>改性能不改行为</b>：
 * <ul>
 *   <li>Redis 可达：每个命中档位的请求少 1~2 次 MySQL 往返（perf-backend-audit 登记的热路径开销）；</li>
 *   <li>Redis 不可用（连接拒绝/超时/序列化失败）：<b>回落构造时注入的兜底 {@link RateLimitStore}</b>
 *       （即经过 E2E 验证的 Jooq CAS 桶），绝不 fail-open 放行——限流是资金/登录的外围闸，
 *       存储故障宁可走更重的 DB 桶，也不能让桶被"Redis 挂了就当没限"架空；</li>
 *   <li>兜底被调用时打 WARN，便于观测 Redis 热路径健康度（与 fail-closed 适配器同一纪律）。</li>
 * </ul>
 *
 * <p>未登记档位的 {@link IllegalArgumentException} 与 DB 侧同源（构造时按目录预检），装配错误必须响铃。
 *
 * <p>空闲桶 TTL：按 {@code capacity/refillPerSecond}（补满一桶所需秒数）的 2 倍设过期，
 * 避免无人访问的主体桶在 Redis 无限堆积；过期后下次访问按空桶重建（与 DB 侧"陈年旧行按流逝补满"等价）。
 */
public final class RedisRateLimitStore implements RateLimitStore {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimitStore.class);

    /**
     * 原子令牌桶。KEYS[1]=桶 key；ARGV[1]=capacity(int) ARGV[2]=refillPerSecond(number)
     * ARGV[3]=nowSeconds(number) ARGV[4]=cost(int) ARGV[5]=ttlSeconds(int)。
     *
     * <p>返回 {allowed(0/1), retryAfterSeconds(number)}。算术与
     * {@link RateLimitPolicy.TokenBucket#take} 一致：elapsed 下界 0、refill 上界 capacity、
     * 放行阈值带 1e-9 容差（对齐 Java 侧 {@code refilled + 1e-9 < cost}）。
     */
    private static final String LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refill = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])
            local cost = tonumber(ARGV[4])
            local ttl = tonumber(ARGV[5])
            local state = redis.call('HMGET', key, 'tokens', 'updated')
            local tokens = tonumber(state[1])
            local updated = tonumber(state[2])
            if tokens == nil or updated == nil then
              tokens = capacity
              updated = now
            end
            local elapsed = math.max(0, now - updated)
            local refilled = math.min(capacity, tokens + elapsed * refill)
            local retryAfter = 0
            if refilled + 1e-9 < cost then
              local missing = cost - refilled
              retryAfter = math.max(1, math.ceil(missing / refill))
              redis.call('HMSET', key, 'tokens', refilled, 'updated', now)
              redis.call('EXPIRE', key, ttl)
              return {0, retryAfter}
            end
            redis.call('HMSET', key, 'tokens', refilled - cost, 'updated', now)
            redis.call('EXPIRE', key, ttl)
            return {1, 0}
            """;

    private static final DefaultRedisScript<List> SCRIPT;

    static {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText(LUA);
        script.setResultType(List.class);
        SCRIPT = script;
    }

    private final StringRedisTemplate redis;
    private final List<RateLimitPolicy> catalog;
    /** Redis 故障时的行为等价兜底（Jooq CAS 桶）；绝不 fail-open。 */
    private final RateLimitStore fallback;

    public RedisRateLimitStore(StringRedisTemplate redis, RateLimitStore fallback) {
        this(redis, fallback, RateLimitPolicy.defaults());
    }

    public RedisRateLimitStore(StringRedisTemplate redis, RateLimitStore fallback, List<RateLimitPolicy> catalog) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.fallback = Objects.requireNonNull(fallback, "fallback");
        this.catalog = List.copyOf(Objects.requireNonNull(catalog, "catalog"));
    }

    @Override
    public RateLimitDecision tryAcquire(String scope, String principalHash, Long tenantId, Instant now) {
        // 与 DB 侧同一预检：未登记档位响铃，不静默放行。
        RateLimitPolicy policy = RateLimitPolicy.byScope(catalog, requireScope(scope));
        Objects.requireNonNull(principalHash, "principalHash");
        if (principalHash.isBlank() || principalHash.length() > 64) {
            throw new IllegalArgumentException("principalHash 必须是 1~64 字符的摘要值");
        }
        String key = "rl:" + policy.bucketKey(principalHash, tenantId);
        // 补满一桶所需秒数 ×2 作为空闲 TTL（refill>0 由目录构造保证）。
        long ttlSeconds = Math.round((policy.capacity() / policy.refillPerSecond()) * 2.0) + 1;
        double nowSeconds = now.toEpochMilli() / 1000.0;
        try {
            @SuppressWarnings("unchecked")
            List<Number> result = redis.execute(SCRIPT, java.util.List.of(key),
                    String.valueOf(policy.capacity()),
                    String.valueOf(policy.refillPerSecond()),
                    String.valueOf(nowSeconds),
                    String.valueOf(policy.costPerRequest()),
                    String.valueOf(ttlSeconds));
            if (result == null || result.size() < 2) {
                throw new IllegalStateException("Redis 限流脚本返回形状异常: " + result);
            }
            boolean allowed = result.get(0).longValue() == 1L;
            long retryAfter = result.get(1).longValue();
            return allowed ? RateLimitDecision.allow() : RateLimitDecision.reject(retryAfter);
        } catch (RuntimeException ex) {
            // Redis 故障 = 走经验证的 DB 桶，行为与未启用 Redis 时一致；不谎报热路径成功。
            log.warn("Redis 限流桶失败，回落 DB 兜底桶 scope={} principalHash={}（这不是放行，是改走更重但经验证的路径）",
                    scope, principalHash, ex);
            return fallback.tryAcquire(scope, principalHash, tenantId, now);
        }
    }

    private static String requireScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        if (scope.isBlank()) {
            throw new IllegalArgumentException("限流档位名不能为空");
        }
        return scope;
    }

    /** 兜底走 DB 桶时顺带暴露其预算单位（供测试/观测）。 */
    Duration idleTtl(RateLimitPolicy policy) {
        return Duration.ofSeconds(Math.round((policy.capacity() / policy.refillPerSecond()) * 2.0) + 1);
    }
}
