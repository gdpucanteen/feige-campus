package com.feige.v2.identity.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 账号聚合根。
 *
 * <p>不可变：状态迁移返回新实例并把 {@code version} 递增一位，仓储据此做 CAS，
 * 避免"读取-修改-写入"竞态把封禁覆盖回 ACTIVE。
 *
 * <p>{@code tenantId} 是账号归属学校（homeSchoolId），不是当前浏览范围；后者由
 * {@code TenantMembership} + 服务端签发的令牌决定。
 *
 * <p>密码凭据只以 {@code credentialId} 引用出现：BCrypt 摘要绝不进入本聚合。
 */
public record Account(
        PublicId accountId,
        PublicId credentialId,
        long tenantId,
        String displayName,
        AccountStatus status,
        String mfaSecretRef,
        Instant mfaBoundAt,
        Instant createdAt,
        Instant updatedAt,
        Instant lastLoginAt,
        PublicId statusChangedBy,
        String statusReason,
        Instant retentionUntil,
        long version) {

    private static final int DISPLAY_NAME_MAX_LENGTH = 32;

    public Account {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(credentialId, "credentialId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        DomainGuard.requireMaxLength(displayName, DISPLAY_NAME_MAX_LENGTH, ErrorCode.VALIDATION_FAILED, "展示名");
        if (tenantId < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("账号归属学校非法: " + tenantId);
        }
        if (version < 1) {
            throw new IllegalStateException("Account version 必须 >= 1");
        }
        if (status == AccountStatus.DELETED && retentionUntil == null) {
            throw new IllegalStateException("注销账号必须记录数据保留截止日期（保留事实不得删除）");
        }
        if (status == AccountStatus.DISABLED && (statusChangedBy == null || statusReason == null)) {
            throw new IllegalStateException("封禁必须同时记录操作者与原因");
        }
    }

    public static Account register(PublicId accountId,
                                   PublicId credentialId,
                                   long tenantId,
                                   String displayName,
                                   Instant now) {
        Objects.requireNonNull(now, "now");
        return new Account(accountId, credentialId, tenantId, displayName.trim(), AccountStatus.ACTIVE,
                null, null, now, now, null, null, null, null, 1L);
    }

    /** 封禁：必须有操作者与原因，缺一不可——审计要能回答"谁以什么理由封的"。 */
    public Account disable(PublicId operatorId, String reason, Instant now) {
        requireOperatorAndReason(operatorId, reason, "封禁");
        DomainGuard.requireState(status == AccountStatus.ACTIVE, ErrorCode.CONFLICT,
                "只有正常账号可被封禁，当前状态 " + status);
        return copy(status, AccountStatus.DISABLED, operatorId, reason.trim(), now);
    }

    public Account enable(PublicId operatorId, String reason, Instant now) {
        requireOperatorAndReason(operatorId, reason, "解封");
        DomainGuard.requireState(status == AccountStatus.DISABLED, ErrorCode.CONFLICT,
                "只有被封禁的账号可解封，当前状态 " + status);
        return copy(status, AccountStatus.ACTIVE, operatorId, reason.trim(), now);
    }

    /**
     * 注销（软删）。保留账号墓碑与 {@code retentionUntil}：
     * 账本、订单等资金事实必须能继续追溯到该账号，因此这里绝不提供物理删除入口。
     */
    public Account markDeleted(PublicId operatorId, String reason, Instant now, Duration retention) {
        requireOperatorAndReason(operatorId, reason, "注销");
        Objects.requireNonNull(retention, "retention");
        DomainGuard.requireState(status != AccountStatus.DELETED, ErrorCode.CONFLICT, "账号已注销");
        Instant retentionUntil = now.plus(retention);
        return new Account(accountId, credentialId, tenantId, displayName, AccountStatus.DELETED,
                null, null, createdAt, now, lastLoginAt, operatorId, reason.trim(), retentionUntil, version + 1);
    }

    public Account rename(String newDisplayName, Instant now) {
        return new Account(accountId, credentialId, tenantId,
                DomainGuard.requireNotNull(newDisplayName, ErrorCode.VALIDATION_FAILED, "展示名").trim(),
                status, mfaSecretRef, mfaBoundAt, createdAt, Objects.requireNonNull(now, "now"),
                lastLoginAt, statusChangedBy, statusReason, retentionUntil, version + 1);
    }

    public Account recordSuccessfulLogin(Instant now) {
        return new Account(accountId, credentialId, tenantId, displayName, status,
                mfaSecretRef, mfaBoundAt, createdAt, now, now, statusChangedBy, statusReason, retentionUntil,
                version + 1);
    }

    /** 管理员 MFA 绑定：已绑定再绑定一律拒绝，防止悄悄替换密钥绕过二次确认。 */
    public Account bindMfa(String secretRef, Instant now) {
        DomainGuard.requireText(secretRef, ErrorCode.VALIDATION_FAILED, "MFA 密钥引用");
        DomainGuard.requireState(!mfaEnrolled(), ErrorCode.CONFLICT, "管理员已绑定 MFA，如需更换请先撤销");
        return new Account(accountId, credentialId, tenantId, displayName, status,
                secretRef, now, createdAt, now, lastLoginAt, statusChangedBy, statusReason, retentionUntil,
                version + 1);
    }

    public Account revokeMfa(PublicId operatorId, String reason, Instant now) {
        requireOperatorAndReason(operatorId, reason, "撤销 MFA");
        DomainGuard.requireState(mfaEnrolled(), ErrorCode.CONFLICT, "管理员尚未绑定 MFA");
        return new Account(accountId, credentialId, tenantId, displayName, status,
                null, null, createdAt, now, lastLoginAt, statusChangedBy, statusReason, retentionUntil,
                version + 1);
    }

    public boolean mfaEnrolled() {
        return mfaSecretRef != null && !mfaSecretRef.isBlank();
    }

    public void requireActive() {
        DomainGuard.requireState(status != AccountStatus.DELETED, ErrorCode.AUTH_TOKEN_REVOKED,
                "账号已注销，会话不再有效");
        DomainGuard.requireState(status.loginAllowed(), ErrorCode.ACCOUNT_DISABLED,
                "账号已被封禁：" + (statusReason == null ? "详见管理端" : statusReason));
    }

    public boolean belongsTo(long candidateTenantId) {
        return tenantId == candidateTenantId;
    }

    /** 展示用：不含任何凭据引用与密钥引用。 */
    public String safeDescription() {
        return "账号 " + accountId + " " + status;
    }

    private Account copy(AccountStatus expected, AccountStatus next, PublicId operatorId, String reason, Instant now) {
        return new Account(accountId, credentialId, tenantId, displayName, next,
                mfaSecretRef, mfaBoundAt, createdAt, Objects.requireNonNull(now, "now"), lastLoginAt,
                operatorId, reason, retentionUntil, version + 1);
    }

    private static void requireOperatorAndReason(PublicId operatorId, String reason, String action) {
        DomainGuard.requireNotNull(operatorId, ErrorCode.VALIDATION_FAILED, action + "操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, action + "原因");
    }

    @Override
    public String toString() {
        // 刻意不打印 credentialId 之外的敏感引用：日志里出现密钥引用会让人误以为可以据此复原凭据。
        return "Account{" + accountId + ", tenant=" + tenantId + ", status=" + status + ", v" + version + '}';
    }
}
