package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 密码登录凭据。
 *
 * <p>只存 BCrypt 摘要与摘要的版本号：{@code passwordDigest} 永不进入契约、事件或日志
 * （{@link #toString()} 已剔除）。{@code passwordVersion} 每次旋转递增，签发令牌时写入 claim；
 * 校验时 claim 与当前值不一致即判定令牌失效——这样"改密码即踢掉所有旧登录态"不依赖外部黑名单的及时性。
 */
public record Credential(
        PublicId credentialId,
        PublicId accountId,
        String identifier,
        String passwordDigest,
        long passwordVersion,
        int failedAttempts,
        Instant lockedUntil,
        Instant createdAt,
        Instant updatedAt,
        Instant lastUsedAt,
        PublicId rotatedBy,
        long version) {

    public Credential {
        Objects.requireNonNull(credentialId, "credentialId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        DomainGuard.requireMaxLength(identifier, 128, ErrorCode.VALIDATION_FAILED, "登录名");
        DomainGuard.requireText(passwordDigest, ErrorCode.VALIDATION_FAILED, "密码摘要");
        if (passwordVersion < 1) {
            throw new IllegalStateException("passwordVersion 必须 >= 1");
        }
        if (failedAttempts < 0) {
            throw new IllegalStateException("失败次数不得为负");
        }
        if (version < 1) {
            throw new IllegalStateException("Credential version 必须 >= 1");
        }
    }

    public static Credential issue(PublicId credentialId,
                                   PublicId accountId,
                                   String identifier,
                                   String passwordDigest,
                                   Instant now) {
        Objects.requireNonNull(now, "now");
        return new Credential(credentialId, accountId, normalize(identifier), passwordDigest, 1L,
                0, null, now, now, null, null, 1L);
    }

    /** 登录名统一小写去空格：大小写差异导致的"同一个人两个账号"会绕开失败计数。 */
    public static String normalize(String identifier) {
        DomainGuard.requireMaxLength(identifier, 128, ErrorCode.VALIDATION_FAILED, "登录名");
        String normalized = identifier.trim().toLowerCase(java.util.Locale.ROOT);
        DomainGuard.requireState(normalized.indexOf(' ') < 0, ErrorCode.VALIDATION_FAILED, "登录名不得含空格");
        return normalized;
    }

    /**
     * 记录一次失败与成功清零<b>不再</b>发生在凭据上：锁定是"账号 × 学校"维度的事实，
     * 计数落在 {@code principal_login_state}（V9 迁移第三条设计选择），由
     * {@link PrincipalLoginState#afterFailure} 与 {@code port.LoginStateRepository} 的条件更新负责。
     * 本聚合的 {@code failedAttempts}/{@code lockedUntil} 只是仓储 LEFT JOIN 出来的读模型快照。
     */
    public boolean lockedAt(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    /** 密码旋转：只允许账号本人或经二次确认的管理员动作调用。 */
    public Credential rotatePassword(String newDigest, PublicId rotatedBy, Instant now) {
        DomainGuard.requireText(newDigest, ErrorCode.VALIDATION_FAILED, "新密码摘要");
        DomainGuard.requireState(!newDigest.equals(passwordDigest), ErrorCode.CONFLICT, "新密码不得与当前密码相同");
        return new Credential(credentialId, accountId, identifier, newDigest, passwordVersion + 1,
                0, null, createdAt, now, lastUsedAt, Objects.requireNonNull(rotatedBy, "rotatedBy"), version + 1);
    }

    /**
     * 成功登录刷新 {@code last_used_at}：这是访问时刻的记录事实，<b>不递增</b> {@code version}——
     * version 只属于真实凭据变更（改密），否则并发登录会以假乐观锁冲突互踢（HANDOFF §2.1）。
     */
    public Credential withLastUsedAt(Instant usedAt) {
        Objects.requireNonNull(usedAt, "usedAt");
        return new Credential(credentialId, accountId, identifier, passwordDigest, passwordVersion,
                failedAttempts, lockedUntil, createdAt, updatedAt, usedAt, rotatedBy, version);
    }

    public boolean passwordVersionMatches(long claimedVersion) {
        return passwordVersion == claimedVersion;
    }

    public Credential touch(Instant now) {
        return new Credential(credentialId, accountId, identifier, passwordDigest, passwordVersion,
                failedAttempts, lockedUntil, createdAt, now, lastUsedAt, rotatedBy, version + 1);
    }

    @Override
    public String toString() {
        // 摘要与锁定原因都不出现：日志聚合后等于把口令哈希搬到第三方可读的地方。
        return "Credential{" + credentialId + ", accountId=" + accountId + ", identifier=<masked>"
                + ", passwordVersion=" + passwordVersion + ", v" + version + '}';
    }
}
