package com.feige.v2.identity;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.RegistrationResult;
import com.feige.v2.identity.application.MembershipSelection;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.fakes.ConsentFakes;
import com.feige.v2.identity.fakes.InMemoryRepositories;
import com.feige.v2.identity.fakes.RecordingPorts;
import com.feige.v2.identity.fakes.StubSecurityPorts;
import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 身份上下文测试台：全部端口用内存/替身实现，经 {@link IdentityConfiguration} 组装，不依赖 DB/网络/Docker。
 *
 * <p>测试台走组装根而不是直接 new 应用服务，是为了让"接线"本身也被覆盖：
 * 端口漏接或接反会在装配期抛 {@code NullPointerException}，而不是让某个用例莫名通过。
 */
public final class IdentityHarness {

    public static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    public static final String PASSWORD = "Passw0rd-2026";
    public static final String VALID_OTP = StubSecurityPorts.Otps.VALID_CODE;
    public static final String WRONG_OTP = "000000";
    public static final long SCHOOL_A = 101L;
    public static final long SCHOOL_B = 202L;
    public static final long SCHOOL_C = 303L;

    public final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
    public final InMemoryRepositories.Accounts accountStore = new InMemoryRepositories.Accounts();
    public final InMemoryRepositories.Credentials credentialStore = new InMemoryRepositories.Credentials();
    public final InMemoryRepositories.DeviceSessions sessionStore = new InMemoryRepositories.DeviceSessions();
    public final InMemoryRepositories.StudentVerifications verificationStore =
            new InMemoryRepositories.StudentVerifications();
    public final InMemoryRepositories.Schools schoolStore = new InMemoryRepositories.Schools();
    public final InMemoryRepositories.AccessPolicies policyStore = new InMemoryRepositories.AccessPolicies();
    public final InMemoryRepositories.Memberships membershipStore = new InMemoryRepositories.Memberships();
    public final InMemoryRepositories.IdempotencyLog idempotencyLog = new InMemoryRepositories.IdempotencyLog();
    /** 登录失败计数与锁定的内存真源：与真库同语义（CAS + 重读重试、锁定期不累计）。 */
    public final LoginStateRepository loginStateStore = LoginStateRepository.inMemory();
    public final StubSecurityPorts.PasswordHashers hasher = new StubSecurityPorts.PasswordHashers();
    public final StubSecurityPorts.PasswordVerifiers verifier = new StubSecurityPorts.PasswordVerifiers();
    public final StubSecurityPorts.TokenIssuers tokenIssuer = new StubSecurityPorts.TokenIssuers();
    public final StubSecurityPorts.TokenVerifiers tokenVerifier =
            new StubSecurityPorts.TokenVerifiers(tokenIssuer.issued());
    public final StubSecurityPorts.HmacIndexers hmacIndexer = new StubSecurityPorts.HmacIndexers();
    public final StubSecurityPorts.Otps otp = new StubSecurityPorts.Otps();
    public final RecordingPorts.Audits audit = new RecordingPorts.Audits();
    public final RecordingPorts.Events events = new RecordingPorts.Events();
    public final RecordingPorts.Evidences evidence = new RecordingPorts.Evidences();
    /** 登录安全审计（login_audit 的内存版）：断言每次登录尝试落结构化事实、异常标记正确。 */
    public final LoginAuditPort.InMemory loginAudit = new LoginAuditPort.InMemory();

    /** V-20 同意闭环：内存版同意仓储与「当前已发布版本」查询端口（版本可调，注册/再同意用例共用）。 */
    public final ConsentFakes.InMemoryConsents consentStore = new ConsentFakes.InMemoryConsents();
    public final ConsentFakes.StubPublishedAgreements publishedAgreements =
            new ConsentFakes.StubPublishedAgreements();

    public final IdentityConfiguration configuration;
    public final IdentityConfiguration.IdentityServices services;

    private final SecureRandom random = new SecureRandom();
    private int traces;

    public IdentityHarness() {
        this(IdentityPolicy.standard());
    }

    public IdentityHarness(IdentityPolicy policy) {
        this(policy, UnitOfWork.passthrough(), null);
    }

