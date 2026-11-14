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
 *
 * <p>封禁与禁言是两条独立事实，刻意不合并：
 * <ul>
 *   <li>{@code status=DISABLED} = 拉黑：登录与令牌校验一律拒绝（{@link #requireActive(Instant)}）；</li>
 *   <li>{@code mutedUntil} = 禁言：只拦发内容（发帖/评论/点赞/私信），不拦登录与浏览。
 *       二者可叠加（先禁言后拉黑，解禁后禁言仍在）。</li>
 * </ul>
 *
 * <p>{@code bannedUntil} 只对 {@code DISABLED} 有意义：{@code null} = 永久封禁，非空 = 限时封禁的
 * 到期时刻。到期后读路径按 {@link #effectiveStatus(Instant)} 立即当 ACTIVE 放行，批量任务再把墓碑
 * 落成 ACTIVE——不引入第二个"banned 布尔"，否则封禁状态会出现两个真源。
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
        Instant bannedUntil,
        Instant retentionUntil,
        Instant mutedUntil,
        String muteReason,
        long version) {

    private static final int DISPLAY_NAME_MAX_LENGTH = 32;
    private static final int MUTE_REASON_MAX_LENGTH = 500;

    public Account {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(credentialId, "credentialId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        DomainGuard.requireMaxLength(displayName, DISPLAY_NAME_MAX_LENGTH, ErrorCode.VALIDATION_FAILED, "展示名");
        if (muteReason != null && muteReason.length() > MUTE_REASON_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("禁言原因 长度不得超过 " + MUTE_REASON_MAX_LENGTH);
        }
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
        // 到期时刻只能挂在封禁态上：ACTIVE 账号带 banned_until 会让"到底封没封"出现两个答案。
        if (status != AccountStatus.DISABLED && bannedUntil != null) {
            throw new IllegalStateException("只有封禁账号可以记录封禁到期时刻");
        }
        // 理由与到期必须成对：留一条"有原因无到期"或反过来的悬挂事实，读路径无法解释。
        if ((mutedUntil == null) != (muteReason == null)) {
            throw new IllegalStateException("禁言到期时刻与原因必须同时存在或同时为空");
        }
    }

    public static Account register(PublicId accountId,
                                   PublicId credentialId,
                                   long tenantId,
                                   String displayName,
                                   Instant now) {
        Objects.requireNonNull(now, "now");
        return new Account(accountId, credentialId, tenantId, displayName.trim(), AccountStatus.ACTIVE,
                null, null, now, now, null, null, null, null, null, null, null, 1L);
    }

    /** 永久封禁：必须有操作者与原因，缺一不可——审计要能回答"谁以什么理由封的"。 */
    public Account disable(PublicId operatorId, String reason, Instant now) {
        return disableUntil(operatorId, reason, null, now);
    }

    /**
     * 限时封禁：{@code until} 为空等同永久；非空必须晚于当前时刻。
     *
     * <p>到期后由读路径 {@link #effectiveStatus(Instant)} 立即放行，批量任务再把
     * {@code DISABLED → ACTIVE} 落库；不依赖任务准时，也不让"到点了但任务没跑"继续拦人。
     */
    public Account disableUntil(PublicId operatorId, String reason, Instant until, Instant now) {
        requireOperatorAndReason(operatorId, reason, "封禁");
        Objects.requireNonNull(now, "now");
        DomainGuard.requireState(effectiveStatus(now) == AccountStatus.ACTIVE, ErrorCode.CONFLICT,
                "只有正常账号可被封禁，当前状态 " + status);
        if (until != null) {
            DomainGuard.requireState(until.isAfter(now), ErrorCode.VALIDATION_FAILED,
                    "封禁到期时刻必须晚于当前时刻");
        }
        return copyStatus(status, AccountStatus.DISABLED, operatorId, reason.trim(), until, now);
    }

    public Account enable(PublicId operatorId, String reason, Instant now) {
        requireOperatorAndReason(operatorId, reason, "解封");
        DomainGuard.requireState(status == AccountStatus.DISABLED, ErrorCode.CONFLICT,
                "只有被封禁的账号可解封，当前状态 " + status);
        return copyStatus(status, AccountStatus.ACTIVE, operatorId, reason.trim(), null, now);
    }

    /** 封禁到期由系统自动解封：不要求管理员身份，审计用系统操作者另记。 */
    public Account expireBan(Instant now) {
        Objects.requireNonNull(now, "now");
        DomainGuard.requireState(status == AccountStatus.DISABLED && bannedUntil != null
                        && !bannedUntil.isAfter(now), ErrorCode.CONFLICT,
                "只有已到期的限时封禁可自动解封");
        return copyStatus(status, AccountStatus.ACTIVE, null, "封禁到期自动解封", null, now);
    }

    /**
     * 禁言：只压发内容能力，不动 status。{@code until} 为远期时刻即"永久禁言"
     * （应用层把 durationMinutes=0 折算成远期时刻，本聚合不感知"永久"这个布尔）。
     * 理由必填——审计要能回答"谁以什么理由禁了谁多久"。
     */
    public Account mute(PublicId operatorId, String reason, Instant until, Instant now) {
        Objects.requireNonNull(operatorId, "禁言操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "禁言原因");
        Objects.requireNonNull(until, "禁言到期时刻");
        DomainGuard.requireState(!until.isBefore(now), ErrorCode.VALIDATION_FAILED,
                "禁言到期时刻必须晚于当前时刻");
        return new Account(accountId, credentialId, tenantId, displayName, status,
                mfaSecretRef, mfaBoundAt, createdAt, now, lastLoginAt, statusChangedBy, statusReason,
                bannedUntil, retentionUntil, until, reason.trim(), version + 1);
    }

    /** 解禁：清空到期与理由两列。与封禁不同，解禁本身不要求"必须在禁言中"——幂等空转更安全。 */
    public Account unmute(PublicId operatorId, String reason, Instant now) {
        Objects.requireNonNull(operatorId, "解禁操作者");
        // 解禁原因可空（管理员主动澄清"误判"），但留痕仍要求非空文本进入审计行。
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "解禁原因");
        return new Account(accountId, credentialId, tenantId, displayName, status,
                mfaSecretRef, mfaBoundAt, createdAt, now, lastLoginAt, statusChangedBy, statusReason,
                bannedUntil, retentionUntil, null, null, version + 1);
    }

    /** 当前是否处于禁言期（到期时刻晚于 now）。 */
    public boolean mutedNow(Instant now) {
        Objects.requireNonNull(now, "now");
        return mutedUntil != null && mutedUntil.isAfter(now);
    }

    /** 发内容前置闸：禁言中抛 ACCOUNT_MUTED，文案带剩余时长。 */
    public void requireNotMuted(Instant now) {
        if (mutedNow(now)) {
            long minutes = Duration.between(now, mutedUntil).toMinutes();
            String remaining = minutes >= 60
                    ? (minutes / 60) + " 小时"
                    : Math.max(minutes, 1) + " 分钟";
            throw ErrorCode.ACCOUNT_MUTED.of("您已被禁言，剩余时间：" + remaining
                    + (muteReason == null ? "" : "（原因：" + muteReason + "）"));
        }
    }

    /**
     * 注销（软删）。
     *
     * <p>只留墓碑：账本、订单、审核记录必须继续能追溯到这个账号，
     * 所以 {@code retentionUntil} 之前不做物理删除，本类也不提供 hardDelete 入口。
     */
    public Account markDeleted(PublicId operatorId, String reason, Instant now, Duration retention) {
        requireOperatorAndReason(operatorId, reason, "注销");
        Objects.requireNonNull(retention, "retention");
        DomainGuard.requireState(status != AccountStatus.DELETED, ErrorCode.CONFLICT, "账号已注销");
        Instant retentionUntil = now.plus(retention);
        return new Account(accountId, credentialId, tenantId, displayName, AccountStatus.DELETED,
                null, null, createdAt, now, lastLoginAt, operatorId, reason.trim(), null, retentionUntil,
                mutedUntil, muteReason, version + 1);
    }

    public Account rename(String newDisplayName, Instant now) {
        return new Account(accountId, credentialId, tenantId,
                DomainGuard.requireNotNull(newDisplayName, ErrorCode.VALIDATION_FAILED, "展示名").trim(),
                status, mfaSecretRef, mfaBoundAt, createdAt, Objects.requireNonNull(now, "now"),
                lastLoginAt, statusChangedBy, statusReason, bannedUntil, retentionUntil, mutedUntil, muteReason,
                version + 1);
    }

    public Account recordSuccessfulLogin(Instant now) {
        return new Account(accountId, credentialId, tenantId, displayName, status,
                mfaSecretRef, mfaBoundAt, createdAt, now, now, statusChangedBy, statusReason, bannedUntil,
                retentionUntil, mutedUntil, muteReason, version + 1);
    }

    /** 管理员 MFA 绑定：已绑定再绑定一律拒绝，防止悄悄替换密钥绕过二次确认。 */
    public Account bindMfa(String secretRef, Instant now) {
        DomainGuard.requireText(secretRef, ErrorCode.VALIDATION_FAILED, "MFA 密钥引用");
        DomainGuard.requireState(!mfaEnrolled(), ErrorCode.CONFLICT, "管理员已绑定 MFA，如需更换请先撤销");
        return new Account(accountId, credentialId, tenantId, displayName, status,
                secretRef, now, createdAt, now, lastLoginAt, statusChangedBy, statusReason, bannedUntil,
                retentionUntil, mutedUntil, muteReason, version + 1);
    }

    public Account revokeMfa(PublicId operatorId, String reason, Instant now) {
        requireOperatorAndReason(operatorId, reason, "撤销 MFA");
        DomainGuard.requireState(mfaEnrolled(), ErrorCode.CONFLICT, "管理员尚未绑定 MFA");
        return new Account(accountId, credentialId, tenantId, displayName, status,
                null, null, createdAt, now, lastLoginAt, statusChangedBy, statusReason, bannedUntil,
                retentionUntil, mutedUntil, muteReason, version + 1);
    }

    public boolean mfaEnrolled() {
        return mfaSecretRef != null && !mfaSecretRef.isBlank();
    }

    /**
     * 读路径的有效状态：限时封禁到期即当 ACTIVE，不依赖自动解封任务是否已经跑过。
     *
     * <p>任务负责把 {@code status} 落成 ACTIVE（让管理端列表与审计看到干净事实）；
     * 登录/刷令牌这类高频路径直接按本方法判定，任务延迟不会让已到期的用户继续被拦。
     */
    public AccountStatus effectiveStatus(Instant now) {
        Objects.requireNonNull(now, "now");
        if (status == AccountStatus.DISABLED && bannedUntil != null && !bannedUntil.isAfter(now)) {
            return AccountStatus.ACTIVE;
        }
        return status;
    }

    /** 当前是否处于封禁期：永久封禁恒 true，限时封禁按到期时刻判定。 */
    public boolean bannedNow(Instant now) {
        Objects.requireNonNull(now, "now");
        return status == AccountStatus.DISABLED && (bannedUntil == null || bannedUntil.isAfter(now));
    }

    /** 兼容旧调用：没有时钟时按当前墙钟判定，生产路径应显式传服务时钟。 */
    public void requireActive() {
        requireActive(Instant.now());
    }

    public void requireActive(Instant now) {
        DomainGuard.requireState(status != AccountStatus.DELETED, ErrorCode.AUTH_TOKEN_REVOKED,
                "账号已注销，会话不再有效");
        DomainGuard.requireState(effectiveStatus(now).loginAllowed(), ErrorCode.ACCOUNT_DISABLED,
                "账号已被封禁：" + (statusReason == null ? "详见管理端" : statusReason));
    }

    public boolean belongsTo(long candidateTenantId) {
        return tenantId == candidateTenantId;
    }

    /** 展示用：不含任何凭据引用与密钥引用。 */
    public String safeDescription() {
        return "账号 " + accountId + " " + status;
    }

    private Account copyStatus(AccountStatus expected, AccountStatus next, PublicId operatorId,
                               String reason, Instant bannedUntil, Instant now) {
        if (status != expected) {
            throw new IllegalStateException("账号状态迁移前置不满足: " + status + " != " + expected);
        }
        return new Account(accountId, credentialId, tenantId, displayName, next,
                mfaSecretRef, mfaBoundAt, createdAt, Objects.requireNonNull(now, "now"), lastLoginAt,
                operatorId, reason, bannedUntil, retentionUntil, mutedUntil, muteReason, version + 1);
    }

    private static void requireOperatorAndReason(PublicId operatorId, String reason, String action) {
        DomainGuard.requireNotNull(operatorId, ErrorCode.VALIDATION_FAILED, action + "操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, action + "原因");
    }

    @Override
    public String toString() {
        // 刻意不打印 credentialId 之外的敏感引用：日志里出现密钥引用会让人误以为可以据此复原凭据。
        return "Account{" + accountId + ", tenant=" + tenantId + ", status=" + status
                + (bannedUntil == null ? "" : ", bannedUntil=" + bannedUntil)
                + (mutedUntil == null ? "" : ", mutedUntil=" + mutedUntil) + ", v" + version + '}';
    }
}
