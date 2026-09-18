package com.feige.v2.identity.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * 身份上下文的策略参数集合（令牌寿命、会话绝对寿命、认证有效期、注销数据保留期）。
 *
 * <p>集中成一个不可变对象注入应用服务，而不是散落的一堆 {@code @Value}：
 * 同一用例里 access/refresh/会话绝对寿命必须彼此一致（例如 refresh 不得长于会话绝对寿命），
 * 拆开配置就无法在构造期校验这些跨字段不变量。
 */
public record IdentityPolicy(
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        Duration sessionAbsoluteTtl,
        Duration evidenceUploadWindow,
        Duration studentVerificationValidFor,
        Duration pendingReviewWindow,
        Duration accountDataRetention,
        LoginLockPolicy loginLockPolicy,
        int minPasswordLength,
        int maxPasswordLength) {

    public IdentityPolicy {
        Objects.requireNonNull(accessTokenTtl, "accessTokenTtl");
        Objects.requireNonNull(refreshTokenTtl, "refreshTokenTtl");
        Objects.requireNonNull(sessionAbsoluteTtl, "sessionAbsoluteTtl");
        Objects.requireNonNull(evidenceUploadWindow, "evidenceUploadWindow");
        Objects.requireNonNull(studentVerificationValidFor, "studentVerificationValidFor");
        Objects.requireNonNull(pendingReviewWindow, "pendingReviewWindow");
        Objects.requireNonNull(accountDataRetention, "accountDataRetention");
        Objects.requireNonNull(loginLockPolicy, "loginLockPolicy");
        if (accessTokenTtl.isZero() || accessTokenTtl.getSeconds() > Duration.ofMinutes(15).getSeconds()) {
            throw new IllegalArgumentException("Access Token 有效期必须为正且不超过 15 分钟");
        }
        if (refreshTokenTtl.compareTo(sessionAbsoluteTtl) > 0) {
            throw new IllegalArgumentException("Refresh Token 有效期不得超过设备会话绝对寿命");
        }
        if (minPasswordLength < 8 || maxPasswordLength < minPasswordLength) {
            throw new IllegalArgumentException("密码长度边界非法：min 至少 8 且 max >= min");
        }
    }

    /** 旋转出的新会话不得越过父会话的绝对到期时间。 */
    public Duration effectiveRefreshTtl(Duration remainingAbsolute) {
        return remainingAbsolute.compareTo(refreshTokenTtl) < 0 ? remainingAbsolute : refreshTokenTtl;
    }

    public static IdentityPolicy standard() {
        return new IdentityPolicy(
                Duration.ofMinutes(15),
                Duration.ofDays(30),
                Duration.ofDays(60),
                Duration.ofMinutes(10),
                Duration.ofDays(365),
                Duration.ofDays(14),
                Duration.ofDays(3 * 365),
                LoginLockPolicy.standard(),
                10,
                64);
    }
}
