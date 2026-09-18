package com.feige.v2.identity.domain;

import java.time.Duration;

/**
 * 登录失败锁定策略（{@link PrincipalLoginState#afterFailure} 的判定依据）。
 *
 * <p>放在 domain 而不是配置类里：锁定阈值是业务规则（影响账号可用性与攻击成本），
 * 需要在测试中显式构造边界，而不是从环境变量里"碰巧"读出来。
 */
public record LoginLockPolicy(int maxFailedAttempts, Duration lockDuration) {

    public LoginLockPolicy {
        if (maxFailedAttempts < 3) {
            throw new IllegalArgumentException("登录失败阈值不得小于 3，否则正常用户极易被自助锁死");
        }
        if (lockDuration == null || lockDuration.isZero() || lockDuration.isNegative()) {
            throw new IllegalArgumentException("锁定时长必须为正");
        }
    }

    public static LoginLockPolicy standard() {
        return new LoginLockPolicy(5, Duration.ofMinutes(15));
    }
}
