package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 身份用例：注册、登录、令牌签发与轮换、登出、设备会话、封禁与注销。
 *
 * <p>三条贯穿全部方法的规则：
 * <ol>
 *   <li>时刻一律取自 {@link TimeProvider}，本类不读系统时钟；</li>
 *   <li>安全租户/角色只来自服务端事实（{@link TenantMembership}），命令里的 {@code schoolId}
 *       只是"客户端以为自己在哪个学校"，最多用来写一条 DENIED 审计；</li>
 *   <li>撤销一律落到会话族与关系表，而不是只写令牌黑名单——黑名单会过期、会漏，会话是持久事实。</li>
 * </ol>
 */
public class IdentityApplicationService {

    private final AccountRepository accounts;
    private final CredentialRepository credentials;
    private final TenantMembershipRepository memberships;
    private final SchoolRepository schools;
    private final DeviceSessionRepository sessions;
    private final PasswordHasher hasher;
    private final PasswordVerifier verifier;
    private final TokenIssuer tokens;
    private final SessionTokenIssuer tokenIssuer;
    private final AuditTrailPort audit;
    private final IdempotentRequestLog idempotency;
    private final AdminMfaService adminMfa;
    private final DomainEventFactory ids;
    private final IdentityPolicy policy;
    private final TimeProvider time;

