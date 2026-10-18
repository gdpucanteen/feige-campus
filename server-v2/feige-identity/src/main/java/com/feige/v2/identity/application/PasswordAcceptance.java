package com.feige.v2.identity.application;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 口令可接受性判定（注册 / 自助改密 / 管理员重置 / 密保重置共用）。
 *
 * <p>从 {@code IdentityApplicationService#requireAcceptablePassword} 提取：找回通道与登录通道
 * 必须执行<b>同一条</b>口令策略，两份手抄迟早漂移（一边加了"含字母与数字"，另一边没有，
 * 攻击者就走松的那边）。边界依据：BCrypt 只吃前 72 字节，超长"长口令"的实际强度会被截断。
 */
public final class PasswordAcceptance {

    private PasswordAcceptance() {
    }

    /**
     * 口令为空、长度越界、与登录名相同、缺字母或缺数字都拒绝。
     *
     * <p>非空判定刻意写成裸 if：{@code DomainGuard.requireState} 的抛出不被静态分析看见，
     * 后面每个 {@code raw.length()} 都会被报成可能的空解引用。密码校验正是不能被
     * "分析器没看懂"糊过去的地方，所以把非空判定留在原地。
     */
    public static void requireAcceptable(IdentityPolicy policy, String raw, String identifier) {
        requireAcceptable(policy, policy.minPasswordLength(), raw, identifier);
    }

    /**
     * V88 可配置版：最小长度由调用方按 {@code security_policy} 解析后传入；
     * {@code effectiveMinLength} 与 {@code policy.minPasswordLength()} 取较严者，避免把已生效的
     * 固定下限调低后被误放宽。上限与"含字母和数字"仍取 {@link IdentityPolicy}。
     */
    public static void requireAcceptable(IdentityPolicy policy, int effectiveMinLength,
                                         String raw, String identifier) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("密码不得为空");
        }
        int minLength = Math.max(policy.minPasswordLength(), effectiveMinLength);
        int length = raw.length();
        DomainGuard.requireState(length >= minLength, ErrorCode.VALIDATION_FAILED,
                "密码长度不得少于 " + minLength);
        DomainGuard.requireState(length <= policy.maxPasswordLength(), ErrorCode.VALIDATION_FAILED,
                "密码长度不得超过 " + policy.maxPasswordLength());
        DomainGuard.requireState(!raw.equalsIgnoreCase(identifier), ErrorCode.VALIDATION_FAILED,
                "密码不得与登录名相同");
        boolean hasLetter = raw.chars().anyMatch(Character::isLetter);
        boolean hasDigit = raw.chars().anyMatch(Character::isDigit);
        DomainGuard.requireState(hasLetter && hasDigit, ErrorCode.VALIDATION_FAILED, "密码需同时包含字母与数字");
    }
}
