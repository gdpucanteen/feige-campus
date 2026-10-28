package com.feige.v2.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.platform.port.RateLimitDecision;
import com.feige.v2.platform.port.RateLimitStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * {@link RedisRateLimitStore} 的 Lua 结果映射与故障回落语义断言。
 *
 * <p>不接真 Redis：Lua 脚本本身的逐位算术由 {@link RateLimitPolicy.TokenBucket#take} 的穷举单测锁定
 * （Redis 侧算术与之一一对应），这里只钉住三件本类自己负责的事：
 * <ul>
 *   <li>{allowed=1, retry=0} → 放行；{allowed=0, retry=N} → 拒绝且原样透传 Retry-After；</li>
 *   <li>桶 key 形状与 DB 侧一致（{@code rl:scope:tenantHex:principalHash}），切后端不换桶；</li>
 *   <li>Redis 抛任何运行时异常 → 回落注入的 DB 兜底桶（绝不 fail-open 放行）。</li>
 * </ul>
 */
class RedisRateLimitStoreTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final String HASH = "b".repeat(64);

    @Test
    @DisplayName("Lua 返回 allowed=1 → 放行；桶 key 带 scope/tenant 前缀")
    void allowsWhenScriptSaysSo() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(List.of(1L, 0L));
        RedisRateLimitStore store = new RedisRateLimitStore(redis, new NoopFallback());

        RateLimitDecision decision = store.tryAcquire("login", HASH, 7L, T0);

        assertThat(decision.allowed()).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis).execute(any(RedisScript.class), keys.capture(), any(Object[].class));
        assertThat(keys.getValue().get(0)).startsWith("rl:login:").endsWith(HASH);
    }

    @Test
    @DisplayName("Lua 返回 allowed=0 retry=N → 拒绝且 Retry-After 原样透传")
    void rejectsWithRetryAfter() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(List.of(0L, 12L));
        RedisRateLimitStore store = new RedisRateLimitStore(redis, new NoopFallback());

        RateLimitDecision decision = store.tryAcquire("login", HASH, null, T0);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(12L);
    }

    @Test
    @DisplayName("Redis 故障 → 回落 DB 兜底桶（不 fail-open，不谎报）")
    void fallsBackToDbStoreOnRedisError() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RuntimeException("Connection refused"));
        NoopFallback fallback = new NoopFallback();
        RedisRateLimitStore store = new RedisRateLimitStore(redis, fallback);

        RateLimitDecision decision = store.tryAcquire("login", HASH, 7L, T0);

        assertThat(fallback.called).isTrue();
        // 兜底返回"拒绝"——证明故障路径走的是兜底裁决，而不是被异常吞掉后放行。
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(3L);
    }

    @Test
    @DisplayName("未登记档位 / 空 principalHash → 响铃（与 DB 侧同一装配错误语义）")
    void rejectsMisconfigurationLoudly() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisRateLimitStore store = new RedisRateLimitStore(redis, new NoopFallback());

        assertThatThrownBy(() -> store.tryAcquire("no-such-scope", HASH, 7L, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.tryAcquire("login", " ", 7L, T0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 记录是否被调用的假兜底：返回一个稳定的拒绝裁决，证明故障路径委托给了它。 */
    private static final class NoopFallback implements RateLimitStore {
        boolean called;

        @Override
        public RateLimitDecision tryAcquire(String scope, String principalHash, Long tenantId, Instant now) {
            called = true;
            return RateLimitDecision.reject(3);
        }
    }
}
