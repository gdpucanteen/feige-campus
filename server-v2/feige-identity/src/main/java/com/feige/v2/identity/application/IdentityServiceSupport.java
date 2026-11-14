package com.feige.v2.identity.application;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.LoginLockPolicySource;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.identity.port.ConsentRepository;
import com.feige.v2.identity.port.CredentialRepository;
import com.feige.v2.identity.port.DeviceSessionRepository;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.identity.port.LoginStateRepository;
import com.feige.v2.identity.port.PasswordHasher;
import com.feige.v2.identity.port.PasswordVerifier;
import com.feige.v2.identity.port.PublishedAgreementQueryPort;
import com.feige.v2.identity.port.SchoolRepository;
import com.feige.v2.identity.port.TenantMembershipRepository;
import com.feige.v2.identity.port.TokenIssuer;
import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.identity.port.WechatGateway;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 身份上下文写路径共享装配与共用辅助（R-14 第五刀：{@link IdentityApplicationService} 拆分）。
 *
 * <p><b>职责</b>：集中持有原门面构造器的依赖、7 个后置注入的 volatile 通道/策略源与共享辅助
 * （锁定策略读取、密码边界、access 令牌过期时刻、SecureRandom）。三个写服务
 * （{@link RegistrationService}/{@link SessionAuthService}/{@link AdminIdentityOpsService}）都只引用本类，
 * 而不互相复制端口；门面的 public setter 仍保留在门面上、转发到这里——**装配 API 零变化**。
 *
 * <p><b>事务边界（BUG-02 修复，2026-10-22）</b>：本类持有门面注入的 {@link UnitOfWork}，但
 * **不自行开边界**；只提供 {@link #inTransaction} 让服务把"写阶段"包成一层。边界归属分两类：
 * <ol>
 *   <li>{@code register} 的三步写仍在门面 {@code IdentityApplicationService#register}；</li>
 *   <li>管理端处置（封禁/凭据重置/会话全清）、改密/注销/登出、refresh 轮换两写：边界在服务方法内，
 *       且<b>只包落库/撤销/审计</b>——MFA 门禁的失败计数与 DENIED 审计、跨校拒绝审计、
 *       refresh 重放/设备不匹配/过期的撤销事实都必须穿透异常持久化，不能并入会回滚的事务。</li>
 * </ol>
 * 每个用例仍然只开一层边界：{@code JooqUnitOfWork} 的嵌套语义是"加入外层"（PROPAGATION_REQUIRED），
 * 但本上下文不依赖该传播——服务写阶段不再调用任何其它 {@code inTransaction}。
 */
final class IdentityServiceSupport {

    /** 临时密码/随机口令的随机源：SecureRandom 线程安全，可被并发注册与管理端重置共享。 */
    static final SecureRandom RANDOM = new SecureRandom();

    final AccountRepository accounts;
    final CredentialRepository credentials;
    final TenantMembershipRepository memberships;
    final SchoolRepository schools;
    final DeviceSessionRepository sessions;
    final LoginStateRepository loginStates;
    final PasswordHasher hasher;
    final PasswordVerifier verifier;
    final TokenIssuer tokens;
    final SessionTokenIssuer tokenIssuer;
    final AuditTrailPort audit;
    final IdempotentRequestLog idempotency;
    final AdminMfaService adminMfa;
    final DomainEventFactory ids;
    final IdentityPolicy policy;
    final TimeProvider time;
    /** 门面注入的同一个工作单元实例；服务只在写阶段经 {@link #inTransaction} 借它开一层边界。 */
    final UnitOfWork unitOfWork;

    /** 协议「当前已发布版本」查询端口（V-20）：注册/再同意校验 version 与 agreement_document 对齐。 */
    final PublishedAgreementQueryPort publishedAgreements;
    /** 用户同意事实仓储（V-20）：注册三步写同事务内落 consent。 */
    final ConsentRepository consents;

    /** 微信通道（装配根后置注入）：gateway/bindings 缺一即渠道不可用，fail-closed 503。 */
    volatile WechatGateway wechatGateway;
    volatile WechatBindingRepository wechatBindings;
    volatile long wechatDefaultSchoolId;

    /** 登录安全审计 sink（装配根后置注入；未注入时短路为 no-op）。 */
    volatile LoginAuditPort loginAudit;

    /** 登录安全告警 sink（V91；未注入时告警短路，写失败绝不阻断登录主流程）。 */
    volatile com.feige.v2.identity.port.SecurityAlertPort securityAlert;

    /** 新设备/新 IP 告警开关源（V91）：默认 true，与 security_policy 默认一致。 */
    volatile BooleanSupplier newDeviceAlertEnabled = () -> true;
    volatile BooleanSupplier newIpAlertEnabled = () -> true;

    /** 登录锁定策略动态源（V88）：未注入时回落固定策略，行为与改造前逐字一致。 */
    volatile LoginLockPolicySource lockPolicySource;

    /** 动态密码最小长度源（V88）：-1 表示无配置、回落 {@link IdentityPolicy#minPasswordLength()}。 */
    volatile IntSupplier passwordMinLengthSource = () -> -1;

    /** 动态口令组成策略源（V88 四个 password_require_* 开关）：未注入时按缺省组合。 */
    volatile java.util.function.Supplier<com.feige.v2.identity.domain.PasswordComposition>
            passwordCompositionSource =
            () -> com.feige.v2.identity.domain.PasswordComposition.DEFAULTS;

    /** 登录结果埋点（method=wechat/password, result=success/failure）：默认 noop。 */
    volatile V2Metrics metrics = V2Metrics.noop();

    IdentityServiceSupport(AccountRepository accounts,
                           CredentialRepository credentials,
                           TenantMembershipRepository memberships,
                           SchoolRepository schools,
                           DeviceSessionRepository sessions,
                           LoginStateRepository loginStates,
                           PasswordHasher hasher,
                           PasswordVerifier verifier,
                           TokenIssuer tokens,
                           SessionTokenIssuer tokenIssuer,
                           AuditTrailPort audit,
                           IdempotentRequestLog idempotency,
                           AdminMfaService adminMfa,
                           DomainEventFactory ids,
                           IdentityPolicy policy,
                           TimeProvider time,
                           UnitOfWork unitOfWork,
                           PublishedAgreementQueryPort publishedAgreements,
                           ConsentRepository consents) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.schools = Objects.requireNonNull(schools, "schools");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.loginStates = Objects.requireNonNull(loginStates, "loginStates");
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
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        // V-20 同意闭环：两个端口都是注册硬依赖——缺装配在组装期就炸（fail-fast），
        // 不允许"没接 consent 仓储就静默跳过同意校验"。
        this.publishedAgreements = Objects.requireNonNull(publishedAgreements, "publishedAgreements");
        this.consents = Objects.requireNonNull(consents, "consents");
    }

    // ------------------------------------------------------------------ 后置注入（门面转发）

    void setWechatLoginChannel(WechatGateway gateway, WechatBindingRepository bindings, long defaultSchoolId) {
        this.wechatGateway = Objects.requireNonNull(gateway, "gateway");
        this.wechatBindings = Objects.requireNonNull(bindings, "bindings");
        if (defaultSchoolId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("微信注册默认学校非法: " + defaultSchoolId);
        }
        this.wechatDefaultSchoolId = defaultSchoolId;
    }

    void setLoginAuditSink(LoginAuditPort loginAudit) {
        this.loginAudit = Objects.requireNonNull(loginAudit, "loginAudit");
    }

    void setSecurityAlertSink(com.feige.v2.identity.port.SecurityAlertPort securityAlert) {
        this.securityAlert = Objects.requireNonNull(securityAlert, "securityAlert");
    }

    void setAlertSwitchSources(BooleanSupplier newDeviceEnabled, BooleanSupplier newIpEnabled) {
        this.newDeviceAlertEnabled = Objects.requireNonNull(newDeviceEnabled, "newDeviceEnabled");
        this.newIpAlertEnabled = Objects.requireNonNull(newIpEnabled, "newIpEnabled");
    }

    void setLoginLockPolicySource(LoginLockPolicySource source) {
        this.lockPolicySource = Objects.requireNonNull(source, "lockPolicySource");
    }

    void setPasswordMinLengthSource(IntSupplier source) {
        this.passwordMinLengthSource = Objects.requireNonNull(source, "source");
    }

    void setPasswordCompositionSource(
            java.util.function.Supplier<com.feige.v2.identity.domain.PasswordComposition> source) {
        this.passwordCompositionSource = Objects.requireNonNull(source, "source");
    }

    void setMetrics(V2Metrics metrics) {
        this.metrics = metrics == null ? V2Metrics.noop() : metrics;
    }

    // ------------------------------------------------------------------ 共享辅助

    /**
     * 高风险多写用例的写阶段事务边界：action 抛出的异常原样穿透（错误码/文案不改写），
     * 成功即提交、失败即回滚——具体语义由装配注入的 {@link UnitOfWork} 实现决定。
     *
     * <p><b>调用纪律</b>：只允许包住已经过 MFA/权限/状态门禁之后的落库、会话撤销与动作审计；
     * 门禁自身的失败计数与 DENIED 审计、refresh 重放/设备不匹配/过期的撤销事实都必须留在边界外，
     * 否则会随业务动作的异常一起回滚（等于把安全预算与拒绝证据交还给攻击者）。每个用例只开一层。
     */
    <T> T inTransaction(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        return unitOfWork.inTransaction(action);
    }

    LoginLockPolicy currentLockPolicy() {
        LoginLockPolicySource source = this.lockPolicySource;
        return source == null ? policy.loginLockPolicy() : source.current();
    }

    /** 黑名单条目只需活到令牌自然过期；拿不到声明时退化为一个 access 周期。 */
    Instant tokenExpiryOf(RequestContext ctx) {
        return ctx.tokenExpiresAt() != null ? ctx.tokenExpiresAt() : time.now().plus(policy.accessTokenTtl());
    }

    /** 口令边界：BCrypt 只吃前 72 字节，超长的"长口令"实际强度会被截断，因此上限收在 64。 */
    void requireAcceptablePassword(String raw, String identifier) {
        int configuredMin = passwordMinLengthSource.getAsInt();
        PasswordAcceptance.requireAcceptable(policy, configuredMin, passwordCompositionSource.get(), raw,
                identifier);
    }
}
