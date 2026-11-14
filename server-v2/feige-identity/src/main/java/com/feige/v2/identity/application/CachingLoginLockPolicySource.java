package com.feige.v2.identity.application;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.LoginLockPolicySource;
import com.feige.v2.identity.domain.PasswordComposition;
import com.feige.v2.identity.domain.SecurityPolicyDefaults;
import com.feige.v2.identity.port.SecurityPolicyPort;

/**
 * 读库 + 短缓存的登录锁定策略源（V88）。
 *
 * <p>登录是高频路径，不能每个失败请求都打一次库；但管理员改完阈值又要尽快生效。
 * 折中：缓存全量策略快照 {@code ttlMillis}（默认 5s），过期后下次调用重取。
 * 这意味着配置变更最多 5 秒扩散到所有实例——对锁定阈值这种参数完全够用，且多实例各自缓存、
 * 无协调开销。
 *
 * <p>读库失败（库抖动）不抛出：沿用上次缓存；连上次缓存都没有时回落到装配期固定策略，
 * 登录主流程绝不因配置表不可用而 500。
 */
public final class CachingLoginLockPolicySource implements LoginLockPolicySource {

    private final SecurityPolicyPort policies;
    private final LoginLockPolicy fallback;
    private final long ttlMillis;
    private final LongSupplier clock;

    private volatile Map<String, String> cachedSnapshot;
    private volatile LoginLockPolicy cachedPolicy;
    private volatile long cachedAtMillis;

    @FunctionalInterface
    public interface LongSupplier {
        long getAsLong();
    }

    public CachingLoginLockPolicySource(SecurityPolicyPort policies, LoginLockPolicy fallback) {
        this(policies, fallback, 5_000L, System::currentTimeMillis);
    }

    public CachingLoginLockPolicySource(SecurityPolicyPort policies, LoginLockPolicy fallback,
                                        long ttlMillis, LongSupplier clock) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.fallback = Objects.requireNonNull(fallback, "fallback");
        if (ttlMillis < 0) {
            throw new IllegalArgumentException("缓存 TTL 不得为负");
        }
        this.ttlMillis = ttlMillis;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public LoginLockPolicy current() {
        long now = clock.getAsLong();
        LoginLockPolicy cached = this.cachedPolicy;
        if (cached != null && now - cachedAtMillis < ttlMillis) {
            return cached;
        }
        return reload(now);
    }

    private synchronized LoginLockPolicy reload(long now) {
        LoginLockPolicy cached = this.cachedPolicy;
        if (cached != null && now - cachedAtMillis < ttlMillis) {
            return cached;
        }
        try {
            Map<String, String> snapshot = new HashMap<>();
            for (var entry : policies.findAll()) {
                snapshot.put(entry.key(), entry.value());
            }
            LoginLockPolicy policy = SecurityPolicyDefaults.loginLockPolicy(snapshot);
            this.cachedSnapshot = Map.copyOf(snapshot);
            this.cachedPolicy = policy;
            this.cachedAtMillis = now;
            return policy;
        } catch (RuntimeException readFailed) {
            // 库抖动：有旧缓存就用旧的，没有才回落装配期默认——登录主流程不被配置表拖死。
            return cached != null ? cached : fallback;
        }
    }

    /** 当前缓存的策略快照（管理端展示"生效值"用）。 */
    public Map<String, String> snapshot() {
        Map<String, String> snapshot = this.cachedSnapshot;
        return snapshot == null ? Map.of() : snapshot;
    }

    /**
     * 动态密码最小长度（V88）：取最新缓存快照里的 {@code password_min_length}；
     * 无快照/解析失败时返回 {@code -1}，调用方回落装配期 {@code IdentityPolicy.minPasswordLength()}。
     *
     * <p>先调 {@link #current()} 是为了确保快照存在：改密请求可能早于任何登录发生，
     * 旧实现只读快照、冷启动实例会拿到 -1，管理员调高的下限在第一次登录前不生效。
     */
    public int passwordMinLength() {
        current();
        Map<String, String> snapshot = this.cachedSnapshot;
        if (snapshot == null || snapshot.isEmpty()) {
            return -1;
        }
        return com.feige.v2.identity.domain.SecurityPolicyDefaults.passwordMinLength(snapshot);
    }

    /**
     * 动态口令组成策略（V88 四个 {@code password_require_*} 开关）。
     * 同样先确保快照存在；读库失败时 {@link #current()} 会回落装配期策略且不写快照，
     * 这里于是拿到 {@link PasswordComposition#DEFAULTS}——与 security_policy 种子一致。
     */
    public PasswordComposition passwordComposition() {
        current();
        Map<String, String> snapshot = this.cachedSnapshot;
        if (snapshot == null || snapshot.isEmpty()) {
            return PasswordComposition.DEFAULTS;
        }
        return SecurityPolicyDefaults.passwordComposition(snapshot);
    }

    Duration ttl() {
        return Duration.ofMillis(ttlMillis);
    }
}
