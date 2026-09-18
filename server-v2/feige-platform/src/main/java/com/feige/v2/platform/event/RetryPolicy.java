package com.feige.v2.platform.event;

import java.time.Duration;
import java.util.Objects;

/**
 * 指数退避 + 抖动。抖动序列由 (attempt, salt) 确定性推导，
 * 这样崩溃重放与测试都能复现同一时间线，不依赖随机数。
 */
public record RetryPolicy(Duration base, Duration maximum, int maxAttempts) {

    public static final RetryPolicy DEFAULT = new RetryPolicy(Duration.ofSeconds(2), Duration.ofMinutes(15), 8);
    /** 资金事件重试更密：卡住的资金事实必须尽快收敛或暴露。 */
    public static final RetryPolicy MONEY = new RetryPolicy(Duration.ofSeconds(1), Duration.ofMinutes(5), 12);

    public RetryPolicy {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(maximum, "maximum");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts 必须 >= 1");
        }
        if (maximum.compareTo(base) < 0) {
            throw new IllegalArgumentException("maximum 不得小于 base");
        }
    }

    public Duration backoff(int attempt) {
        if (attempt < 1) {
            return Duration.ZERO;
        }
        long millis = base.toMillis();
        for (int i = 1; i < attempt && millis < maximum.toMillis(); i++) {
            millis = Math.min(maximum.toMillis(), Math.multiplyExact(millis, 2L));
        }
        long jitter = Math.floorMod(Long.hashCode((long) attempt * 31 + millis), Math.max(1L, millis / 4));
        return Duration.ofMillis(Math.min(maximum.toMillis(), millis + jitter));
    }
}
