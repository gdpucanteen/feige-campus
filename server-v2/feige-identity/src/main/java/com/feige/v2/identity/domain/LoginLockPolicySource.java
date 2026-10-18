package com.feige.v2.identity.domain;

/**
 * 登录失败锁定策略的动态来源（V88）。
 *
 * <p>原先 {@link IdentityPolicy#loginLockPolicy()} 是装配期固定的不可变值；落库可配置后，
 * {@code recordFailure} 在<b>调用瞬间</b>取最新策略——管理员在管理端把阈值从 5 调到 3 后，
 * 下一次失败计数就按 3 判定，无需重启。
 *
 * <p>默认实现 {@link #fixed(LoginLockPolicy)} 返回装配期固定策略，与改造前行为逐字一致；
 * 数据库兜底失败时也必须回落到这个固定值，而不是让登录主流程抛 500。
 */
@FunctionalInterface
public interface LoginLockPolicySource {

    /** 当前生效的锁定策略。 */
    LoginLockPolicy current();

    /** 固定策略源：与改造前逐字同行为（测试与未接库的装配台使用）。 */
    static LoginLockPolicySource fixed(LoginLockPolicy policy) {
        return () -> policy;
    }
}
