package com.feige.v2.infrastructure.realtime;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ChatConnectionLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 跨副本 WS 连接上限（IM 打磨 2026-10-24 R-1）：实例级每用户 3 连接之外的第二层——
 * Redis 计数器让"3 连接/用户"在多副本下仍是全局事实（否则 3×N）。
 *
 * <p>失败语义：<b>fail-open</b>——Redis 不可达时放行（实例级上限仍在岗），绝不让限流器的
 * 故障变成全体用户连不上聊天；计数器键带 TTL（与路由令牌同量级），实例崩溃留下的
 * 幽灵计数随 TTL 自愈，期间的轻微额度损失可接受。
 */
public final class RedisChatConnectionLimiter implements ChatConnectionLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisChatConnectionLimiter.class);

    /** 与 {@code ChatWebSocketHandler.MAX_CONNECTIONS_PER_USER} 同口径的全局上限。 */
    static final int MAX_CONNECTIONS_PER_USER = 3;
    static final Duration COUNTER_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public RedisChatConnectionLimiter(StringRedisTemplate redis) {
        this(redis, COUNTER_TTL);
    }

    RedisChatConnectionLimiter(StringRedisTemplate redis, Duration ttl) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
    }

    @Override
    public boolean tryAcquire(PublicId userId) {
        try {
            String key = key(userId);
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                return true;
            }
            redis.expire(key, ttl);
            if (count > MAX_CONNECTIONS_PER_USER) {
                redis.opsForValue().decrement(key);
                return false;
            }
            return true;
        } catch (RedisConnectionFailureException unavailable) {
            log.warn("跨副本连接计数不可用（fail-open，实例级上限在岗）user={} code={}",
                    userId, unavailable.getClass().getSimpleName());
            return true;
        }
    }

    @Override
    public void release(PublicId userId) {
        try {
            redis.opsForValue().decrement(key(userId));
        } catch (RedisConnectionFailureException unavailable) {
            // 幽灵计数由 TTL 自愈，这里只记日志
            log.warn("跨副本连接释放失败 user={} code={}", userId, unavailable.getClass().getSimpleName());
        }
    }

    private static String key(PublicId userId) {
        return "feige.v2.ws.conn." + userId.value();
    }
}