    public IdentityApplicationService(AccountRepository accounts,
                                      CredentialRepository credentials,
                                      TenantMembershipRepository memberships,
                                      SchoolRepository schools,
                                      DeviceSessionRepository sessions,
                                      PasswordHasher hasher,
                                      PasswordVerifier verifier,
                                      TokenIssuer tokens,
                                      SessionTokenIssuer tokenIssuer,
                                      AuditTrailPort audit,
                                      IdempotentRequestLog idempotency,
                                      AdminMfaService adminMfa,
                                      DomainEventFactory ids,
                                      IdentityPolicy policy,
                                      TimeProvider time) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.schools = Objects.requireNonNull(schools, "schools");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.tokens = Objects.requireNonNull(tokens, "tokens");
        this.tokenIssuer = Objects.requireNonNull(tokenIssuer, "tokenIssuer");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.adminMfa = Objects.requireNonNull(adminMfa, "adminMfa");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 注册：只落事实，不签发令牌。
     *
     * <p>依据：注册即登录会绕开失败计数、锁定与后续的设备会话审计，
     * 且注册端点是攻击者最容易批量打的入口，把签发留在登录之后才能统一门禁。
     */
    public RegistrationResult register(RegisterCommand cmd, RequestContext ctx) {
        Instant now = time.now();
        String identifier = Credential.normalize(cmd.identifier());
        requireAcceptablePassword(cmd.password(), identifier);
        String displayName = DomainGuard.requireNotNull(cmd.displayName(), ErrorCode.VALIDATION_FAILED, "展示名")
                .trim();

        String scopedKey = ctx.hasIdempotencyKey() ? ctx.scopedIdempotencyKey(identifier, "identity.register") : null;
        if (scopedKey != null) {
            IdempotentRequestLog.RecordedResult recorded = idempotency.find(scopedKey).orElse(null);
            if (recorded != null) {
                return replayedRegistration(cmd, recorded);
            }
        }

        School school = schools.findBySchoolId(cmd.homeSchoolId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校 " + cmd.homeSchoolId() + " 不存在"));
        school.requireAcceptsWrites();
        if (credentials.identifierTaken(identifier)) {
            // 409 而不是 401：注册是本人发起的动作，需要知道"这个名字被占了"才能继续。
            throw ErrorCode.CONFLICT.of("登录名已被占用");
        }

        PublicId accountId = ids.nextId();
        PublicId credentialId = ids.nextId();
        // 账号必须先落：credential 有 fk_credential_account 指向 account(id)，
        // 反过来插会在真库上抛外键失败（此前被 INSERT IGNORE 咽掉，伪装成"凭据已存在"）。
        // 两个 id 都在上面预先取号，所以调换插入次序不影响任何聚合不变量。
        Account account = accounts.insert(Account.register(accountId, credentialId, school.schoolId(), displayName,
                now));
        Credential credential = credentials.insert(Credential.issue(credentialId, accountId, identifier,
                hasher.hash(cmd.password()), now));
        TenantMembership membership = memberships.insert(TenantMembership.grant(ids.nextId(), accountId,
                school.schoolId(), ActorRole.STUDENT, accountId, now));
        if (scopedKey != null) {
            idempotency.record(scopedKey, cmd.fingerprint(), accountId.value(), now);
        }
        audit.record(new AuditTrailPort.AuditFact(accountId, ActorRole.ANONYMOUS, school.schoolId(),
                "identity.register", "account", accountId.value(), "自注册", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED));
        return new RegistrationResult(account.accountId(), credential.credentialId(), membership.membershipId(),
                account.tenantId(), account.displayName(), false);
    }

    public LoginResult login(LoginCommand cmd, RequestContext ctx) {
        Instant now = time.now();
        String identifier = Credential.normalize(cmd.identifier());
        DeviceDescriptor device = Objects.requireNonNull(cmd.device(), "device");
        Credential credential = credentials.findByIdentifier(identifier).orElse(null);
        if (credential == null) {
            // 假校验：不花这份时间，"用户名不存在"会在响应延迟上直接暴露出来。
            verifier.burnComparableVerificationTime(cmd.password());
            auditSystemDenied(identifier, now, ctx.traceId(), "登录名不存在");
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        Account account = accounts.findById(credential.accountId())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + credential.credentialId()));
        if (cmd.clientClaimedSchoolId() != null && cmd.clientClaimedSchoolId() != account.tenantId()) {
            // 客户端提交的 schoolId 只留下痕迹，绝不参与判定。
            auditSystemDenied(identifier, now, ctx.traceId(),
                    "请求体 schoolId=" + cmd.clientClaimedSchoolId() + " 被忽略，安全租户=" + account.tenantId());
        }
        if (credential.lockedAt(now)) {
            verifier.matches(cmd.password(), credential.passwordDigest());
            auditSystemDenied(identifier, now, ctx.traceId(), "凭据处于锁定期");
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        if (!verifier.matches(cmd.password(), credential.passwordDigest())) {
            Credential punished = credentials.update(credential.registerFailure(now, policy.loginLockPolicy()),
                    credential.version());
            if (punished.lockedAt(now)) {
                auditSystemDenied(identifier, now, ctx.traceId(),
                        "连续失败达到 " + policy.loginLockPolicy().maxFailedAttempts() + " 次，锁定生效");
            }
            // 锁定与否不通过 401 文案区分：否则未登录者可以据此枚举哪些登录名存在。
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        // 口令通过后才暴露账号状态，避免"先猜用户名再确认是否存在"。
        account.requireActive();
        schools.findBySchoolId(account.tenantId())
                .orElseThrow(() -> ErrorCode.TENANT_DISABLED.of("账号归属学校不存在"))
                .requireAcceptsWrites();
        TenantMembership home = memberships.find(account.accountId(), account.tenantId())
                .orElseThrow(() -> ErrorCode.ACCESS_DENIED.of("账号未归属任何可登录学校"));
        Credential used = credentials.update(credential.registerSuccess(now), credential.version());
        Account touched = accounts.update(account.recordSuccessfulLogin(now), account.version());
        IssuedTokens tokens = tokenIssuer.openFamily(touched, used, home, device);
        audit.record(new AuditTrailPort.AuditFact(touched.accountId(), home.role(), touched.tenantId(),
                "identity.login", "device_session", tokens.sessionId().value(), "口令校验通过", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED));
        return new LoginResult(touched.accountId(), touched.displayName(), touched.tenantId(), home.role(), tokens);
    }

    /**
     * refresh 轮换。
     *
     * <p>重放判定：提交的明文能按哈希查到会话，但该会话已不是 ACTIVE，即视为同一明文被第二次使用。
     * 此时不区分"是本人重复提交还是攻击者"，一律撤销整条会话族——最坏情况只是让用户重新登录，
     * 而漏判的代价是攻击者拿到持久凭据。
     */
    public IssuedTokens refresh(RefreshCommand cmd, RequestContext ctx) {
        Instant now = time.now();
        if (cmd.refreshToken() == null || cmd.refreshToken().isBlank()) {
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("缺少刷新令牌");
        }
        String hash = tokens.hashRefreshToken(cmd.refreshToken());
        DeviceSession presented = sessions.findByRefreshTokenHash(hash)
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("刷新令牌不属于任何会话"));
        if (presented.status() == SessionStatus.REVOKED) {
            boolean replay = presented.revokedReason() == RevocationReason.ROTATED;
            tokenIssuer.revokeFamily(presented.familyId(), presented.accountId(), RevocationReason.REFRESH_REPLAY);
            audit.record(new AuditTrailPort.AuditFact(presented.accountId(), ActorRole.STUDENT, presented.tenantId(),
                    replay ? "identity.refresh.replay" : "identity.refresh.revoked",
                    "device_session", presented.sessionId().value(),
                    "会话族 " + presented.familyId() + " 已整体撤销", now, ctx.traceId(),
                    AuditTrailPort.Outcome.DENIED));
            throw (replay ? ErrorCode.AUTH_REFRESH_REPLAY : ErrorCode.AUTH_TOKEN_REVOKED)
                    .of(replay ? "刷新令牌重复使用，该设备的全部会话已撤销" : "会话已被撤销");
        }
        if (presented.isExpired(now)) {
            sessions.findBySessionId(presented.sessionId())
                    .flatMap(session -> session.tryRevoke(presented.accountId(), RevocationReason.EXPIRED, now))
                    .ifPresent(session -> sessions.update(session, presented.version()));
            throw ErrorCode.AUTH_TOKEN_EXPIRED.of("刷新令牌已过期，请重新登录");
        }
        DeviceDescriptor device = Objects.requireNonNull(cmd.device(), "device");
        if (!presented.sameDevice(device)) {
            tokenIssuer.revokeFamily(presented.familyId(), presented.accountId(), RevocationReason.REFRESH_REPLAY);
            audit.record(new AuditTrailPort.AuditFact(presented.accountId(), ActorRole.STUDENT, presented.tenantId(),
                    "identity.refresh.deviceMismatch", "device_session", presented.sessionId().value(),
                    "刷新令牌离开原设备，会话族已撤销", now, ctx.traceId(), AuditTrailPort.Outcome.DENIED));
            throw ErrorCode.AUTH_REFRESH_REPLAY.of("刷新令牌与设备指纹不匹配，会话已全部撤销");
        }
        Account account = accounts.findById(presented.accountId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("账号不存在"));
        account.requireActive();
        Credential credential = credentials.findByAccountId(account.accountId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("账号缺少登录凭据"));
        TenantMembership membership = memberships.find(account.accountId(), presented.tenantId())
                .orElseThrow(() -> ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of("该会话所属学校关系已不存在"));
        if (!membership.versionMatches(presented.tenantVersion())) {
            tokenIssuer.revokeFamily(presented.familyId(), account.accountId(), RevocationReason.STALE_TENANT);
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("租户版本已变更，请重新登录");
        }
        return tokenIssuer.rotate(presented, account, credential, membership);
    }

    /** 登出：撤当前会话族（含轮换出的兄弟），并把当前 access 令牌进黑名单。 */
    public LogoutResult logout(ActiveTenant actor, RequestContext ctx, LogoutCommand cmd) {
        Instant now = time.now();
        int revoked;
        if (cmd.everywhere()) {
            revoked = tokenIssuer.revokeAllForAccount(actor.actorId(), actor.actorId(),
                    RevocationReason.LOGOUT_EVERYWHERE);
        } else {
            DeviceSession session = requireOwnSession(actor, ctx, cmd.sessionId());
            revoked = tokenIssuer.revokeFamily(session.familyId(), actor.actorId(), RevocationReason.LOGOUT);
        }
        tokenIssuer.denyAccessToken(ctx.tokenId(), tokenExpiryOf(ctx));
        audit.allow(actor, "identity.logout", "account", actor.actorId().value(),
                cmd.everywhere() ? "退出所有设备" : "退出当前设备", now, ctx.traceId());
        return new LogoutResult(revoked, cmd.everywhere());
    }

    /** 设备会话列表：包含已撤销项，用户要能看到"这台设备上的旧登录态已经被踢掉"。 */
    public List<DeviceSessionView> listDeviceSessions(ActiveTenant actor, RequestContext ctx) {
        Instant now = time.now();
        List<DeviceSessionView> views = new ArrayList<>();
        for (DeviceSession session : sessions.findByAccount(actor.actorId())) {
            views.add(new DeviceSessionView(session.sessionId(), session.familyId(), session.deviceId(),
                    session.deviceLabel(), session.generation(), session.tenantId(), session.tenantVersion(),
                    Objects.equals(ctx.sessionId(), session.sessionId()), session.isActive(now),
                    session.status() == SessionStatus.REVOKED ? session.revokedReason() : null,
                    session.issuedAt(), session.expiresAt()));
        }
        return List.copyOf(views);
    }

    /**
     * 吊销设备会话：本人免 MFA；代他人吊销属高风险动作（可用来对管理员做拒绝服务，必须留二次因子）。
     *
     * @return 被撤销的会话数（整族）
     */
    public int revokeDeviceSession(ActiveTenant actor, RequestContext ctx, PublicId sessionId) {
        Instant now = time.now();
        DeviceSession session = sessions.findBySessionId(sessionId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        boolean self = session.belongsTo(actor.actorId());
        if (!self) {
            adminMfa.requireSecondFactor(actor, ctx, HighRiskAction.SESSION_REVOCATION, null);
            DomainGuard.requireState(actor.isAdmin(), ErrorCode.ACCESS_DENIED, "只能吊销自己的设备会话");
            actor.requireSameTenant(session.tenantId());
        }
        int revoked = tokenIssuer.revokeFamily(session.familyId(), actor.actorId(),
                self ? RevocationReason.LOGOUT : RevocationReason.ADMIN_REVOKE);
        audit.record(new AuditTrailPort.AuditFact(actor.actorId(), actor.role(), actor.tenantId(),
                "identity.session.revoke", "device_session", sessionId.value(),
                self ? "本人吊销" : "管理员吊销，已二次确认", now, ctx.traceId(), AuditTrailPort.Outcome.ALLOWED));
        return revoked;
    }

    /**
     * 改密码：{@code passwordVersion} 递增后，所有旧 access 令牌在下一次校验即失效；
     * 除当前设备外的会话族一并撤销。
     */
    public PasswordChangeResult changePassword(ActiveTenant actor, RequestContext ctx, ChangePasswordCommand cmd) {
        Instant now = time.now();
        Credential credential = credentials.findByAccountId(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号缺少登录凭据"));
        if (!verifier.matches(cmd.currentPassword(), credential.passwordDigest())) {
            credentials.update(credential.registerFailure(now, policy.loginLockPolicy()), credential.version());
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("当前密码不正确");
        }
        requireAcceptablePassword(cmd.newPassword(), credential.identifier());
        Credential rotated = credentials.update(
                credential.rotatePassword(hasher.hash(cmd.newPassword()), actor.actorId(), now),
                credential.version());
        int revokedOtherSessions = 0;
        for (DeviceSession session : sessions.findByAccount(actor.actorId())) {
            if (ctx.sessionId() != null && ctx.sessionId().equals(session.sessionId())) {
                continue;
            }
            if (session.status() == SessionStatus.ACTIVE) {
                revokedOtherSessions += tokenIssuer.revokeFamily(session.familyId(), actor.actorId(),
                        RevocationReason.PASSWORD_ROTATED);
            }
        }
        tokenIssuer.denyAccessToken(ctx.tokenId(), tokenExpiryOf(ctx));
        audit.allow(actor, "identity.password.change", "credential", credential.credentialId().value(),
                "口令旋转，同时撤销其他设备会话", now, ctx.traceId());
        return new PasswordChangeResult(rotated.passwordVersion(), revokedOtherSessions,
                ctx.sessionId() != null);
    }

    public Account banAccount(ActiveTenant admin, RequestContext ctx, BanCommand cmd) {
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_BAN, cmd.otpCode());
        Account target = requireBanTarget(admin, ctx, cmd.accountId(), now);
        DomainGuard.requireState(target.status() != AccountStatus.DISABLED, ErrorCode.CONFLICT,
                "账号已处于封禁状态");
        Account banned = accounts.update(target.disable(admin.actorId(), cmd.reason(), now), target.version());
        int revoked = tokenIssuer.revokeAllForAccount(banned.accountId(), admin.actorId(),
                RevocationReason.ACCOUNT_BANNED);
        audit.allow(admin, "identity.account.ban", "account", banned.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return banned;
    }

    public Account unbanAccount(ActiveTenant admin, RequestContext ctx, UnbanCommand cmd) {
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_BAN, cmd.otpCode());
        Account target = requireBanTarget(admin, ctx, cmd.accountId(), now);
        DomainGuard.requireState(target.status() == AccountStatus.DISABLED, ErrorCode.CONFLICT, "账号未被封禁");
        Account unbanned = accounts.update(target.enable(admin.actorId(), cmd.reason(), now), target.version());
        audit.allow(admin, "identity.account.unban", "account", unbanned.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return unbanned;
    }

    /**
     * 注销（软删）。
     *
     * <p>只留墓碑：账本、订单、审核记录必须继续能追溯到这个账号，
     * 所以 {@code retentionUntil} 之前不做物理删除，本类也不提供任何 hardDelete 入口。
     */
    public Account deleteAccount(ActiveTenant actor, RequestContext ctx, DeleteAccountCommand cmd) {
        Instant now = time.now();
        Account account = accounts.findById(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
        Account deleted = accounts.update(
                account.markDeleted(actor.actorId(), cmd.reason(), now, policy.accountDataRetention()),
                account.version());
        tokenIssuer.revokeAllForAccount(actor.actorId(), actor.actorId(), RevocationReason.ACCOUNT_DELETED);
        tokenIssuer.denyAccessToken(ctx.tokenId(), tokenExpiryOf(ctx));
        audit.allow(actor, "identity.account.delete", "account", actor.actorId().value(),
                cmd.reason() + "；数据保留至 " + deleted.retentionUntil(), now, ctx.traceId());
        return deleted;
    }

    private Account requireBanTarget(ActiveTenant admin, RequestContext ctx, PublicId targetAccountId, Instant now) {
        DomainGuard.requireNotNull(targetAccountId, ErrorCode.VALIDATION_FAILED, "目标账号");
        DomainGuard.requireState(!admin.actorId().equals(targetAccountId), ErrorCode.ACCESS_DENIED,
                "不能对自己的账号执行封禁/解封");
        Account target = accounts.findById(targetAccountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        if (!admin.isPlatformAdmin() && target.tenantId() != admin.tenantId()) {
            audit.deny(admin, "identity.account.ban", "account", targetAccountId.value(),
                    "跨校封禁需平台管理员", now, ctx.traceId());
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能处置本校账号");
        }
        return target;
    }

    private RegistrationResult replayedRegistration(RegisterCommand cmd,
                                                    IdempotentRequestLog.RecordedResult recorded) {
        if (!recorded.requestFingerprint().equals(cmd.fingerprint())) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键已被不同的注册请求体使用");
        }
        PublicId accountId = PublicId.parse(recorded.resultRef());
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("幂等记录指向的账号不存在"));
        return new RegistrationResult(account.accountId(), account.credentialId(), null, account.tenantId(),
                account.displayName(), true);
    }

    private DeviceSession requireOwnSession(ActiveTenant actor, RequestContext ctx, PublicId fallback) {
        PublicId sessionId = fallback != null ? fallback : ctx.sessionId();
        DomainGuard.requireNotNull(sessionId, ErrorCode.VALIDATION_FAILED, "设备会话标识");
        DeviceSession session = sessions.findBySessionId(sessionId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        if (!session.belongsTo(actor.actorId())) {
            audit.deny(actor, "identity.logout", "device_session", sessionId.value(), "会话不属于当前账号",
                    time.now(), ctx.traceId());
            throw ErrorCode.ACCESS_DENIED.of("不能吊销其他账号的设备会话");
        }
        return session;
    }

    private Instant tokenExpiryOf(RequestContext ctx) {
        // 黑名单条目只需活到令牌自然过期；拿不到声明时退化为一个 access 周期。
        return ctx.tokenExpiresAt() != null ? ctx.tokenExpiresAt() : time.now().plus(policy.accessTokenTtl());
    }

    private void auditSystemDenied(String identifier, Instant now, String traceId, String reason) {
        audit.record(new AuditTrailPort.SystemActorFact("identity-login", 0L, "identity.login", "credential",
                Credential.normalize(identifier), reason, now, traceId, AuditTrailPort.Outcome.DENIED));
    }

    /** 口令边界：BCrypt 只吃前 72 字节，超长的"长口令"实际强度会被截断，因此上限收在 64。 */
    private void requireAcceptablePassword(String raw, String identifier) {
        DomainGuard.requireState(raw != null && !raw.isBlank(), ErrorCode.VALIDATION_FAILED, "密码不得为空");
        int length = raw.length();
        DomainGuard.requireState(length >= policy.minPasswordLength(), ErrorCode.VALIDATION_FAILED,
                "密码长度不得少于 " + policy.minPasswordLength());
        DomainGuard.requireState(length <= policy.maxPasswordLength(), ErrorCode.VALIDATION_FAILED,
                "密码长度不得超过 " + policy.maxPasswordLength());
        DomainGuard.requireState(!raw.equalsIgnoreCase(identifier), ErrorCode.VALIDATION_FAILED,
                "密码不得与登录名相同");
        boolean hasLetter = raw.chars().anyMatch(Character::isLetter);
        boolean hasDigit = raw.chars().anyMatch(Character::isDigit);
        DomainGuard.requireState(hasLetter && hasDigit, ErrorCode.VALIDATION_FAILED, "密码需同时包含字母与数字");
    }

    public record RegisterCommand(String identifier, String password, String displayName, long homeSchoolId) {

        /** 幂等指纹：排除口令本身，保留可区分请求体的字段；精确比较，不做哈希（碰撞会误返回首次结果）。 */
        public String fingerprint() {
            return "identifier=" + Credential.normalize(identifier)
                    + ";displayName=" + (displayName == null ? "" : displayName.trim())
                    + ";homeSchoolId=" + homeSchoolId;
        }
    }

    public record LoginCommand(String identifier,
                               String password,
                               DeviceDescriptor device,
                               Long clientClaimedSchoolId) {

        public LoginCommand {
            Objects.requireNonNull(device, "device");
        }
    }

    public record RefreshCommand(String refreshToken, DeviceDescriptor device) {

        public RefreshCommand {
            Objects.requireNonNull(device, "device");
        }
    }

    public record LogoutCommand(PublicId sessionId, boolean everywhere) {
    }

    public record ChangePasswordCommand(String currentPassword, String newPassword) {
    }

    public record BanCommand(PublicId accountId, String reason, String otpCode) {

        public BanCommand {
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "封禁原因");
        }
    }

    public record UnbanCommand(PublicId accountId, String reason, String otpCode) {

        public UnbanCommand {
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "解封原因");
        }
    }

    public record DeleteAccountCommand(String reason) {

        public DeleteAccountCommand {
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "注销原因");
        }
    }

    public record RegistrationResult(PublicId accountId,
                                     PublicId credentialId,
                                     PublicId membershipId,
                                     long homeSchoolId,
                                     String displayName,
                                     boolean replayed) {
    }

    public record LoginResult(PublicId accountId,
                              String displayName,
                              long tenantId,
                              ActorRole role,
                              IssuedTokens tokens) {

        public LoginResult {
            Objects.requireNonNull(tokens, "tokens");
        }
    }

    public record LogoutResult(int revokedSessions, boolean everywhere) {
    }

    public record PasswordChangeResult(long passwordVersion, int revokedOtherSessions, boolean currentSessionKept) {
    }

    public record DeviceSessionView(PublicId sessionId,
                                    PublicId familyId,
                                    String deviceId,
                                    String deviceLabel,
                                    int generation,
                                    long tenantId,
                                    long tenantVersion,
                                    boolean current,
                                    boolean active,
                                    RevocationReason revokedReason,
                                    Instant issuedAt,
                                    Instant expiresAt) {
    }
}
