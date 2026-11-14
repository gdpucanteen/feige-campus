package com.feige.v2.identity.application;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.IdentityApplicationService.AccountDetail;
import com.feige.v2.identity.application.IdentityApplicationService.AdminCredentialReset;
import com.feige.v2.identity.application.IdentityApplicationService.AdminResetCredentialCommand;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.MuteCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RevokeSessionsCommand;
import com.feige.v2.identity.application.IdentityApplicationService.SessionRevocation;
import com.feige.v2.identity.application.IdentityApplicationService.UnbanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.UnmuteCommand;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 管理端身份处置写路径（R-14 第五刀：从 {@link IdentityApplicationService} 抽出）。
 *
 * <p>会话全清、凭据重置、封禁/解封、禁言/解禁、账号详情；MFA 二次因子、管理员/跨校判定、
 * 拒绝审计与异常码逐行迁移。
 *
 * <p><b>事务边界（BUG-02 修复，2026-10-22）</b>：{@link #revokeAllSessionsOf}、
 * {@link #adminResetCredential}、{@link #banAccount} 的三/二步写
 * （状态行 → 会话撤销 → 动作审计）经 {@link IdentityServiceSupport#inTransaction} 同事务提交，
 * 撤销失败不会留下"密码/封禁已生效、旧 refresh 仍可轮换、审计缺行"的半完成状态。
 * 边界只包写阶段：MFA 门禁失败计数、DENIED 审计与跨校拒绝审计在边界外——它们必须在动作被拒后
 * 仍然持久化（D-FA-021 的失败预算与攻击面探测信号）。异常码/返回值语义不变。
 */
final class AdminIdentityOpsService {

    /** 永久禁言的远期折算：100 年。判定仍按 muted_until.isAfter(now)，到不了但语义清楚。 */
    private static final long PERMANENT_MUTE_SECONDS = 100L * 365 * 24 * 60 * 60;

    private final IdentityServiceSupport support;

    AdminIdentityOpsService(IdentityServiceSupport support) {
        this.support = Objects.requireNonNull(support, "support");
    }

    /**
     * 吊销某个账号的<b>全部</b>设备会话（契约 {@code POST /admin/users} 的 {@code REVOKE_SESSIONS}）。
     *
     * <p>与 {@code revokeDeviceSession} 的分工是刻意的：那条按会话族吊销（一次一台设备，
     * 对应用户自己点的"退出这台设备"），本条是"这个账号当前的登录态全清"——被盗号、设备遗失、
     * 内部账号交接这类场景要的是后者，逐族点既慢也留不住"谁在什么时候清了谁的登录态"这条事实。
     *
     * <p>返回的撤销条数照旧<b>不参与判定</b>：账号本来就可能没有活跃会话，0 不是失败信号
     * （与 {@link #banAccount} 同一口径）。结果里带上目标账号与它所在的学校，是为了让交付面的回执
     * 写<b>目标</b>的租户——平台管理员跨校处置时，目标学校与操作者学校不相等。
     */
    public SessionRevocation revokeAllSessionsOf(ActiveTenant admin, RequestContext ctx,
                                                 RevokeSessionsCommand cmd) {
        Objects.requireNonNull(cmd, "cmd");
        Instant now = support.time.now();
        support.adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.SESSION_REVOCATION, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "会话吊销",
                "identity.session.revoke_all", now);
        // 门禁/目标定位的拒绝审计已在边界外落库；这里只把"撤销 + 动作审计"作为同一工作单元提交，
        // 撤销失败时审计也不会留一条"已完成"的假事实（BUG-02）。
        return support.inTransaction(() -> {
            int revoked = support.tokenIssuer.revokeAllForAccount(target.accountId(), admin.actorId(),
                    com.feige.v2.identity.domain.RevocationReason.ADMIN_REVOKE);
            support.audit.allow(admin, "identity.session.revoke_all", "account", target.accountId().value(),
                    cmd.reason() + "；撤销 " + revoked + " 条会话", now, ctx.traceId());
            return new SessionRevocation(target.accountId(), target.tenantId(), revoked);
        });
    }

    /**
     * 管理员重置目标账号的登录凭据（契约 {@code POST /admin/users} 的 {@code RESET_CREDENTIAL}）。
     *
     * <p>与 {@code changePassword} 的分工是刻意的：那条要求 {@code currentPassword}（本人自助），
     * 本条服务"用户被锁在账号外面"的场景——管理员过 MFA 二次因子后，由服务端生成一次性临时密码
     * 替换旧凭据。三条不变量：
     * <ol>
     *   <li><b>临时密码只在返回值里出现一次</b>：调用方（交付层）负责经 SMS 渠道投递一次，
     *       本类绝不把它写进审计、日志或事件（{@code audit} 的 reason 只记事实与撤销条数）；</li>
     *   <li><b>提交后不可回滚</b>：旧 {@code passwordDigest} 被覆盖、{@code passwordVersion} 递增
     *       （存量 access 令牌下次校验即失效）、全部设备会话按 {@code PASSWORD_ROTATED}
     *       撤销——调用方投递失败也只能重新发起一次重置，不存在"恢复旧密码"的路径；反向地，任一后置写（会话撤销/审计）失败时整笔重置回滚，不会留下"密码已换但会话还活着"的半程（BUG-02）；</li>
     *   <li><b>临时密码满足与自助改密同一条策略</b>：生成后过 {@code requireAcceptablePassword}
     *       （长度边界、含字母与数字、不等于登录名），落库前经 {@link com.feige.v2.identity.port.PasswordHasher}
     *       做 BCrypt。</li>
     * </ol>
     *
     * <p>权限与目标定位复用 {@code requireManagedTarget}：同校管理员可处置本校账号，跨校只放行
     * 平台管理员；目标不存在 404、对自己下手 403、跨校越权 403（并落 DENIED 审计）。
     *
     * @return 携带一次性临时密码的结果；交付层投递完成后即丢弃，不得持久化
     */
    public AdminCredentialReset adminResetCredential(ActiveTenant admin, RequestContext ctx,
                                                     AdminResetCredentialCommand cmd) {
        Instant now = support.time.now();
        support.adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.CREDENTIAL_RESET, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "凭据重置",
                "identity.credential.admin_reset", now);
        Credential credential = support.credentials.findByAccountId(target.accountId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号缺少登录凭据"));
        String temporaryPassword = TemporaryPasswords.generate(IdentityServiceSupport.RANDOM);
        support.requireAcceptablePassword(temporaryPassword, credential.identifier());
        // 摘要计算（BCrypt）放在事务外：它是纯 CPU 工作，不应占用数据库连接；落库与撤销同事务。
        Credential rotated = credential.rotatePassword(support.hasher.hash(temporaryPassword), admin.actorId(), now);
        // 全部设备会话（不分族）一起撤销：旧 refresh 即使未过期也不再可用；存量 access 令牌由
        // passwordVersion 递增在下次校验时判死，双保险缺一不可。
        // 凭据轮换、会话撤销、动作审计同一工作单元：撤销失败时密码不得被改掉（BUG-02）。
        return support.inTransaction(() -> {
            Credential stored = support.credentials.update(rotated, credential.version());
            int revokedSessions = support.tokenIssuer.revokeAllForAccount(target.accountId(), admin.actorId(),
                    com.feige.v2.identity.domain.RevocationReason.PASSWORD_ROTATED);
            support.audit.allow(admin, "identity.credential.admin_reset", "credential",
                    credential.credentialId().value(),
                    cmd.reason() + "；临时密码已生成（只经短信投递一次，不入审计），撤销会话 "
                            + revokedSessions + " 条",
                    now, ctx.traceId());
            return new AdminCredentialReset(target.accountId(), target.tenantId(), stored.credentialId(),
                    stored.passwordVersion(), temporaryPassword, revokedSessions, now);
        });
    }

    public Account banAccount(ActiveTenant admin, RequestContext ctx, BanCommand cmd) {
        Instant now = support.time.now();
        support.adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_BAN, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "封禁/解封",
                "identity.account.ban", now);
        DomainGuard.requireState(!target.bannedNow(now), ErrorCode.CONFLICT,
                "账号已处于封禁状态");
        Instant until = cmd.durationMinutes() != null && cmd.durationMinutes() > 0
                ? now.plusSeconds(cmd.durationMinutes() * 60L) : null;
        Account banned = target.disableUntil(admin.actorId(), cmd.reason(), until, now);
        // 状态行与会话撤销、动作审计同一工作单元：撤销失败时"已封禁但旧 refresh 仍可轮换"的
        // 半完成状态不会落库（BUG-02）。撤销条数刻意不接：账号本来就可能没有活跃会话，0 不是失败信号。
        return support.inTransaction(() -> {
            Account saved = support.accounts.update(banned, target.version());
            support.tokenIssuer.revokeAllForAccount(saved.accountId(), admin.actorId(),
                    com.feige.v2.identity.domain.RevocationReason.ACCOUNT_BANNED);
            support.audit.allow(admin, "identity.account.ban", "account", saved.accountId().value(),
                    cmd.reason() + (until == null ? "；永久封禁" : "；至 " + until), now, ctx.traceId());
            return saved;
        });
    }

    public Account unbanAccount(ActiveTenant admin, RequestContext ctx, UnbanCommand cmd) {
        Instant now = support.time.now();
        support.adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_BAN, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "封禁/解封",
                "identity.account.ban", now);
        DomainGuard.requireState(target.status() == AccountStatus.DISABLED, ErrorCode.CONFLICT, "账号未被封禁");
        Account unbanned = support.accounts.update(target.enable(admin.actorId(), cmd.reason(), now), target.version());
        support.audit.allow(admin, "identity.account.unban", "account", unbanned.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return unbanned;
    }

    /**
     * 限时封禁到期自动解封：只处理 {@code DISABLED + banned_until <= now}，每批上限 100。
     *
     * <p>读路径已用 {@link Account#effectiveStatus(Instant)} 立即放行，本任务只负责把状态落干净：
     * 管理端列表、审计与"当前是否封禁"都读同一列，不依赖任务准时。CAS 冲突说明别的写已经动过这行，
     * 留给下一轮，不在这里重试覆盖。
     */
    public int liftExpiredBans(Instant now) {
        int lifted = 0;
        List<Account> due = support.accounts.findExpiredBans(now, 100);
        for (Account target : due) {
            try {
                Account unbanned = support.accounts.update(target.expireBan(now), target.version());
                support.audit.recordSystem("封禁到期任务", unbanned.tenantId(),
                        "identity.account.ban.expire", "account", unbanned.accountId().value(),
                        "封禁到期自动解封", now, null,
                        com.feige.v2.identity.port.AuditTrailPort.Outcome.ALLOWED);
                lifted++;
            } catch (V2Exception ex) {
                if (ex.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                    throw ex;
                }
            }
        }
        return lifted;
    }

    /**
     * 禁言：只压发内容能力（发帖/评论/点赞/私信），不动登录与 status。
     *
     * <p>{@code durationMinutes=0} 视为永久禁言，折算成远期时刻（100 年）——表层只有一个可空
     * {@code muted_until}，不引入永久布尔。与封禁同口径要求 MFA 二次因子、必填理由、不能对自己下手、
     * 跨校需平台管理员；审计动作码 {@code identity.account.mute}。
     */
    public Account muteAccount(ActiveTenant admin, RequestContext ctx, MuteCommand cmd) {
        Instant now = support.time.now();
        support.adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_MUTE, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "禁言/解禁",
                "identity.account.mute", now);
        Instant until = cmd.durationMinutes() != null && cmd.durationMinutes() > 0
                ? now.plusSeconds(cmd.durationMinutes() * 60L)
                : now.plusSeconds(PERMANENT_MUTE_SECONDS);
        Account muted = support.accounts.update(target.mute(admin.actorId(), cmd.reason(), until, now),
                target.version());
        support.audit.allow(admin, "identity.account.mute", "account", muted.accountId().value(),
                cmd.reason() + "；至 " + until, now, ctx.traceId());
        return muted;
    }

    /** 解禁：清空 muted_until/mute_reason；不要求"当前必须在禁言中"，幂等空转更安全。 */
    public Account unmuteAccount(ActiveTenant admin, RequestContext ctx, UnmuteCommand cmd) {
        Instant now = support.time.now();
        support.adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_MUTE, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "禁言/解禁",
                "identity.account.mute", now);
        Account unmuted = support.accounts.update(target.unmute(admin.actorId(), cmd.reason(), now), target.version());
        support.audit.allow(admin, "identity.account.unmute", "account", unmuted.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return unmuted;
    }

    /**
     * 管理端账号详情：返回封禁/禁言状态、原因、注册与最后活跃时间。
     *
     * <p>读路径同样收窄租户：校级管理员只能看本校账号，跨校需平台管理员；看自己不拦
     * （与 {@code requireManagedTarget} 不同，那里是"不能对自己下手"的写保护）。
     */
    public AccountDetail adminAccountDetail(ActiveTenant admin, PublicId accountId) {
        Instant now = support.time.now();
        DomainGuard.requireNotNull(accountId, ErrorCode.VALIDATION_FAILED, "目标账号");
        Account target = support.accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        if (!admin.isPlatformAdmin() && target.tenantId() != admin.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能查看本校账号");
        }
        // 角色取"该校生效关系"（MembershipSelection 的确定性次序），与登录装配同一条真源；
        // 普通学生账号通常没有关系行 → role 为 null，前端显示"普通用户"由 UI 决定，服务端不编造。
        String role = MembershipSelection
                .select(support.memberships.findAllByAccountAndTenant(target.accountId(), target.tenantId()))
                .map(membership -> membership.role().name())
                .orElse(null);
        return new AccountDetail(target.accountId(), target.tenantId(), target.displayName(),
                target.bannedNow(now), target.statusReason(), target.bannedUntil(),
                target.mutedUntil(), target.muteReason(), target.createdAt(), target.lastLoginAt(),
                target.mutedNow(now), role);
    }

    /**
     * 管理员代他人处置时的目标定位：三条都是既有规则，只是原先把"封禁"字样写死在里面。
     *
     * @param verb        出现在拒绝信息里的动作名（"封禁/解封"、"会话吊销"…）
     * @param auditAction 被拒时写进身份侧审计的动作码
     */
    private Account requireManagedTarget(ActiveTenant admin, RequestContext ctx, PublicId targetAccountId,
                                         String verb, String auditAction, Instant now) {
        DomainGuard.requireNotNull(targetAccountId, ErrorCode.VALIDATION_FAILED, "目标账号");
        DomainGuard.requireState(!admin.actorId().equals(targetAccountId), ErrorCode.ACCESS_DENIED,
                "不能对自己的账号执行" + verb);
        Account target = support.accounts.findById(targetAccountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        // 已注销（DELETED）账号是匿名化墓碑（CP-03）：PII 已被 tombstone 覆写，任何管理处置
        // （凭据重置/封禁/禁言/会话吊销）都会把真实数据重新烙回墓碑——匿名化承诺就此失效。
        // 登录本身已被 status 拦死，墓碑不需要也不会接受任何管理动作。
        if (target.status() == AccountStatus.DELETED) {
            support.audit.deny(admin, auditAction, "account", targetAccountId.value(),
                    "目标账号已注销并完成匿名化（墓碑），管理处置被拒", now, ctx.traceId());
            throw ErrorCode.CONFLICT.of("目标账号已注销，不可执行" + verb);
        }
        if (!admin.isPlatformAdmin() && target.tenantId() != admin.tenantId()) {
            support.audit.deny(admin, auditAction, "account", targetAccountId.value(),
                    "跨校" + verb + "需平台管理员", now, ctx.traceId());
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能处置本校账号");
        }
        return target;
    }

    /** 一次性临时密码生成器：SecureRandom、16 字符、必含大小写、数字与特殊字符（≈95 bit 熵）。 */
    private static final class TemporaryPasswords {

        private static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        private static final String LOWER = "abcdefghijklmnopqrstuvwxyz";
        private static final String DIGITS = "0123456789";
        /** 特殊字符集：任何一档 {@code password_require_special_char} 打开时都必须满足。 */
        private static final String SPECIAL = "!@#$%^&*-_";
        private static final String ALL = UPPER + LOWER + DIGITS + SPECIAL;
        private static final int LENGTH = 16;

        private TemporaryPasswords() {
        }

        /**
         * 先保证四类各至少一位，其余从全字母表取，最后 Fisher–Yates 洗掉"前四位的类别固定"这一模式。
         *
         * <p>为什么要凑满四类：临时密码同样要过 {@code requireAcceptablePassword}，
         * 而组成开关是管理员可开的；少给一类就会让"管理员重置凭据"在开启该开关后永远失败。
         */
        static String generate(SecureRandom random) {
            char[] chosen = new char[LENGTH];
            chosen[0] = UPPER.charAt(random.nextInt(UPPER.length()));
            chosen[1] = LOWER.charAt(random.nextInt(LOWER.length()));
            chosen[2] = DIGITS.charAt(random.nextInt(DIGITS.length()));
            chosen[3] = SPECIAL.charAt(random.nextInt(SPECIAL.length()));
            for (int i = 4; i < LENGTH; i++) {
                chosen[i] = ALL.charAt(random.nextInt(ALL.length()));
            }
            for (int i = LENGTH - 1; i > 0; i--) {
                int swap = random.nextInt(i + 1);
                char exchanged = chosen[i];
                chosen[i] = chosen[swap];
                chosen[swap] = exchanged;
            }
            return new String(chosen);
        }
    }
}
