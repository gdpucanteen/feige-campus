package com.feige.v2.kernel.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 领域时间唯一入口。生产使用 {@link #system()}，测试使用 {@link #fixed(Instant)}；
 * 领域与应用层禁止直接调用 {@code LocalDateTime.now()} / {@code Instant.now()}。
 */
public interface TimeProvider {

    Instant now();

    default long nowEpochSecond() {
        return now().getEpochSecond();
    }

    default boolean isAfter(Instant threshold) {
        return now().isAfter(threshold);
    }

    static TimeProvider system() {
        return Clock.systemUTC()::instant;
    }

    /** 测试与重放用：可推进的固定时钟。 */
    static MutableTimeProvider mutable(Instant start) {
        return new MutableTimeProvider(start);
    }

    static TimeProvider fixed(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        return () -> instant;
    }

    final class MutableTimeProvider implements TimeProvider {
        private Instant current;

        private MutableTimeProvider(Instant start) {
            this.current = Objects.requireNonNull(start, "start");
        }

        @Override
        public Instant now() {
            return current;
        }

        public MutableTimeProvider advance(Duration duration) {
            current = current.plus(duration);
            return this;
        }

        public MutableTimeProvider set(Instant instant) {
            current = Objects.requireNonNull(instant, "instant");
            return this;
        }
    }
}
