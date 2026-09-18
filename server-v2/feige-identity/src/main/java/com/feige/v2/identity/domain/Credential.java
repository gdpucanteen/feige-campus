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
     * 记录一次失败。
     *
     * <p>锁定依据：连续失败达到阈值即锁定 {@code policy.lockDuration()}，计数同时清零，
     * 这样解锁后攻击者重新获得完整的尝试预算，而不是"解锁即再试一次"；
     * 阈值与时长属于 {@code LoginLockPolicy}（配置可调），计数落在凭据行上以便多实例共享同一事实。
     */
    public Credential registerFailure(Instant now, LoginLockPolicy policy) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(policy, "policy");
        int attempts = failedAttempts + 1;
        Instant lockedUntil = now;
        if (attempts >= policy.maxFailedAttempts()) {
            lockedUntil = now.plus(policy.lockDuration());
            attempts = 0;
        } else {
            lockedUntil = this.lockedUntil;
        }
        return new Credential(credentialId, accountId, identifier, passwordDigest, passwordVersion,
                attempts, lockedUntil, createdAt, now, lastUsedAt, rotatedBy, version + 1);
    }

    public Credential registerSuccess(Instant now) {
        return new Credential(credentialId, accountId, identifier, passwordDigest, passwordVersion,
                0, null, createdAt, now, now, rotatedBy, version + 1);
    }

    /** 密码旋转：只允许账号本人或经二次确认的管理员动作调用。 */
    public Credential rotatePassword(String newDigest, PublicId rotatedBy, Instant now) {
        DomainGuard.requireText(newDigest, ErrorCode.VALIDATION_FAILED, "新密码摘要");
        DomainGuard.requireState(!newDigest.equals(passwordDigest), ErrorCode.CONFLICT, "新密码不得与当前密码相同");
        return new Credential(credentialId, accountId, identifier, newDigest, passwordVersion + 1,
                0, null, createdAt, now, lastUsedAt, Objects.requireNonNull(rotatedBy, "rotatedBy"), version + 1);
    }

    public boolean lockedAt(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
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
