package com.feige.v2.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.identity.application.CachingLoginLockPolicySource;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.PasswordComposition;
import com.feige.v2.identity.port.SecurityPolicyPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 可配置登录锁定策略源：库缺行回落默认、读库后按库值、5s 缓存、库抖动回落。
 */
class CachingLoginLockPolicySourceTest {

    private final LoginLockPolicy fallback = LoginLockPolicy.standard();

    @Test
    @DisplayName("库表无行时回落装配期默认（5 次 / 15 分钟）")
    void fallsBackToDefaultWhenEmpty() {
        SecurityPolicyPort.InMemory port = new SecurityPolicyPort.InMemory();
        CachingLoginLockPolicySource source =
                new CachingLoginLockPolicySource(port, fallback, 5_000L, () -> 0L);

        LoginLockPolicy policy = source.current();

        assertThat(policy.maxFailedAttempts()).isEqualTo(5);
        assertThat(policy.lockDuration()).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    @DisplayName("库值覆盖默认：阈值与时长按 security_policy 解析")
    void readsOverridesFromDb() {
        SecurityPolicyPort.InMemory port = new SecurityPolicyPort.InMemory();
        port.saveAll(Map.of("login_max_failed_attempts", "3", "login_lock_duration_minutes", "30"));
        CachingLoginLockPolicySource source =
                new CachingLoginLockPolicySource(port, fallback, 5_000L, () -> 0L);

        LoginLockPolicy policy = source.current();

        assertThat(policy.maxFailedAttempts()).isEqualTo(3);
        assertThat(policy.lockDuration()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    @DisplayName("非法值不抛错，回落到默认")
    void malformedValueFallsBack() {
        SecurityPolicyPort.InMemory port = new SecurityPolicyPort.InMemory();
        port.saveAll(Map.of("login_max_failed_attempts", "not-a-number",
                "login_lock_duration_minutes", "0"));
        CachingLoginLockPolicySource source =
                new CachingLoginLockPolicySource(port, fallback, 5_000L, () -> 0L);

        LoginLockPolicy policy = source.current();

        assertThat(policy.maxFailedAttempts()).isEqualTo(5);
        assertThat(policy.lockDuration()).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    @DisplayName("TTL 内复用缓存，过期后重取（改库 5 秒后生效）")
    void cachesUntilTtlThenReloads() {
        SecurityPolicyPort.InMemory port = new SecurityPolicyPort.InMemory();
        AtomicLong clock = new AtomicLong(0L);
        CachingLoginLockPolicySource source =
                new CachingLoginLockPolicySource(port, fallback, 5_000L, clock::get);

        assertThat(source.current().maxFailedAttempts()).isEqualTo(5);

        // 改库后 TTL 内仍读旧缓存。
        port.saveAll(Map.of("login_max_failed_attempts", "4"));
        assertThat(source.current().maxFailedAttempts()).isEqualTo(5);

        // 时钟走过 TTL，下次调用重取。
        clock.addAndGet(5_001L);
        assertThat(source.current().maxFailedAttempts()).isEqualTo(4);
    }

    @Test
    @DisplayName("密码最小长度按配置解析：冷启动首次读取即生效（不再返回 -1）")
    void passwordMinLengthFromSnapshot() {
        SecurityPolicyPort.InMemory port = new SecurityPolicyPort.InMemory();
        port.saveAll(Map.of("password_min_length", "12"));
        AtomicLong clock = new AtomicLong(0L);
        CachingLoginLockPolicySource source =
                new CachingLoginLockPolicySource(port, fallback, 5_000L, clock::get);

        // 冷启动：先改密再登录的实例也要读到 12——旧实现只读空快照会返回 -1，
        // 管理员调高的下限在第一次登录前不生效。
        assertThat(source.passwordMinLength()).isEqualTo(12);

        source.current();
        assertThat(source.passwordMinLength()).isEqualTo(12);

        // 改库后 TTL 内仍读旧快照。
        port.saveAll(Map.of("password_min_length", "20"));
        assertThat(source.passwordMinLength()).isEqualTo(12);
        clock.addAndGet(5_001L);
        source.current();
        assertThat(source.passwordMinLength()).isEqualTo(20);
    }

    @Test
    @DisplayName("口令组成开关同样按快照解析：缺行回落缺省组合，改库后 TTL 生效")
    void passwordCompositionFromSnapshot() {
        SecurityPolicyPort.InMemory port = new SecurityPolicyPort.InMemory();
        port.saveAll(Map.of("password_require_special_char", "true"));
        AtomicLong clock = new AtomicLong(0L);
        CachingLoginLockPolicySource source =
                new CachingLoginLockPolicySource(port, fallback, 5_000L, clock::get);

        assertThat(source.passwordComposition())
                .isEqualTo(new PasswordComposition(true, true, true, true));
        port.saveAll(Map.of("password_require_special_char", "false"));
        assertThat(source.passwordComposition())
                .as("TTL 内不重取").isEqualTo(new PasswordComposition(true, true, true, true));
        clock.addAndGet(5_001L);
        assertThat(source.passwordComposition().requireSpecialChar()).isFalse();
    }
}
