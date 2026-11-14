package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.LoginLockPolicySource;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.School;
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
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 身份用例门面：注册、登录、令牌签发与轮换、登出、设备会话、封禁与注销。
 *
 * <p>四条贯穿全部方法的规则（R-14 第五刀拆分后仍由门面统一保证）：
 * <ol>
 *   <li>时刻一律取自 {@link TimeProvider}，本类不读系统时钟；</li>
 *   <li>安全租户/角色只来自服务端事实（{@code TenantMembership}），命令里的 {@code schoolId}
 *       只是"客户端以为自己在哪个学校"，最多用来写一条 DENIED 审计；</li>
 *   <li>撤销一律落到会话族与关系表，而不是只写令牌黑名单——黑名单会过期、会漏，会话是持久事实；</li>
 *   <li>失败计数与锁定落在 {@code principal_login_state}（经 {@code LoginStateRepository} 的
 *       条件更新），多步写（注册三步、管理端处置、refresh 轮换两写、改密/注销/登出）经
 *       {@link UnitOfWork} 同事务提交——凭据的 {@code version} 只在真实凭据变更（改密）时递增，
 *       登录成功只刷 {@code last_used_at}。</li>
 * </ol>
 *
 * <p><b>R-14 第五刀（2026-10-22）</b>：实现按簇迁到同包
 * {@link RegistrationService}（自注册三步写 + 幂等重放）、{@link SessionAuthService}
 * （口令/微信登录、刷新、登出、设备会话、改密、注销）、{@link AdminIdentityOpsService}
 * （会话全清、凭据重置、封禁/解封、禁言/解禁、账号详情）。本类保留**全部 public API/records**
 * 与 7 个后置注入 setter 做门面委托；审计/告警/锁定策略/异常码语义零改。
 *
 * <p><b>事务边界（BUG-02 修复，2026-10-22）</b>：{@code register} 的三步写仍由门面
 * {@link UnitOfWork#inTransaction} 包裹；<b>身份高风险多写</b>（管理端封禁/凭据重置/会话全清、
 * 改密/注销/登出、refresh 轮换两写）的写阶段边界落在同包服务内（{@link IdentityServiceSupport#inTransaction}），
 * 因为 MFA/权限门禁的失败计数与 DENIED 审计、refresh 重放/设备不匹配分支的族撤销必须在抛错后
 * 仍然持久化，不能并入会回滚的事务。每用例仅一层边界，不新增嵌套事务。
 */
public class IdentityApplicationService {

    private final UnitOfWork unitOfWork;
    private final IdentityServiceSupport support;
    private final RegistrationService registration;
    private final SessionAuthService sessionAuth;
    private final AdminIdentityOpsService adminOps;

    /**
     * 注册/登录总开关（forum_setting identity.registrationEnabled / identity.loginEnabled）。
     * 缺省 = 允许（既有单测不注入时行为不变）；装配层从设置中心热读注入。
     */
    private java.util.function.BooleanSupplier registrationEnabled = () -> true;
    private java.util.function.BooleanSupplier loginEnabled = () -> true;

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
                                      TimeProvider time,
                                      PublishedAgreementQueryPort publishedAgreements,
                                      ConsentRepository consents) {
        // 校验顺序与原构造器逐项一致（异常信息不变），再由支持类持有依赖。
        Objects.requireNonNull(accounts, "accounts");
        Objects.requireNonNull(credentials, "credentials");
        Objects.requireNonNull(memberships, "memberships");
        Objects.requireNonNull(schools, "schools");
        Objects.requireNonNull(sessions, "sessions");
        Objects.requireNonNull(loginStates, "loginStates");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        Objects.requireNonNull(hasher, "hasher");
        Objects.requireNonNull(verifier, "verifier");
        Objects.requireNonNull(tokens, "tokens");
        Objects.requireNonNull(tokenIssuer, "tokenIssuer");
        Objects.requireNonNull(audit, "audit");
        Objects.requireNonNull(idempotency, "idempotency");
        Objects.requireNonNull(adminMfa, "adminMfa");
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(time, "time");
        // V-20 同意闭环（PIPL 13/14）：注册必须同事务落同意事实——两个端口是注册硬依赖，
        // 未装配在组装期即抛 NPE fail-fast，绝不出现"同意校验被静默跳过"。
        Objects.requireNonNull(publishedAgreements, "publishedAgreements");
        Objects.requireNonNull(consents, "consents");
        this.support = new IdentityServiceSupport(accounts, credentials, memberships, schools, sessions,
                loginStates, hasher, verifier, tokens, tokenIssuer, audit, idempotency, adminMfa, ids, policy, time,
                this.unitOfWork, publishedAgreements, consents);
        this.registration = new RegistrationService(support);
        this.sessionAuth = new SessionAuthService(support, this::register);
        this.adminOps = new AdminIdentityOpsService(support);
    }

    // ------------------------------------------------------------------ 后置注入（保持原门面 API）

    public void setWechatLoginChannel(WechatGateway gateway, WechatBindingRepository bindings,
                                      long defaultSchoolId) {
        support.setWechatLoginChannel(gateway, bindings, defaultSchoolId);
    }

    public void setLoginAuditSink(LoginAuditPort loginAudit) {
        support.setLoginAuditSink(loginAudit);
    }

    public void setSecurityAlertSink(com.feige.v2.identity.port.SecurityAlertPort securityAlert) {
        support.setSecurityAlertSink(securityAlert);
    }

    public void setAlertSwitchSources(java.util.function.BooleanSupplier newDeviceEnabled,
                                      java.util.function.BooleanSupplier newIpEnabled) {
        support.setAlertSwitchSources(newDeviceEnabled, newIpEnabled);
    }

    public void setLoginLockPolicySource(LoginLockPolicySource source) {
        support.setLoginLockPolicySource(source);
    }

    public void setPasswordMinLengthSource(java.util.function.IntSupplier source) {
        support.setPasswordMinLengthSource(source);
    }

    /** 密码组成四开关（security_policy password_require_*）的门面委托：注册/改密/重置统一执行。 */
    public void setPasswordCompositionSource(
            java.util.function.Supplier<com.feige.v2.identity.domain.PasswordComposition> source) {
        support.setPasswordCompositionSource(source);
    }

    /**
     * 注册/登录总开关注入（2026-10-28 backlog）：热读 forum_setting。registrationEnabled=false 时
     * register 如实拒绝；loginEnabled=false 时 login 拒绝并提示系统维护中（既有安全校验不绕过）。
     */
    public void setFeatureFlags(java.util.function.BooleanSupplier registrationEnabled,
                                java.util.function.BooleanSupplier loginEnabled) {
        this.registrationEnabled = Objects.requireNonNull(registrationEnabled, "registrationEnabled");
        this.loginEnabled = Objects.requireNonNull(loginEnabled, "loginEnabled");
    }

    /** 业务指标端口：装配根在 compose 之后注入一次。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        support.setMetrics(metrics);
    }

    // ------------------------------------------------------------------ 注册

    /**
     * 注册：只落事实，不签发令牌。
     *
     * <p>依据：注册即登录会绕开失败计数、锁定与后续的设备会话审计，
     * 且注册端点是攻击者最容易批量打的入口，把签发留在登录之后才能统一门禁。
     */
    public RegistrationResult register(RegisterCommand cmd, RequestContext ctx) {
        // 注册总开关（forum_setting identity.registrationEnabled）：0=关闭自注册。在校验/幂等/落库之前
        // 如实抛 CONFLICT，绝不"注册了但没存"。默认 true=行为不变。
        if (!registrationEnabled.getAsBoolean()) {
            throw ErrorCode.CONFLICT.of("新用户注册当前关闭，请稍后再试");
        }
        Instant now = support.time.now();
        String identifier = Credential.normalize(cmd.identifier());
        support.requireAcceptablePassword(cmd.password(), identifier);
        String displayName = DomainGuard.requireNotNull(cmd.displayName(), ErrorCode.VALIDATION_FAILED, "展示名")
                .trim();

        String scopedKey = ctx.hasIdempotencyKey() ? ctx.scopedIdempotencyKey(identifier, "identity.register") : null;
        if (scopedKey != null) {
            IdempotentRequestLog.RecordedResult recorded = support.idempotency.find(scopedKey).orElse(null);
            if (recorded != null) {
                return registration.replayedRegistration(cmd, recorded);
            }
        }

        School school = support.schools.findBySchoolId(cmd.homeSchoolId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("学校 " + cmd.homeSchoolId() + " 不存在"));
        school.requireAcceptsWrites();
        if (support.credentials.identifierTaken(identifier)) {
            // 409 而不是 401：注册是本人发起的动作，需要知道"这个名字被占了"才能继续。
            throw ErrorCode.CONFLICT.of("登录名已被占用");
        }

        // 三步写（account → credential → membership）与幂等记录必须同一工作单元提交（HANDOFF §2.2）：
        // 中间崩溃留下"有账号没凭据"的死号，会让登录名被 identifierTaken 永久占住；幂等记录若在
        // 事务外先落，回滚后的注册会在重放时指向一个不存在的账号。异常（含并发注册的
        // uk_credential_identifier 409）原样穿透，由 UnitOfWork 回滚一切——不吞、不补、不 partially 成功。
        // 事务边界留在门面；具体三步写在 RegistrationService#registerInTx。
        return unitOfWork.inTransaction(
                () -> registration.registerInTx(cmd, ctx, identifier, displayName, school, scopedKey, now));
    }

    // ------------------------------------------------------------------ 登录 / 刷新 / 登出 / 会话

    /** 微信无感登陆：openid 已绑定 → 免密直登；未绑定按手机号认领或注册。渠道未配置 503 fail-closed。 */
    public WechatSessionResult wechatSession(WechatSessionCommand cmd, RequestContext ctx) {
        requireLoginOpen();
        return sessionAuth.wechatSession(cmd, ctx);
    }

    public LoginResult login(LoginCommand cmd, RequestContext ctx) {
        requireLoginOpen();
        return sessionAuth.login(cmd, ctx);
    }

    /**
     * 登录/停服总开关（forum_setting identity.loginEnabled）：0=拒绝一切新会话签发（密码登录与微信登录），
     * 如实抛 MAINTENANCE_MODE"系统维护中"。只拦新登录，不撤销既有会话（refresh 不拦）；既有失败计数/
     * 锁定/MFA 安全校验在放行后照常执行——维护闸不替代、不绕过安全校验。默认 true=行为不变。
     */
    private void requireLoginOpen() {
        if (!loginEnabled.getAsBoolean()) {
            throw ErrorCode.MAINTENANCE_MODE.of("系统维护中，暂时无法登录，请稍后再试");
        }
    }

    /** refresh 轮换：重放/换设备/租户版本变更都会撤销整族会话。 */
    public IssuedTokens refresh(RefreshCommand cmd, RequestContext ctx) {
        return sessionAuth.refresh(cmd, ctx);
    }

    /** 登出：撤当前会话族（含轮换出的兄弟），并把当前 access 令牌进黑名单。 */
    public LogoutResult logout(ActiveTenant actor, RequestContext ctx, LogoutCommand cmd) {
        return sessionAuth.logout(actor, ctx, cmd);
    }

    /** 设备会话列表：包含已撤销项，用户要能看到"这台设备上的旧登录态已经被踢掉"。 */
    public List<DeviceSessionView> listDeviceSessions(ActiveTenant actor, RequestContext ctx) {
        return sessionAuth.listDeviceSessions(actor, ctx);
    }

    public DeviceSessionView getDeviceSession(ActiveTenant actor, RequestContext ctx, PublicId sessionId) {
        return sessionAuth.getDeviceSession(actor, ctx, sessionId);
    }

    /** 吊销本人某台设备的会话（整族）；本人以外的会话一律 404，不泄露存在性。 */
    public int revokeDeviceSession(ActiveTenant actor, RequestContext ctx, PublicId sessionId) {
        return sessionAuth.revokeDeviceSession(actor, ctx, sessionId);
    }

    // ------------------------------------------------------------------ 管理端身份处置

    /** 吊销目标账号的全部设备会话（契约 REVOKE_SESSIONS，需 MFA 与必填理由）。 */
    public SessionRevocation revokeAllSessionsOf(ActiveTenant admin, RequestContext ctx,
                                                 RevokeSessionsCommand cmd) {
        return adminOps.revokeAllSessionsOf(admin, ctx, cmd);
    }

    /** 管理员重置目标账号凭据：返回一次性临时密码，投递后即丢弃（不入审计/日志/事件）。 */
    public AdminCredentialReset adminResetCredential(ActiveTenant admin, RequestContext ctx,
                                                     AdminResetCredentialCommand cmd) {
        return adminOps.adminResetCredential(admin, ctx, cmd);
    }

    public Account banAccount(ActiveTenant admin, RequestContext ctx, BanCommand cmd) {
        return adminOps.banAccount(admin, ctx, cmd);
    }

    public Account unbanAccount(ActiveTenant admin, RequestContext ctx, UnbanCommand cmd) {
        return adminOps.unbanAccount(admin, ctx, cmd);
    }

    /** 限时封禁到期自动解封（定时任务入口，无管理员身份）。 */
    public int liftExpiredBans(Instant now) {
        return adminOps.liftExpiredBans(now);
    }

    public Account muteAccount(ActiveTenant admin, RequestContext ctx, MuteCommand cmd) {
        return adminOps.muteAccount(admin, ctx, cmd);
    }

    public Account unmuteAccount(ActiveTenant admin, RequestContext ctx, UnmuteCommand cmd) {
        return adminOps.unmuteAccount(admin, ctx, cmd);
    }

    public AccountDetail adminAccountDetail(ActiveTenant admin, PublicId accountId) {
        return adminOps.adminAccountDetail(admin, accountId);
    }

    // ------------------------------------------------------------------ 自助改密 / 注销

    /** 改密码：passwordVersion 递增后旧 access 全部失效；除当前设备外的会话族一并撤销。 */
    public PasswordChangeResult changePassword(ActiveTenant actor, RequestContext ctx, ChangePasswordCommand cmd) {
        return sessionAuth.changePassword(actor, ctx, cmd);
    }

    /** 注销（软删）：只留墓碑，retentionUntil 前不做物理删除，本类不提供 hardDelete 入口。 */
    public Account deleteAccount(ActiveTenant actor, RequestContext ctx, DeleteAccountCommand cmd) {
        return sessionAuth.deleteAccount(actor, ctx, cmd);
    }

    // ------------------------------------------------------------------ records（公开模型，位置迁移不改字段）

    /**
     * 微信无感登陆命令。{@code consents} 仅 REGISTER 分支（新客建号）必填——老客直登不需要；
     * 新客缺同意清单由 {@code SessionAuthService} 显式 400（与账密注册同一同意门槛，绝不
     * 在微信链路静默建无同意记录的账号）。
     */
    public record WechatSessionCommand(String jsCode, String phoneCode, String deviceId,
                                       String deviceFingerprint, List<ConsentInput> consents) {

        public WechatSessionCommand {
            DomainGuard.requireText(jsCode, ErrorCode.VALIDATION_FAILED, "jsCode");
            DomainGuard.requireText(deviceId, ErrorCode.VALIDATION_FAILED, "deviceId");
            DomainGuard.requireText(deviceFingerprint, ErrorCode.VALIDATION_FAILED, "deviceFingerprint");
            phoneCode = phoneCode == null || phoneCode.isBlank() ? null : phoneCode;
            consents = consents == null ? null : List.copyOf(consents);
        }

        /** 兼容旧调用（老客直登/存量测试）：无同意清单；新客注册分支会显式拒绝。 */
        public WechatSessionCommand(String jsCode, String phoneCode, String deviceId,
                                    String deviceFingerprint) {
            this(jsCode, phoneCode, deviceId, deviceFingerprint, null);
        }
    }

    /** state=LOGIN 老客无感直登；state=REGISTER 新客建号（手机号已随微信授权取到）。 */
    public record WechatSessionResult(LoginResult login, String state) {

        public WechatSessionResult {
            Objects.requireNonNull(login, "login");
            Objects.requireNonNull(state, "state");
        }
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

    /**
     * 管理端账号详情投影：banned 复用 DISABLED 状态，不另设 banned 列。
     *
     * <p>{@code role} 是该校生效关系的角色名（无关系/无生效关系时为 {@code null}）：档案抽屉
     * 从内容审核台等入口深链打开时拿不到用户列表行，角色只能由服务端按账号补，前端不再
     * 拿"列表里恰好有这一行"当事实。
     */
    public record AccountDetail(PublicId accountId, long tenantId, String displayName,
                                boolean banned, String banReason, Instant bannedUntil,
                                Instant mutedUntil, String muteReason,
                                Instant registeredAt, Instant lastActiveAt, boolean mutedNow,
                                String role) {
    }

    /**
     * 注册命令（V-20 起 {@code consents} 必填）：同意清单由 {@code RegistrationService} 在注册
     * 事务内按 {@link ConsentRules} 逐条校验（docKey 词表 + 版本=当前 PUBLISHED 版本 + 必须覆盖
     * USER_AGREEMENT 与 PRIVACY_POLICY），不符 400 明细到条目并回滚整个注册。
     */
    public record RegisterCommand(String identifier, String password, String displayName, long homeSchoolId,
                                  List<ConsentInput> consents) {

        public RegisterCommand {
            Objects.requireNonNull(consents, "consents");
            consents = List.copyOf(consents);
        }

        /** 兼容旧调用（无同意清单）：仅存量测试/内部装配用；生产注册必须携带 consents。 */
        public RegisterCommand(String identifier, String password, String displayName, long homeSchoolId) {
            this(identifier, password, displayName, homeSchoolId, List.of());
        }

        /** 幂等指纹：排除口令本身，保留可区分请求体的字段；精确比较，不做哈希（碰撞会误返回首次结果）。 */
        public String fingerprint() {
            String consentFingerprint = consents.stream()
                    .map(consent -> consent.docKey() + "@" + consent.version())
                    .sorted()
                    .reduce((left, right) -> left + "," + right)
                    .orElse("");
            return "identifier=" + Credential.normalize(identifier)
                    + ";displayName=" + (displayName == null ? "" : displayName.trim())
                    + ";homeSchoolId=" + homeSchoolId
                    + ";consents=" + consentFingerprint;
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

    public record BanCommand(PublicId accountId, String reason, String otpCode, Integer durationMinutes) {

        /** 兼容旧调用：不传时长 = 永久封禁。 */
        public BanCommand(PublicId accountId, String reason, String otpCode) {
            this(accountId, reason, otpCode, null);
        }

        public BanCommand {
            DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "封禁原因");
            if (durationMinutes != null && (durationMinutes < 0 || durationMinutes > 5_256_000)) {
                throw ErrorCode.VALIDATION_FAILED.of("封禁时长必须在 0~5256000 分钟之间（0=永久）");
            }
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