    /**
     * 故障注入/事务边界专用装配：替换工作单元，并可装饰端口包
     * （例如把会话/审计/令牌撤销清单包成"指定写语句必败"的故障实现，见 {@link com.feige.v2.identity.fakes.FaultInjectingPorts}）。
     *
     * <p>默认构造器等价于 {@code (policy, UnitOfWork.passthrough(), null)}：既有用例语义不变；
     * 装饰器在组装根之前执行，装配出来的 {@code IdentityServices} 仍是生产同一份 {@code IdentityConfiguration}。
     *
     * @param unitOfWork    替换的工作单元（可用回滚感知替身，例如
     *                      {@link com.feige.v2.identity.fakes.SnapshotUnitOfWork}）
     * @param portDecorator 端口装饰器；{@code null} 表示原样装配
     */
    public IdentityHarness(IdentityPolicy policy, UnitOfWork unitOfWork,
                           java.util.function.UnaryOperator<IdentityConfiguration.PortBundle> portDecorator) {
        this.configuration = new IdentityConfiguration(policy, Duration.ofMinutes(15));
        IdentityConfiguration.PortBundle ports = new IdentityConfiguration.PortBundle(
                accountStore, credentialStore, sessionStore, verificationStore, schoolStore, policyStore,
                membershipStore, hasher, verifier, tokenIssuer, tokenVerifier, hmacIndexer, evidence, otp,
                audit, idempotencyLog, events, clock, publishedAgreements, consentStore);
        if (portDecorator != null) {
            ports = java.util.Objects.requireNonNull(portDecorator.apply(ports), "decorated ports");
        }
        this.services = configuration.compose(ports, loginStateStore, unitOfWork);
        // 与生产装配同一后置注入点：登录审计 sink。
        this.services.identity().setLoginAuditSink(loginAudit);
    }

    public static IdentityHarness create() {
        return new IdentityHarness();
    }

    /** 收紧锁定阈值的配置：验证"锁定依据来自策略对象而不是硬编码常量"。 */
    public static IdentityHarness withLock(int maxAttempts, Duration lockFor) {
        IdentityPolicy base = IdentityPolicy.standard();
        return new IdentityHarness(new IdentityPolicy(base.accessTokenTtl(), base.refreshTokenTtl(),
                base.sessionAbsoluteTtl(), base.evidenceUploadWindow(), base.studentVerificationValidFor(),
                base.pendingReviewWindow(), base.accountDataRetention(),
                new LoginLockPolicy(maxAttempts, lockFor), base.minPasswordLength(), base.maxPasswordLength()));
    }

    /** 测试台预置的学校一律 ALLOWED：模拟 V69 之前的存量行（迁移默认值），锁定行为单独建校验证。 */
    public School seedSchool(long schoolId) {
        return schoolStore.insert(School.open(schoolId, nextId(), "学校-" + schoolId, null,
                School.MemberSwitchPolicy.ALLOWED, clock.now()));
    }

    public School seedSchool(long schoolId, SchoolStatus status) {
        School opened = seedSchool(schoolId);
        return schoolStore.update(opened.changeStatus(status, nextId(), "测试台预置状态", clock.now()),
                opened.version());
    }

    /** V69：按指定切校策略建校（LOCKED 行为用例的入口）。 */
    public School seedSchool(long schoolId, School.MemberSwitchPolicy memberSwitchPolicy) {
        return schoolStore.insert(School.open(schoolId, nextId(), "学校-" + schoolId, null,
                memberSwitchPolicy, clock.now()));
    }

    /** 注册（V-20 起携带默认同意清单：两条必同意协议 + 测试台默认版本）。 */
    public RegistrationResult register(String identifier, long homeSchoolId) {
        return services.identity().register(new IdentityApplicationService.RegisterCommand(identifier, PASSWORD,
                "同学" + identifier, homeSchoolId, ConsentFakes.registrationConsents()), trace("register"));
    }

    /** 注册 + 显式同意清单：同意校验用例的入口（缺失/版本不符由单测直接构造命令验证）。 */
    public RegistrationResult registerWithConsents(String identifier, long homeSchoolId,
                                                   java.util.List<com.feige.v2.identity.application.ConsentInput> consents) {
        return services.identity().register(new IdentityApplicationService.RegisterCommand(identifier, PASSWORD,
                "同学" + identifier, homeSchoolId, consents), trace("register-consents"));
    }

    public LoginResult login(String identifier) {
        return login(identifier, "dev-" + identifier, "fp-" + identifier);
    }

    public LoginResult login(String identifier, String deviceId, String fingerprint) {
        return services.identity().login(new IdentityApplicationService.LoginCommand(identifier, PASSWORD,
                new DeviceDescriptor(deviceId, fingerprint, deviceId), null), trace("login"));
    }

    /** 带伪造 schoolId 的登录：验证"请求体里的学校不参与安全判定"。 */
    public LoginResult loginClaimingSchool(String identifier, long claimedSchoolId) {
        return services.identity().login(new IdentityApplicationService.LoginCommand(identifier, PASSWORD,
                new DeviceDescriptor("dev-" + identifier, "fp-" + identifier, "手机"), claimedSchoolId),
                trace("login-claimed"));
    }

