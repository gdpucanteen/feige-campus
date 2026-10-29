package com.feige.v2.identity.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.LoginLockPolicySource;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.OtpPort;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 管理员二次因子门禁。
 *
 * <p>规则：任何 {@link HighRiskAction} 在业务写之前必须先过 {@link #requireSecondFactor}；
 * 未绑定 MFA 的管理员一律 {@link ErrorCode#AUTH_MFA_REQUIRED}（不是"降级放行"）。
 * 依据是"改策略/强制退款/封禁/审核"这四类动作的错误成本远高于一次输入的摩擦，
 * 而且它们是撞库拿到管理员口令后唯一有价值的操作。
 *
 * <p>门禁放在身份上下文、由 web 适配层在各用例入口调用：其它业务上下文不得直接依赖本类
 * （ArchUnit 禁止跨上下文实现依赖），资金侧的高风险动作通过自己的入口转进来。
 */
public class AdminMfaService {

    private final AccountRepository accounts;
    private final CredentialRepository credentials;
    private final PasswordVerifier verifier;
    private final OtpPort otp;
    private final AuditTrailPort audit;
    private final TimeProvider time;
    private final Duration enrollmentTtl;
    /** 二次因子失败预算：与登录口令共用 principal_login_state（多实例共享、重启不归零）。 */
    private final LoginStateRepository loginStates;
    private final LoginLockPolicy lockPolicy;
    /** 动态锁定策略源（V88）：默认回落构造期固定策略，接库后由引导配置换读库缓存源。 */
    private volatile LoginLockPolicySource lockPolicySource;

    public AdminMfaService(AccountRepository accounts,
                           CredentialRepository credentials,
                           PasswordVerifier verifier,
                           OtpPort otp,
                           AuditTrailPort audit,
                           TimeProvider time,
                           Duration enrollmentTtl,
                           LoginStateRepository loginStates,
                           LoginLockPolicy lockPolicy) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.otp = Objects.requireNonNull(otp, "otp");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
        this.enrollmentTtl = Objects.requireNonNull(enrollmentTtl, "enrollmentTtl");
        this.loginStates = Objects.requireNonNull(loginStates, "loginStates");
        this.lockPolicy = Objects.requireNonNull(lockPolicy, "lockPolicy");
        this.lockPolicySource = LoginLockPolicySource.fixed(lockPolicy);
    }

    /** 注入动态锁定策略源；未调用时按构造期固定策略走（与改造前逐字一致）。 */
    public void setLockPolicySource(LoginLockPolicySource lockPolicySource) {
        this.lockPolicySource = Objects.requireNonNull(lockPolicySource, "lockPolicySource");
    }

    private LoginLockPolicy currentLockPolicy() {
        LoginLockPolicySource source = this.lockPolicySource;
        return source == null ? lockPolicy : source.current();
    }

    /**
     * @param otpCode 客户端本次提交的一次性码；缺失按"未绑定"同等处理，不给可枚举的差异
     */
    public void requireSecondFactor(ActiveTenant actor, RequestContext ctx, HighRiskAction action, String otpCode) {
        Objects.requireNonNull(action, "action");
        Instant now = time.now();
        DomainGuard.requireState(actor.isAdmin(), ErrorCode.ACCESS_DENIED,
                action + " 属高风险动作，非管理员不得进入二次因子判定");
        Account account = loadAccount(actor.actorId());
        if (!account.mfaEnrolled()) {
            audit.deny(actor, "mfa." + action.name(), "account", actor.actorId().value(),
                    "管理员未绑定 MFA，高风险动作被拒绝", now, ctx.traceId());
            throw ErrorCode.AUTH_MFA_REQUIRED.of("管理员必须先绑定 MFA 才能执行 " + action.name());
        }
        // 6 位 TOTP 是在线可爆破空间，而本方法是高风险动作的唯一二次因子闸：
        // 失败预算与登录口令同一套持久化锁定（principal_login_state，多实例共享、重启不归零），
        // 锁定预检直接短路、不再消耗验码调用（fullaudit-20261006 D-FA-021）。
        LoginLockPolicy lockPolicy = currentLockPolicy();
        if (loginStates.findByAccount(account.accountId())
                .map(state -> state.isLockedAt(now))
                .orElse(false)) {
            audit.deny(actor, "mfa." + action.name(), "account", actor.actorId().value(),
                    "MFA 校验码连续失败达到 " + lockPolicy.maxFailedAttempts() + " 次，临时锁定", now, ctx.traceId());
            throw ErrorCode.AUTH_MFA_INVALID.of("MFA 校验码连续错误次数过多，已临时锁定，请稍后重试");
        }
        if (otpCode == null || otpCode.isBlank()) {
            audit.deny(actor, "mfa." + action.name(), "account", actor.actorId().value(),
                    "缺少一次性校验码", now, ctx.traceId());
            throw ErrorCode.AUTH_MFA_REQUIRED.of("执行 " + action.name() + " 需要 MFA 校验码");
        }
        if (!otp.verify(account.mfaSecretRef(), otpCode, now)) {
            loginStates.recordFailure(account.accountId(), account.tenantId(), lockPolicy, now);
            audit.deny(actor, "mfa." + action.name(), "account", actor.actorId().value(),
                    "MFA 校验码错误", now, ctx.traceId());
            throw ErrorCode.AUTH_MFA_INVALID.of("MFA 校验码不正确或已使用");
        }
        loginStates.resetOnSuccess(account.accountId());
        audit.allow(actor, "mfa." + action.name(), "account", actor.actorId().value(),
                "二次因子通过", now, ctx.traceId());
    }

    public boolean enrolled(ActiveTenant actor) {
        return loadAccount(actor.actorId()).mfaEnrolled();
    }

    /**
     * 第一步：领取绑定票据。票据只在此返回一次，含 provisioning URI（等价于共享密钥）。
     *
     * <p>必须再验当前口令：只凭 access token 就能绑定攻击者自己的 TOTP，会把"令牌被盗"
     * 升级成"永久 MFA 接管"（之后封禁/退款/授权都能过二次因子）。
     */
    public EnrollmentView startEnrollment(ActiveTenant actor, RequestContext ctx, String currentPassword) {
        Instant now = time.now();
        DomainGuard.requireState(actor.isAdmin(), ErrorCode.ACCESS_DENIED, "仅管理员可绑定 MFA");
        DomainGuard.requireText(currentPassword, ErrorCode.VALIDATION_FAILED, "绑定 MFA 需要当前口令");
        Account account = loadAccount(actor.actorId());
        DomainGuard.requireState(!account.mfaEnrolled(), ErrorCode.CONFLICT, "已绑定 MFA，请先撤销再重新绑定");
        var credential = credentials.findByAccountId(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号缺少登录凭据"));
        if (!verifier.matches(currentPassword, credential.passwordDigest())) {
            loginStates.recordFailure(actor.actorId(), actor.tenantId(), currentLockPolicy(), now);
            audit.deny(actor, "mfa.enrollment.start", "account", actor.actorId().value(),
                    "绑定 MFA 时当前口令错误", now, ctx.traceId());
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("当前密码不正确");
        }
        OtpPort.Enrollment enrollment = otp.begin(actor.actorId(), actor.tenantId(), "feige-campus-admin", now,
                enrollmentTtl);
        audit.allow(actor, "mfa.enrollment.start", "account", actor.actorId().value(),
                "领取绑定票据", now, ctx.traceId());
        return new EnrollmentView(enrollment.secretRef(), enrollment.provisioningUri(), enrollment.expiresAt());
    }

    /** 第二步：用一个正确校验码确认绑定；票据过期或已被消费一律失败。 */
    public Account confirmEnrollment(ActiveTenant actor, RequestContext ctx, ConfirmCommand cmd) {
        Instant now = time.now();
        DomainGuard.requireText(cmd.secretRef(), ErrorCode.VALIDATION_FAILED, "绑定票据");
        DomainGuard.requireText(cmd.code(), ErrorCode.VALIDATION_FAILED, "MFA 校验码");
        Account account = loadAccount(actor.actorId());
        DomainGuard.requireState(!account.mfaEnrolled(), ErrorCode.CONFLICT, "账号已绑定 MFA");
        if (!otp.pendingTicketValid(cmd.secretRef(), actor.actorId(), now)) {
            audit.deny(actor, "mfa.enrollment.confirm", "account", actor.actorId().value(),
                    "绑定票据过期或与账号不匹配", now, ctx.traceId());
            throw ErrorCode.CONFLICT.of("绑定票据已失效，请重新发起绑定");
        }
        if (!otp.verify(cmd.secretRef(), cmd.code(), now)) {
            audit.deny(actor, "mfa.enrollment.confirm", "account", actor.actorId().value(),
                    "校验码错误，绑定未生效", now, ctx.traceId());
            throw ErrorCode.AUTH_MFA_INVALID.of("校验码不正确，MFA 未绑定");
        }
        otp.confirmBinding(cmd.secretRef(), actor.actorId());
        Account bound = account.bindMfa(cmd.secretRef(), now);
        Account saved = accounts.update(bound, account.version());
        audit.allow(actor, "mfa.enrollment.confirm", "account", actor.actorId().value(),
                "MFA 绑定生效", now, ctx.traceId());
        return saved;
    }

    /**
     * 撤销绑定：本人必须带当前校验码（否则"丢了手机就顺手关掉 MFA"），
     * 代他人撤销只允许平台管理员，并同样过二次因子。
     */
    public Account revokeEnrollment(ActiveTenant actor, RequestContext ctx, RevokeCommand cmd) {
        Instant now = time.now();
        DomainGuard.requireText(cmd.reason(), ErrorCode.VALIDATION_FAILED, "撤销原因");
        boolean self = actor.actorId().equals(cmd.targetAccountId());
        if (!self) {
            DomainGuard.requireState(actor.isPlatformAdmin(), ErrorCode.ACCESS_DENIED, "只有平台管理员可代撤销 MFA");
            requireSecondFactor(actor, ctx, HighRiskAction.ROLE_GRANT, cmd.otpCode());
        }
        Account target = loadAccount(cmd.targetAccountId());
        if (self) {
            DomainGuard.requireState(otp.verify(target.mfaSecretRef(), cmd.otpCode(), now),
                    ErrorCode.AUTH_MFA_INVALID, "撤销 MFA 需要当前有效的校验码");
        }
        Account revoked = target.revokeMfa(actor.actorId(), cmd.reason(), now);
        otp.invalidate(target.mfaSecretRef(), cmd.reason());
        Account saved = accounts.update(revoked, target.version());
        audit.allow(actor, "mfa.revoke", "account", cmd.targetAccountId().value(), cmd.reason(), now, ctx.traceId());
        return saved;
    }

    private Account loadAccount(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return accounts.findById(accountId).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
    }

    public record ConfirmCommand(String secretRef, String code) {
    }

    public record RevokeCommand(PublicId targetAccountId, String reason, String otpCode) {

        public RevokeCommand {
            Objects.requireNonNull(targetAccountId, "targetAccountId");
        }
    }

    /** 绑定票据视图：只在响应里出现一次，日志/审计不得复制它。 */
    public record EnrollmentView(String secretRef, String provisioningUri, Instant expiresAt) {

        public EnrollmentView {
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        @Override
        public String toString() {
            return "EnrollmentView{secretRef=" + secretRef + ", provisioningUri=***, expiresAt=" + expiresAt + '}';
        }
    }
}
