package com.feige.v2.identity.application;

import java.security.SecureRandom;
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
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.LoginLockPolicySource;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 身份用例：注册、登录、令牌签发与轮换、登出、设备会话、封禁与注销。
 *
 * <p>四条贯穿全部方法的规则：
 * <ol>
 *   <li>时刻一律取自 {@link TimeProvider}，本类不读系统时钟；</li>
 *   <li>安全租户/角色只来自服务端事实（{@link TenantMembership}），命令里的 {@code schoolId}
 *       只是"客户端以为自己在哪个学校"，最多用来写一条 DENIED 审计；</li>
 *   <li>撤销一律落到会话族与关系表，而不是只写令牌黑名单——黑名单会过期、会漏，会话是持久事实；</li>
 *   <li>失败计数与锁定落在 {@code principal_login_state}（经 {@link LoginStateRepository} 的
 *       条件更新），多步写（注册三步）经 {@link UnitOfWork} 同事务提交——凭据的
 *       {@code version} 只在真实凭据变更（改密）时递增，登录成功只刷 {@code last_used_at}。</li>
 * </ol>
 */
public class IdentityApplicationService {

    /** 临时密码的随机源：SecureRandom 线程安全，可被并发的管理端重置共享。 */
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccountRepository accounts;
    private final CredentialRepository credentials;
    private final TenantMembershipRepository memberships;
    private final SchoolRepository schools;
    private final DeviceSessionRepository sessions;
    private final LoginStateRepository loginStates;
    private final UnitOfWork unitOfWork;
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
                                      LoginStateRepository loginStates,
                                      UnitOfWork unitOfWork,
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
        this.loginStates = Objects.requireNonNull(loginStates, "loginStates");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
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
        String passwordDigest = hasher.hash(cmd.password());
        // 账号必须先落：credential 有 fk_credential_account 指向 account(id)，
        // 反过来插会在真库上抛外键失败（此前被 INSERT IGNORE 咽掉，伪装成"凭据已存在"）。
        // 两个 id 都在上面预先取号，所以调换插入次序不影响任何聚合不变量。
        //
        // 三步写（account → credential → membership）与幂等记录必须同一工作单元提交
        // （HANDOFF §2.2）：中间崩溃留下"有账号没凭据"的死号，会让登录名被
        // identifierTaken 永久占住；幂等记录若在事务外先落，回滚后的注册会在重放时
        // 指向一个不存在的账号。异常（含并发注册的 uk_credential_identifier 409）原样穿透，
        // 由 UnitOfWork 回滚一切——不吞、不补、不 partially 成功。
        return unitOfWork.inTransaction(() -> {
            Account account = accounts.insert(Account.register(accountId, credentialId, school.schoolId(),
                    displayName, now));
            Credential credential = credentials.insert(Credential.issue(credentialId, accountId, identifier,
                    passwordDigest, now));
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
        });
    }

    // ------------------------------------------------------------------ 微信无感登陆（V56）

    /**
     * 微信登陆通道（装配根后置注入，errand campusZone 同款）：gateway/bindings 缺一即
     * 渠道不可用——wechatSession 调用时 fail-closed 503，绝不把"没有微信"当"登陆成功"。
     */
    private volatile WechatGateway wechatGateway;
    private volatile WechatBindingRepository wechatBindings;
    private volatile long wechatDefaultSchoolId;

    public void setWechatLoginChannel(WechatGateway gateway, WechatBindingRepository bindings,
                                      long defaultSchoolId) {
        this.wechatGateway = java.util.Objects.requireNonNull(gateway, "gateway");
        this.wechatBindings = java.util.Objects.requireNonNull(bindings, "bindings");
        if (defaultSchoolId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("微信注册默认学校非法: " + defaultSchoolId);
        }
        this.wechatDefaultSchoolId = defaultSchoolId;
    }

    /**
     * 登录安全审计 sink（装配根后置注入，与微信渠道同一模式）：记结构化登录日志（IP/设备/UA/异常标记）。
     * 未注入（单测/内存台）时所有审计调用短路为 no-op，不影响登录主流程。
     */
    private volatile LoginAuditPort loginAudit;

    public void setLoginAuditSink(LoginAuditPort loginAudit) {
        this.loginAudit = java.util.Objects.requireNonNull(loginAudit, "loginAudit");
    }

    /**
     * 登录安全告警 sink（V91，装配根后置注入，与登录审计同一模式）：新设备/新 IP 登录且对应
     * 开关打开时，向管理员侧发出 SECURITY_ALERT 通知。未注入（单测/内存台）时所有告警短路。
     * 告警写失败绝不能阻断登录主流程（实现自身必须吞异常）。
     */
    private volatile com.feige.v2.identity.port.SecurityAlertPort securityAlert;

    public void setSecurityAlertSink(com.feige.v2.identity.port.SecurityAlertPort securityAlert) {
        this.securityAlert = java.util.Objects.requireNonNull(securityAlert, "securityAlert");
    }

    /**
     * 新设备/新 IP 告警开关源（V91）：默认 true（与 security_policy 默认值一致）。
     * 生产由装配根接 SecurityPolicyPort 读库；未注入时两个开关都开——保持改造前"异常即告警"的口径。
     */
    private volatile java.util.function.BooleanSupplier newDeviceAlertEnabled = () -> true;
    private volatile java.util.function.BooleanSupplier newIpAlertEnabled = () -> true;

    public void setAlertSwitchSources(java.util.function.BooleanSupplier newDeviceEnabled,
                                      java.util.function.BooleanSupplier newIpEnabled) {
        this.newDeviceAlertEnabled = java.util.Objects.requireNonNull(newDeviceEnabled, "newDeviceEnabled");
        this.newIpAlertEnabled = java.util.Objects.requireNonNull(newIpEnabled, "newIpEnabled");
    }

    /**
     * 登录锁定策略动态源（V88）：装配期默认返回固定的 {@link IdentityPolicy#loginLockPolicy()}，
     * 接库后由引导配置换成带 5s 缓存的读库源。未注入（单测/内存台）时行为与改造前逐字一致。
     */
    private volatile LoginLockPolicySource lockPolicySource;

    public void setLoginLockPolicySource(LoginLockPolicySource source) {
        this.lockPolicySource = java.util.Objects.requireNonNull(source, "lockPolicySource");
    }

    private LoginLockPolicy currentLockPolicy() {
        LoginLockPolicySource source = this.lockPolicySource;
        return source == null ? policy.loginLockPolicy() : source.current();
    }

    /** 动态密码最小长度源（V88）：返回 -1 表示无配置、回落 {@link IdentityPolicy#minPasswordLength()}。 */
    private volatile java.util.function.IntSupplier passwordMinLengthSource = () -> -1;

    public void setPasswordMinLengthSource(java.util.function.IntSupplier source) {
        this.passwordMinLengthSource = java.util.Objects.requireNonNull(source, "source");
    }

    // 登录结果埋点（method=wechat/password, result=success/failure）：默认 noop，单测零感知。
    private volatile com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    /** 业务指标端口：装配根在 compose 之后注入一次。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = metrics == null ? com.feige.v2.kernel.observability.V2Metrics.noop() : metrics;
    }

    public record WechatSessionCommand(String jsCode, String phoneCode, String deviceId,
                                       String deviceFingerprint) {

        public WechatSessionCommand {
            DomainGuard.requireText(jsCode, ErrorCode.VALIDATION_FAILED, "jsCode");
            DomainGuard.requireText(deviceId, ErrorCode.VALIDATION_FAILED, "deviceId");
            DomainGuard.requireText(deviceFingerprint, ErrorCode.VALIDATION_FAILED, "deviceFingerprint");
            phoneCode = phoneCode == null || phoneCode.isBlank() ? null : phoneCode;
        }
    }

    /** state=LOGIN 老客无感直登；state=REGISTER 新客建号（手机号已随微信授权取到）。 */
    public record WechatSessionResult(LoginResult login, String state) {

        public WechatSessionResult {
            Objects.requireNonNull(login, "login");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * 微信无感登陆：openid 已绑定 → 免密直登（LOGIN）；未绑定且未带 phoneCode →
     * 409 AUTH_WECHAT_NEED_PHONE，客户端拉起微信手机号授权按钮后重发（wx.login 重新取
     * jsCode——单次 code 不可复用）。携 phoneCode 时解出微信手机号：
     * <ul>
     *   <li>命中既有登录名 → 认领该账号：绑定 openid 后免密直登（LOGIN）。小程序端只有
     *       微信一条路、没有口令输入位，把人踢回账密等于挡在门外。</li>
     *   <li>未命中 → 走既有注册链路建号（identifier=归一化后的手机号、随机口令不可知、默认校）
     *       → 绑定 openid → 签发令牌（REGISTER）。</li>
     * </ul>
     * 渠道未配置 503 fail-closed。手机号事实只在账号聚合（2026-10-06 Account.phone
     * 聚合改造，V59 删 wechat_binding.phone）：认领与口令注册读同一份
     * phone_ciphertext/phone_hmac_index，绑定表只表达 openid ↔ 账号归属。
     */
    public WechatSessionResult wechatSession(WechatSessionCommand cmd, RequestContext ctx) {
        WechatGateway gateway = this.wechatGateway;
        if (gateway == null || wechatBindings == null) {
            metrics.authLogin("wechat", "failure");
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信登陆渠道未配置");
        }
        String openid = gateway.codeToSession(cmd.jsCode()).openid();
        var binding = wechatBindings.findByOpenid(openid);
        if (binding.isPresent()) {
            return new WechatSessionResult(wechatIssueFor(binding.get().tenantId(),
                    binding.get().accountId(), cmd, ctx.traceId()), "LOGIN");
        }
        if (cmd.phoneCode() == null) {
            metrics.authLogin("wechat", "failure");
            throw ErrorCode.AUTH_WECHAT_NEED_PHONE.of("微信新客需授权手机号完成注册");
        }
        String phone = canonicalAuthorizedPhone(gateway.phoneNumber(cmd.phoneCode()));
        Credential existing = credentials.findByIdentifier(Credential.normalize(phone)).orElse(null);
        if (existing != null) {
            // 认领既有账号：微信手机号授权即本人持有该号码的证明，绑上 openid 后免密直登。
            Account claimed = accounts.findById(existing.accountId())
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + existing.credentialId()));
            claimed.requireActive();
            if (wechatBindings.findByAccount(claimed.tenantId(), claimed.accountId()).isPresent()) {
                // uk_wechat_account：一个账号只认一个微信号，后来的微信号不得免密进同一账号。
                metrics.authLogin("wechat", "failure");
                throw ErrorCode.CONFLICT.of("该手机号已绑定其他微信号，请用原微信号登录");
            }
            wechatBindings.insert(claimed.tenantId(), claimed.accountId(), openid);
            audit.record(new AuditTrailPort.AuditFact(claimed.accountId(), ActorRole.STUDENT, claimed.tenantId(),
                    "identity.wechat.claim", "wechat_binding", openid, "微信手机号认领既有账号并绑定 openid",
                    time.now(), ctx.traceId(), AuditTrailPort.Outcome.ALLOWED));
            return new WechatSessionResult(
                    wechatIssueFor(claimed.tenantId(), claimed.accountId(), cmd, ctx.traceId()), "LOGIN");
        }
        var created = register(new RegisterCommand(phone, randomSecret(),
                "微信用户_" + openid.substring(openid.length() - 4), wechatDefaultSchoolId), ctx);
        wechatBindings.insert(created.homeSchoolId(), created.accountId(), openid);
        audit.record(new AuditTrailPort.AuditFact(created.accountId(), ActorRole.STUDENT,
                created.homeSchoolId(), "identity.wechat.bind", "wechat_binding", openid,
                "微信无感注册并绑定 openid", time.now(), ctx.traceId(), AuditTrailPort.Outcome.ALLOWED));
        return new WechatSessionResult(wechatIssueFor(created.homeSchoolId(), created.accountId(),
                cmd, ctx.traceId()), "REGISTER");
    }

    /** 微信 openid 免密签发链（无口令校验、无失败计数）：按账号取凭据，绑定或注册后共用。 */
    private LoginResult wechatIssueFor(long tenantId, PublicId accountId, WechatSessionCommand cmd, String traceId) {
        Instant now = time.now();
        Credential credential = credentials.findByAccountId(accountId)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("微信绑定缺少凭据: " + accountId));
        Account account = accounts.findById(credential.accountId())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + credential.credentialId()));
        account.requireActive();
        schools.findBySchoolId(account.tenantId())
                .orElseThrow(() -> ErrorCode.TENANT_DISABLED.of("账号归属学校不存在"))
                .requireAcceptsWrites();
        TenantMembership home = MembershipSelection.select(
                        memberships.findAllByAccountAndTenant(account.accountId(), account.tenantId()))
                .orElseThrow(() -> ErrorCode.ACCESS_DENIED.of("账号未归属任何可登录学校"));
        loginStates.resetOnSuccess(account.accountId());
        credentials.markUsed(credential.credentialId(), now);
        DeviceDescriptor device = new DeviceDescriptor(cmd.deviceId(), cmd.deviceFingerprint(), "微信无感登陆");
        Account touched = accounts.update(account.recordSuccessfulLogin(now), account.version());
        IssuedTokens tokens = tokenIssuer.openFamily(touched, credential, home, device);
        audit.record(new AuditTrailPort.AuditFact(touched.accountId(), home.role(), touched.tenantId(),
                "identity.wechat.login", "device_session", tokens.sessionId().value(), "微信 openid 登陆",
                now, traceId, AuditTrailPort.Outcome.ALLOWED));
        metrics.authLogin("wechat", "success");
        return new LoginResult(touched.accountId(), touched.displayName(), touched.tenantId(), home.role(), tokens);
    }

    /**
     * 微信手机号形态归一化：{@code getuserphonenumber} 的 {@code purePhoneNumber} 是 11 位裸号，
     * 而回落取 {@code phoneNumber} 时带国家码。两种形态必须落到同一个登录名，否则同一个人
     * 查不到既有账号而掉进建号链路（认领失效 + 重复建档）。只剥大陆国家码且余文须为 11 位；
     * 国际号原样返回，不做猜测。
     */
    private static String canonicalAuthorizedPhone(String authorized) {
        String value = authorized.trim();
        for (String prefix : new String[] {"+86", "0086"}) {
            if (value.startsWith(prefix)) {
                String mainland = value.substring(prefix.length());
                if (mainland.length() == 11) {
                    return mainland;
                }
            }
        }
        return value;
    }

    private static String randomSecret() {
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        StringBuilder hex = new StringBuilder(32);
        for (byte item : raw) {
            hex.append(String.format("%02x", item));
        }
        return hex.toString();
    }

    public LoginResult login(LoginCommand cmd, RequestContext ctx) {
        Instant now = time.now();
        String identifier = Credential.normalize(cmd.identifier());
        DeviceDescriptor device = Objects.requireNonNull(cmd.device(), "device");
        String ipPrefix = ipPrefixOf(cmd.clientIp());
        String userAgent = truncate(cmd.userAgent(), 256);
        Credential credential = credentials.findByIdentifier(identifier).orElse(null);
        if (credential == null) {
            // 假校验：不花这份时间，"用户名不存在"会在响应延迟上直接暴露出来。
            verifier.burnComparableVerificationTime(cmd.password());
            auditSystemDenied(identifier, now, ctx.traceId(), "登录名不存在");
            recordLoginAttempt(null, 0L, identifier, false, "登录名不存在", ipPrefix, device,
                    userAgent, false, null, ctx.traceId(), now);
            metrics.authLogin("password", "failure");
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        Account account = accounts.findById(credential.accountId())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + credential.credentialId()));
        if (cmd.clientClaimedSchoolId() != null && cmd.clientClaimedSchoolId() != account.tenantId()) {
            // 客户端提交的 schoolId 只留下痕迹，绝不参与判定。
            auditSystemDenied(identifier, now, ctx.traceId(),
                    "请求体 schoolId=" + cmd.clientClaimedSchoolId() + " 被忽略，安全租户=" + account.tenantId());
        }
        // 锁定判定基于持久化的登录状态（principal_login_state），而不是凭据行上的读模型快照：
        // 失败计数由多实例共享，重启不归零（HANDOFF §2.1）。
        if (loginStates.findByAccount(account.accountId())
                .map(state -> state.isLockedAt(now))
                .orElse(false)) {
            verifier.matches(cmd.password(), credential.passwordDigest());
            auditSystemDenied(identifier, now, ctx.traceId(), "凭据处于锁定期");
            recordLoginAttempt(account.accountId(), account.tenantId(), identifier, false,
                    "账号处于锁定期", ipPrefix, device, userAgent, false, null, ctx.traceId(), now);
            metrics.authLogin("password", "failure");
            throw ErrorCode.LOGIN_LOCKED.of("账号因连续失败已锁定 "
                    + currentLockPolicy().lockDuration().toMinutes() + " 分钟，请稍后重试");
        }
        if (!verifier.matches(cmd.password(), credential.passwordDigest())) {
            // 失败计数走 LoginStateRepository 的条件更新（CAS + 重读重试在适配器内收敛）：
            // 并发失败共享同一预算，且绝不以 OPTIMISTIC_LOCK_CONFLICT 打断登录失败路径——
            // 旧实现每次失败 bump credential.version，并发时反而抛出假 409。
            LoginLockPolicy lockPolicy = currentLockPolicy();
            PrincipalLoginState punished = loginStates.recordFailure(account.accountId(), account.tenantId(),
                    lockPolicy, now);
            boolean lockedNow = punished.isLockedAt(now);
            if (lockedNow) {
                auditSystemDenied(identifier, now, ctx.traceId(),
                        "连续失败达到 " + lockPolicy.maxFailedAttempts() + " 次，锁定生效");
            }
            recordLoginAttempt(account.accountId(), account.tenantId(), identifier, false,
                    lockedNow ? "密码错误，已触发锁定" : "密码错误", ipPrefix, device, userAgent,
                    false, null, ctx.traceId(), now);
            metrics.authLogin("password", "failure");
            // 锁定与否不通过 401 文案区分：否则未登录者可以据此枚举哪些登录名存在。
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        // 口令通过后才暴露账号状态，避免"先猜用户名再确认是否存在"。
        account.requireActive();
        schools.findBySchoolId(account.tenantId())
                .orElseThrow(() -> ErrorCode.TENANT_DISABLED.of("账号归属学校不存在"))
                .requireAcceptsWrites();
        TenantMembership home = MembershipSelection.select(
                        memberships.findAllByAccountAndTenant(account.accountId(), account.tenantId()))
                .orElseThrow(() -> ErrorCode.ACCESS_DENIED.of("账号未归属任何可登录学校"));
        loginStates.resetOnSuccess(account.accountId());
        // 成功登录只刷 last_used_at：credential.version 只属于真实凭据变更（改密），
        // 登录递增它会让并发登录互抛假乐观锁冲突。
        credentials.markUsed(credential.credentialId(), now);
        Account touched = accounts.update(account.recordSuccessfulLogin(now), account.version());
        IssuedTokens tokens = tokenIssuer.openFamily(touched, credential, home, device);
        audit.record(new AuditTrailPort.AuditFact(touched.accountId(), home.role(), touched.tenantId(),
                "identity.login", "device_session", tokens.sessionId().value(), "口令校验通过", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED));
        // 异常登录判定：该账号此前从未在同一设备指纹或同一 /24 IP 上成功登录过。
        // V91：两个维度拆开判定，新设备/新 IP 各自由对应开关决定是否升级为管理员告警。
        boolean priorDevice = loginAudit == null
                || loginAudit.hasPriorDeviceLogin(touched.accountId(), device.fingerprintHash());
        boolean priorIp = loginAudit == null
                || loginAudit.hasPriorIpLogin(touched.accountId(), ipPrefix);
        boolean newDevice = !priorDevice;
        boolean newIp = !priorIp;
        boolean anomaly = newDevice || newIp;
        recordLoginAttempt(touched.accountId(), touched.tenantId(), identifier, true, null, ipPrefix,
                device, userAgent, anomaly, anomaly ? "新设备或新 IP 登录" : null, ctx.traceId(), now);
        emitLoginAlertIfSwitchedOn(touched, identifier, newDevice, newIp, device, ipPrefix, ctx.traceId(), now);
        metrics.authLogin("password", "success");
        return new LoginResult(touched.accountId(), touched.displayName(), touched.tenantId(), home.role(), tokens);
    }

    /** 记一条结构化登录审计；sink 未注入时短路。审计写失败绝不能阻断登录主流程。 */
    private void recordLoginAttempt(PublicId accountId, long tenantId, String identifier, boolean success,
                                    String failureReason, String ipPrefix, DeviceDescriptor device,
                                    String userAgent, boolean anomaly, String anomalyReason,
                                    String traceId, Instant now) {
        LoginAuditPort sink = this.loginAudit;
        if (sink == null) {
            return;
        }
        try {
            // PII 最小化：login_audit 的 identifier 落库前脱敏（手机 138****1234 / 邮箱 a***@x.com）。
            // 查找仍走凭据表的 HMAC 索引，明文登录名不再进审计表，管理端登录日志也随之只下发展示值。
            String maskedIdentifier = com.feige.v2.identity.domain.LoginIdentifierMasker.mask(identifier);
            sink.record(new LoginAuditPort.LoginAuditEntry(PublicId.random(), accountId, tenantId,
                    maskedIdentifier,
                    success, failureReason, ipPrefix, device.deviceId(), device.fingerprintHash(), userAgent,
                    anomaly, anomalyReason, traceId, now));
        } catch (RuntimeException ex) {
            // 审计是旁路：库抖动不应让一次成功登录变成 500；真库故障由指标与告警兜底。
        }
    }

    /**
     * 新设备/新 IP 登录且对应开关打开时，向管理员侧发 SECURITY_ALERT 告警（V91）。
     *
     * <p>与登录审计同一旁路纪律：sink 未注入、开关关闭、或实现自身抛错都不得阻断登录主流程；
     * 两个维度各自独立判定——新设备触发新设备告警、新 IP 触发新 IP 告警，互不替代。
     */
    private void emitLoginAlertIfSwitchedOn(Account touched, String identifier,
                                            boolean newDevice, boolean newIp, DeviceDescriptor device,
                                            String ipPrefix, String traceId, Instant now) {
        com.feige.v2.identity.port.SecurityAlertPort sink = this.securityAlert;
        if (sink == null) {
            return;
        }
        // 告警正文面向管理员，登录名先脱敏：手机 -> 138****1234，邮箱 -> a***@example.com。
        String maskedIdentifier = com.feige.v2.identity.domain.LoginIdentifierMasker.mask(identifier);
        try {
            if (newDevice && newDeviceAlertEnabled.getAsBoolean()) {
                sink.emit(new com.feige.v2.identity.port.SecurityAlertPort.SecurityAlert(
                        touched.accountId(), touched.tenantId(), maskedIdentifier, touched.displayName(),
                        com.feige.v2.identity.port.SecurityAlertPort.Kind.NEW_DEVICE,
                        device.deviceId(), ipPrefix, now, traceId));
            }
            if (newIp && newIpAlertEnabled.getAsBoolean()) {
                sink.emit(new com.feige.v2.identity.port.SecurityAlertPort.SecurityAlert(
                        touched.accountId(), touched.tenantId(), maskedIdentifier, touched.displayName(),
                        com.feige.v2.identity.port.SecurityAlertPort.Kind.NEW_IP,
                        device.deviceId(), ipPrefix, now, traceId));
            }
        } catch (RuntimeException ex) {
            // 告警是旁路：通知通道故障由指标与重试兜底，不能让一次成功登录变成 500。
        }
    }

    /** IPv4 归一到 /24 前缀；非法/IPv6 返回 "unknown"，与 AdminAuditService 同一 PII 口径。 */
    private static String ipPrefixOf(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) {
            return null;
        }
        String ip = rawIp.trim();
        if (ip.indexOf(':') >= 0) {
            return "unknown";
        }
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            return "unknown";
        }
        return parts[0] + "." + parts[1] + "." + parts[2] + ".0/24";
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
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
        TenantMembership membership = MembershipSelection.select(
                        memberships.findAllByAccountAndTenant(account.accountId(), presented.tenantId()))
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
     * 查询单个设备会话：只能看到本人会话，包含已撤销/已过期项（与列表同口径，用户要能
     * 看到"这台设备上的旧登录态已经被踢掉"）。
     *
     * <p>他人会话与不存在的会话同样按 {@code RESOURCE_NOT_FOUND}（404）拒绝：契约里该操作
     * 只有 401/404 两个分支，返回 403 等于替攻击者确认"这个会话 ID 存在，只是不属于你"。
     */
    public DeviceSessionView getDeviceSession(ActiveTenant actor, RequestContext ctx, PublicId sessionId) {
        DomainGuard.requireNotNull(sessionId, ErrorCode.VALIDATION_FAILED, "设备会话标识");
        DeviceSession session = sessions.findBySessionId(sessionId)
                .filter(candidate -> candidate.belongsTo(actor.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        return new DeviceSessionView(session.sessionId(), session.familyId(), session.deviceId(),
                session.deviceLabel(), session.generation(), session.tenantId(), session.tenantVersion(),
                Objects.equals(ctx.sessionId(), session.sessionId()), session.isActive(time.now()),
                session.status() == SessionStatus.REVOKED ? session.revokedReason() : null,
                session.issuedAt(), session.expiresAt());
    }

    /**
     * 吊销设备会话：本端点<b>只服务本人</b>（契约 {@code revokeAuthSession} 只声明 401/404）。
     *
     * <p>原先这里有一条"代他人吊销"的分支，但它把 otpCode 写死成 {@code null} 去打
     * {@link AdminMfaService#requireSecondFactor} —— 那里第一道守卫就是 {@code actor.isAdmin()}，
     * 非管理员拿 {@code ACCESS_DENIED}、管理员因缺码拿 {@code AUTH_MFA_REQUIRED}，
     * <b>两条都是 403，谁都过不去</b>：学生误点别人的会话既替攻击者确认了"这个会话 ID 存在"，
     * 报错原因还指向一件他根本不需要做的事（绑 MFA）；而"管理员吊销，已二次确认"那句
     * 审计文案一行都没落过库。管理端要清别人的登录态走 {@link #revokeAllSessionsOf}
     * （契约 {@code REVOKE_SESSIONS}，带真正的 MFA 口令与审计）。
     *
     * @return 被撤销的会话数（整族）
     */
    public int revokeDeviceSession(ActiveTenant actor, RequestContext ctx, PublicId sessionId) {
        Instant now = time.now();
        DomainGuard.requireNotNull(sessionId, ErrorCode.VALIDATION_FAILED, "设备会话标识");
        DeviceSession session = sessions.findBySessionId(sessionId)
                .filter(candidate -> candidate.belongsTo(actor.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        int revoked = tokenIssuer.revokeFamily(session.familyId(), actor.actorId(), RevocationReason.LOGOUT);
        audit.record(new AuditTrailPort.AuditFact(actor.actorId(), actor.role(), actor.tenantId(),
                "identity.session.revoke", "device_session", sessionId.value(),
                "本人吊销", now, ctx.traceId(), AuditTrailPort.Outcome.ALLOWED));
        return revoked;
    }

    /**
     * 吊销某个账号的<b>全部</b>设备会话（契约 {@code POST /admin/users} 的 {@code REVOKE_SESSIONS}）。
     *
     * <p>与 {@link #revokeDeviceSession} 的分工是刻意的：那条按会话族吊销（一次一台设备，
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
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.SESSION_REVOCATION, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "会话吊销",
                "identity.session.revoke_all", now);
        int revoked = tokenIssuer.revokeAllForAccount(target.accountId(), admin.actorId(),
                RevocationReason.ADMIN_REVOKE);
        audit.allow(admin, "identity.session.revoke_all", "account", target.accountId().value(),
                cmd.reason() + "；撤销 " + revoked + " 条会话", now, ctx.traceId());
        return new SessionRevocation(target.accountId(), target.tenantId(), revoked);
    }

    /** 一次会话吊销的结果：目标账号、目标所在学校、撤销条数。 */
    public record SessionRevocation(PublicId accountId, long tenantId, int revokedSessions) {

        public SessionRevocation {
            Objects.requireNonNull(accountId, "accountId");
        }
    }

    /** 吊销全部会话的命令：理由必填（MFA 是二次因子，不是理由的替代品）。 */
    public record RevokeSessionsCommand(PublicId accountId, String reason, String otpCode) {

        public RevokeSessionsCommand {
            Objects.requireNonNull(accountId, "accountId");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "吊销会话原因");
        }
    }

    /**
     * 管理员重置目标账号的登录凭据（契约 {@code POST /admin/users} 的 {@code RESET_CREDENTIAL}）。
     *
     * <p>与 {@link #changePassword} 的分工是刻意的：那条要求 {@code currentPassword}（本人自助），
     * 本条服务"用户被锁在账号外面"的场景——管理员过 MFA 二次因子后，由服务端生成一次性临时密码
     * 替换旧凭据。三条不变量：
     * <ol>
     *   <li><b>临时密码只在返回值里出现一次</b>：调用方（交付层）负责经 SMS 渠道投递一次，
     *       本类绝不把它写进审计、日志或事件（{@link #audit} 的 reason 只记事实与撤销条数）；</li>
     *   <li><b>重置不可回滚</b>：旧 {@code passwordDigest} 被覆盖、{@code passwordVersion} 递增
     *       （存量 access 令牌下次校验即失效）、全部设备会话按 {@link RevocationReason#PASSWORD_ROTATED}
     *       撤销——调用方投递失败也只能重新发起一次重置，不存在"恢复旧密码"的路径；</li>
     *   <li><b>临时密码满足与自助改密同一条策略</b>：生成后过 {@link #requireAcceptablePassword}
     *       （长度边界、含字母与数字、不等于登录名），落库前经 {@link PasswordHasher} 做 BCrypt。</li>
     * </ol>
     *
     * <p>权限与目标定位复用 {@link #requireManagedTarget}：同校管理员可处置本校账号，跨校只放行
     * 平台管理员；目标不存在 404、对自己下手 403、跨校越权 403（并落 DENIED 审计）。
     *
     * @return 携带一次性临时密码的结果；交付层投递完成后即丢弃，不得持久化
     */
    public AdminCredentialReset adminResetCredential(ActiveTenant admin, RequestContext ctx,
                                                     AdminResetCredentialCommand cmd) {
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.CREDENTIAL_RESET, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "凭据重置",
                "identity.credential.admin_reset", now);
        Credential credential = credentials.findByAccountId(target.accountId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号缺少登录凭据"));
        String temporaryPassword = TemporaryPasswords.generate(RANDOM);
        requireAcceptablePassword(temporaryPassword, credential.identifier());
        Credential rotated = credentials.update(
                credential.rotatePassword(hasher.hash(temporaryPassword), admin.actorId(), now),
                credential.version());
        // 全部设备会话（不分族）一起撤销：旧 refresh 即使未过期也不再可用；存量 access 令牌由
        // passwordVersion 递增在下次校验时判死，双保险缺一不可。
        int revokedSessions = tokenIssuer.revokeAllForAccount(target.accountId(), admin.actorId(),
                RevocationReason.PASSWORD_ROTATED);
        audit.allow(admin, "identity.credential.admin_reset", "credential", credential.credentialId().value(),
                cmd.reason() + "；临时密码已生成（只经短信投递一次，不入审计），撤销会话 " + revokedSessions + " 条",
                now, ctx.traceId());
        return new AdminCredentialReset(target.accountId(), target.tenantId(), rotated.credentialId(),
                rotated.passwordVersion(), temporaryPassword, revokedSessions, now);
    }

    /** 一次凭据重置的结果：交付层用它组装短信并出回执，临时密码绝不进 HTTP 响应体。 */
    public record AdminCredentialReset(PublicId accountId,
                                       long tenantId,
                                       PublicId credentialId,
                                       long passwordVersion,
                                       String temporaryPassword,
                                       int revokedSessions,
                                       Instant occurredAt) {

        public AdminCredentialReset {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(temporaryPassword, "temporaryPassword");
        }

        @Override
        public String toString() {
            // 临时密码只允许经构造它的调用方流向短信正文：toString 被日志聚合读到时必须是掩码。
            return "AdminCredentialReset{accountId=" + accountId + ", tenantId=" + tenantId
                    + ", credentialId=" + credentialId + ", passwordVersion=" + passwordVersion
                    + ", temporaryPassword=<one-time, withheld>, revokedSessions=" + revokedSessions
                    + ", occurredAt=" + occurredAt + '}';
        }
    }

    /** 重置凭据的命令：理由必填（MFA 是二次因子，不是理由的替代品），与 {@link BanCommand} 同一口径。 */
    public record AdminResetCredentialCommand(PublicId accountId, String reason, String otpCode) {

        public AdminResetCredentialCommand {
            Objects.requireNonNull(accountId, "accountId");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "重置凭据原因");
        }
    }

    /** 一次性临时密码生成器：SecureRandom、16 字符、必含大小写与数字（62 字母表 ≈ 95 bit 熵）。 */
    private static final class TemporaryPasswords {

        private static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        private static final String LOWER = "abcdefghijklmnopqrstuvwxyz";
        private static final String DIGITS = "0123456789";
        private static final String ALL = UPPER + LOWER + DIGITS;
        private static final int LENGTH = 16;

        private TemporaryPasswords() {
        }

        /** 先保证每类至少一位，其余从全字母表取，最后 Fisher–Yates 洗掉"前三位的类别固定"这一模式。 */
        static String generate(SecureRandom random) {
            char[] chosen = new char[LENGTH];
            chosen[0] = UPPER.charAt(random.nextInt(UPPER.length()));
            chosen[1] = LOWER.charAt(random.nextInt(LOWER.length()));
            chosen[2] = DIGITS.charAt(random.nextInt(DIGITS.length()));
            for (int i = 3; i < LENGTH; i++) {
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

    /**
     * 改密码：{@code passwordVersion} 递增后，所有旧 access 令牌在下一次校验即失效；
     * 除当前设备外的会话族一并撤销。
     */
    public PasswordChangeResult changePassword(ActiveTenant actor, RequestContext ctx, ChangePasswordCommand cmd) {
        Instant now = time.now();
        Credential credential = credentials.findByAccountId(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号缺少登录凭据"));
        if (!verifier.matches(cmd.currentPassword(), credential.passwordDigest())) {
            // 与登录失败同一条持久化路径：改密时的错口令同样计入失败预算（HANDOFF §2.1）。
            loginStates.recordFailure(actor.actorId(), actor.tenantId(), currentLockPolicy(), now);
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
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "封禁/解封",
                "identity.account.ban", now);
        DomainGuard.requireState(target.status() != AccountStatus.DISABLED, ErrorCode.CONFLICT,
                "账号已处于封禁状态");
        Account banned = accounts.update(target.disable(admin.actorId(), cmd.reason(), now), target.version());
        // 撤销条数刻意不接：账号本来就可能没有活跃会话，0 不是失败信号；封禁的事实由
        // token_revocation 清单自己保证，这里再拿计数做判定只会多出一条没有依据的分支。
        tokenIssuer.revokeAllForAccount(banned.accountId(), admin.actorId(), RevocationReason.ACCOUNT_BANNED);
        audit.allow(admin, "identity.account.ban", "account", banned.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return banned;
    }

    public Account unbanAccount(ActiveTenant admin, RequestContext ctx, UnbanCommand cmd) {
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_BAN, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "封禁/解封",
                "identity.account.ban", now);
        DomainGuard.requireState(target.status() == AccountStatus.DISABLED, ErrorCode.CONFLICT, "账号未被封禁");
        Account unbanned = accounts.update(target.enable(admin.actorId(), cmd.reason(), now), target.version());
        audit.allow(admin, "identity.account.unban", "account", unbanned.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return unbanned;
    }

    /**
     * 禁言：只压发内容能力（发帖/评论/点赞/私信），不动登录与 status。
     *
     * <p>{@code durationMinutes=0} 视为永久禁言，折算成远期时刻（100 年）——表层只有一个可空
     * {@code muted_until}，不引入永久布尔。与封禁同口径要求 MFA 二次因子、必填理由、不能对自己下手、
     * 跨校需平台管理员；审计动作码 {@code identity.account.mute}。
     */
    public Account muteAccount(ActiveTenant admin, RequestContext ctx, MuteCommand cmd) {
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_MUTE, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "禁言/解禁",
                "identity.account.mute", now);
        Instant until = cmd.durationMinutes() != null && cmd.durationMinutes() > 0
                ? now.plusSeconds(cmd.durationMinutes() * 60L)
                : now.plusSeconds(PERMANENT_MUTE_SECONDS);
        Account muted = accounts.update(target.mute(admin.actorId(), cmd.reason(), until, now), target.version());
        audit.allow(admin, "identity.account.mute", "account", muted.accountId().value(),
                cmd.reason() + "；至 " + until, now, ctx.traceId());
        return muted;
    }

    /** 解禁：清空 muted_until/mute_reason；不要求"当前必须在禁言中"，幂等空转更安全。 */
    public Account unmuteAccount(ActiveTenant admin, RequestContext ctx, UnmuteCommand cmd) {
        Instant now = time.now();
        adminMfa.requireSecondFactor(admin, ctx, HighRiskAction.ACCOUNT_MUTE, cmd.otpCode());
        Account target = requireManagedTarget(admin, ctx, cmd.accountId(), "禁言/解禁",
                "identity.account.mute", now);
        Account unmuted = accounts.update(target.unmute(admin.actorId(), cmd.reason(), now), target.version());
        audit.allow(admin, "identity.account.unmute", "account", unmuted.accountId().value(), cmd.reason(), now,
                ctx.traceId());
        return unmuted;
    }

    /**
     * 管理端账号详情：返回封禁/禁言状态、原因、注册与最后活跃时间。
     *
     * <p>读路径同样收窄租户：校级管理员只能看本校账号，跨校需平台管理员；看自己不拦
     * （与 requireManagedTarget 不同，那里是"不能对自己下手"的写保护）。
     */
    public AccountDetail adminAccountDetail(ActiveTenant admin, PublicId accountId) {
        Instant now = time.now();
        DomainGuard.requireNotNull(accountId, ErrorCode.VALIDATION_FAILED, "目标账号");
        Account target = accounts.findById(accountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        if (!admin.isPlatformAdmin() && target.tenantId() != admin.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("校级管理员只能查看本校账号");
        }
        return new AccountDetail(target.accountId(), target.tenantId(), target.displayName(),
                target.status() == AccountStatus.DISABLED, target.statusReason(),
                target.mutedUntil(), target.muteReason(), target.createdAt(), target.lastLoginAt(),
                target.mutedNow(now));
    }

    /** 管理端账号详情投影：banned 复用 DISABLED 状态，不另设 banned 列。 */
    public record AccountDetail(PublicId accountId, long tenantId, String displayName,
                                boolean banned, String banReason,
                                Instant mutedUntil, String muteReason,
                                Instant registeredAt, Instant lastActiveAt, boolean mutedNow) {
    }

    /** 永久禁言的远期折算：100 年。判定仍按 muted_until.isAfter(now)，到不了但语义清楚。 */
    private static final long PERMANENT_MUTE_SECONDS = 100L * 365 * 24 * 60 * 60;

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

    /**
     * 管理员代他人处置时的目标定位：三条都是本类的既有规则，只是原先把"封禁"字样写死在里面。
     *
     * @param verb        出现在拒绝信息里的动作名（"封禁/解封"、"会话吊销"…）
     * @param auditAction 被拒时写进身份侧审计的动作码
     */
    private Account requireManagedTarget(ActiveTenant admin, RequestContext ctx, PublicId targetAccountId,
                                         String verb, String auditAction, Instant now) {
        DomainGuard.requireNotNull(targetAccountId, ErrorCode.VALIDATION_FAILED, "目标账号");
        DomainGuard.requireState(!admin.actorId().equals(targetAccountId), ErrorCode.ACCESS_DENIED,
                "不能对自己的账号执行" + verb);
        Account target = accounts.findById(targetAccountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("目标账号不存在"));
        if (!admin.isPlatformAdmin() && target.tenantId() != admin.tenantId()) {
            audit.deny(admin, auditAction, "account", targetAccountId.value(),
                    "跨校" + verb + "需平台管理员", now, ctx.traceId());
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
        // security_event.detail 虽加密落库，仍按登录审计同一 PII 口径先脱敏再写，
        // 避免"换一张表就漏明文"的二次泄露面。
        audit.record(new AuditTrailPort.SystemActorFact("identity-login", 0L, "identity.login", "credential",
                com.feige.v2.identity.domain.LoginIdentifierMasker.mask(Credential.normalize(identifier)),
                reason, now, traceId, AuditTrailPort.Outcome.DENIED));
    }

    /** 口令边界：BCrypt 只吃前 72 字节，超长的"长口令"实际强度会被截断，因此上限收在 64。 */
    private void requireAcceptablePassword(String raw, String identifier) {
        int configuredMin = passwordMinLengthSource.getAsInt();
        PasswordAcceptance.requireAcceptable(policy, configuredMin, raw, identifier);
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
                               Long clientClaimedSchoolId,
                               String clientIp,
                               String userAgent) {

        public LoginCommand {
            Objects.requireNonNull(device, "device");
        }

        /** 装配台兼容构造：无 IP/UA 的旧调用（单测、微信通道）。 */
        public LoginCommand(String identifier, String password, DeviceDescriptor device,
                            Long clientClaimedSchoolId) {
            this(identifier, password, device, clientClaimedSchoolId, null, null);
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

    /** 禁言命令：durationMinutes 为 null 或 <=0 视为永久禁言。 */
    public record MuteCommand(PublicId accountId, Integer durationMinutes, String reason, String otpCode) {

        public MuteCommand {
            Objects.requireNonNull(accountId, "accountId");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "禁言原因");
            if (durationMinutes != null && durationMinutes < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("禁言时长不能为负；0 或不传表示永久");
            }
        }
    }

    public record UnmuteCommand(PublicId accountId, String reason, String otpCode) {

        public UnmuteCommand {
            Objects.requireNonNull(accountId, "accountId");
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "解禁原因");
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