    /** 记一次失败的登录尝试：预期被 AUTH_INVALID_CREDENTIALS 拒绝，方法只负责把拒绝"触发"出来。 */
    public void loginWithWrongPassword(String identifier) {
        try {
            services.identity().login(new IdentityApplicationService.LoginCommand(identifier, "Wrong-Pass-1",
                    device("dev-" + identifier), null), trace("login-bad"));
        } catch (com.feige.v2.kernel.error.V2Exception expected) {
            // 只有契约约定的口令错误码可以吞掉；其他异常原样穿透，避免测试台掩盖接线缺陷。
            if (expected.errorCode() != ErrorCode.AUTH_INVALID_CREDENTIALS) {
                throw expected;
            }
        }
    }

    public AuthenticatedRequest authenticate(LoginResult login) {
        return services.tenants().authenticate(login.tokens().accessToken().value());
    }

    public AuthenticatedRequest authenticate(String accessTokenValue) {
        return services.tenants().authenticate(accessTokenValue);
    }

    public String accessToken(LoginResult login) {
        return login.tokens().accessToken().value();
    }

    public String refreshToken(LoginResult login) {
        return login.tokens().refreshToken().value();
    }

    /** 一次登录 → 后续调用所需的 (安全租户, 请求上下文) 对。 */
    public SessionContext context(LoginResult login) {
        AuthenticatedRequest request = authenticate(login);
        return new SessionContext(request.tenant(), request.toContext(traceId("ctx")));
    }

    public ActiveTenant actorOf(LoginResult login) {
        return context(login).tenant();
    }

    /** 提升当前学校的角色（模拟初始化脚本改关系表，仍走 CAS）；同校多角色时按确定性策略取生效关系。 */
    public TenantMembership promoteRole(PublicId accountId, long schoolId, ActorRole role) {
        TenantMembership existing = MembershipSelection.select(
                        membershipStore.findAllByAccountAndTenant(accountId, schoolId))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("缺少账号-学校关系"));
        TenantMembership promoted = new TenantMembership(existing.membershipId(), existing.accountId(),
                existing.schoolId(), role, existing.status(), existing.tenantVersion(), existing.platformWide(),
                accountId, existing.grantedAt(), existing.revokedAt(), "测试台初始化角色", existing.version() + 1);
        return membershipStore.update(promoted, existing.version());
    }

    /** 平台级授权：只授予跨校读取范围，不构成可切入的租户。 */
    public TenantMembership grantPlatformWide(PublicId accountId) {
        return membershipStore.insert(TenantMembership.grantPlatformWide(nextId(), accountId, accountId,
                clock.now()));
    }

    public AdminMfaService.EnrollmentView bindMfa(ActiveTenant actor, RequestContext ctx) {
        AdminMfaService.EnrollmentView view = services.adminMfa().startEnrollment(actor, ctx, PASSWORD);
        services.adminMfa().confirmEnrollment(actor, ctx,
                new AdminMfaService.ConfirmCommand(view.secretRef(), VALID_OTP));
        return view;
    }

    /** 注册 + 登录 + 提角色 + 绑 MFA：管理端用例的统一前置。 */
    public ManagedAdmin managedAdmin(String identifier, long schoolId, ActorRole role) {
        register(identifier, schoolId);
        LoginResult login = login(identifier);
        promoteRole(login.accountId(), schoolId, role);
        SessionContext holder = context(login);
        AdminMfaService.EnrollmentView enrollment = bindMfa(holder.tenant(), holder.context());
        return new ManagedAdmin(login, holder.tenant(), holder.context(), enrollment.secretRef());
    }

    public DeviceDescriptor device(String deviceId) {
        return new DeviceDescriptor(deviceId, "fp-" + deviceId, deviceId);
    }

    /** 与 {@link #login(String)} 默认设备一致的描述符。 */
    public DeviceDescriptor deviceOf(String identifier) {
        return new DeviceDescriptor("dev-" + identifier, "fp-" + identifier, "dev-" + identifier);
    }

    public void advance(Duration duration) {
        clock.advance(duration);
    }

    public RequestContext trace(String label) {
        return RequestContext.of(traceId(label));
    }

    /** 每次调用给出唯一 traceId：断言"某条审计属于这次请求"时才有可匹配的键。 */
    public String traceId(String label) {
        return label + '-' + (++traces);
    }

    public PublicId nextId() {
        return PublicId.random(clock.now().toEpochMilli(), random);
    }

    public DeviceSession session(PublicId sessionId) {
        return sessionStore.findBySessionId(sessionId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
    }

    public record SessionContext(ActiveTenant tenant, RequestContext context) {
    }

    public record ManagedAdmin(LoginResult login,
                               ActiveTenant tenant,
                               RequestContext context,
                               String mfaSecretRef) {
    }
}
