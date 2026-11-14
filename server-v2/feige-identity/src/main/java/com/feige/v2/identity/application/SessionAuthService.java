package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.ChangePasswordCommand;
import com.feige.v2.identity.application.IdentityApplicationService.DeleteAccountCommand;
import com.feige.v2.identity.application.IdentityApplicationService.DeviceSessionView;
import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutResult;
import com.feige.v2.identity.application.IdentityApplicationService.PasswordChangeResult;
import com.feige.v2.identity.application.IdentityApplicationService.RefreshCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegistrationResult;
import com.feige.v2.identity.application.IdentityApplicationService.WechatSessionCommand;
import com.feige.v2.identity.application.IdentityApplicationService.WechatSessionResult;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 认证与会话写路径（R-14 第五刀：从 {@link IdentityApplicationService} 抽出）。
 *
 * <p><b>边界</b>：登录/刷新/登出/设备会话/改密/注销/微信无感登陆的方法体逐行迁移；
 * 微信新客注册经构造器注入的 {@code registerCall}（门面 {@code register}）走门面事务边界。
 * 后置注入的审计/告警/锁定策略源统一来自 {@link IdentityServiceSupport}，门面 setter 行为不变。
 *
 * <p><b>事务边界（BUG-02 修复，2026-10-22）</b>：以下写阶段经
 * {@link IdentityServiceSupport#inTransaction} 包成一层，异常原样穿透、失败整体回滚：
 * <ul>
 *   <li>{@link #refresh} 的 {@code sessions.update(旧会话 ROTATED) + sessions.insert(新会话)} 两写——
 *       防止"旧会话已轮换、新会话不存在"的半程；</li>
 *   <li>{@link #logout} 的会话族撤销 + access 黑名单 + 审计；</li>
 *   <li>{@link #changePassword} 的凭据轮换 + 逐族撤销其他设备 + 黑名单 + 审计；</li>
 *   <li>{@link #deleteAccount} 的软删 + 会话全撤 + 黑名单 + 审计。</li>
 * </ul>
 * 边界<b>刻意不包含</b>前置门禁的副作用：改密错口令的失败计数、refresh 重放/设备不匹配/过期
 * 分支的族撤销与审计、登出时"会话不属于本人"的 DENIED 审计，都发生在边界外——这些事实必须
 * 在用例抛错后仍然持久化（否则 BUG-02 的修复会制造"安全预算被回滚"的新缺陷）。
 * 每个用例只开一层：{@code JooqUnitOfWork} 虽支持"加入外层"的嵌套传播，本上下文不依赖它。
 */
final class SessionAuthService {

    private final IdentityServiceSupport support;
    private final BiFunction<RegisterCommand, RequestContext, RegistrationResult> registerCall;

    SessionAuthService(IdentityServiceSupport support,
                       BiFunction<RegisterCommand, RequestContext, RegistrationResult> registerCall) {
        this.support = Objects.requireNonNull(support, "support");
        this.registerCall = Objects.requireNonNull(registerCall, "registerCall");
    }

    // ------------------------------------------------------------------ 微信无感登陆（V56）

    public WechatSessionResult wechatSession(WechatSessionCommand cmd, RequestContext ctx) {
        var gateway = support.wechatGateway;
        if (gateway == null || support.wechatBindings == null) {
            support.metrics.authLogin("wechat", "failure");
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("微信登陆渠道未配置");
        }
        String openid = gateway.codeToSession(cmd.jsCode()).openid();
        var binding = support.wechatBindings.findByOpenid(openid);
        if (binding.isPresent()) {
            return new WechatSessionResult(wechatIssueFor(binding.get().tenantId(),
                    binding.get().accountId(), cmd, ctx.traceId()), "LOGIN");
        }
        if (cmd.phoneCode() == null) {
            support.metrics.authLogin("wechat", "failure");
            throw ErrorCode.AUTH_WECHAT_NEED_PHONE.of("微信新客需授权手机号完成注册");
        }
        String phone = canonicalAuthorizedPhone(gateway.phoneNumber(cmd.phoneCode()));
        Credential existing = support.credentials.findByIdentifier(Credential.normalize(phone)).orElse(null);
        if (existing != null) {
            // 认领既有账号：微信手机号授权即本人持有该号码的证明，绑上 openid 后免密直登。
            Account claimed = support.accounts.findById(existing.accountId())
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + existing.credentialId()));
            claimed.requireActive(support.time.now());
            if (support.wechatBindings.findByAccount(claimed.tenantId(), claimed.accountId()).isPresent()) {
                // uk_wechat_account：一个账号只认一个微信号，后来的微信号不得免密进同一账号。
                support.metrics.authLogin("wechat", "failure");
                throw ErrorCode.CONFLICT.of("该手机号已绑定其他微信号，请用原微信号登录");
            }
            support.wechatBindings.insert(claimed.tenantId(), claimed.accountId(), openid);
            support.audit.record(new AuditTrailPort.AuditFact(claimed.accountId(), ActorRole.STUDENT,
                    claimed.tenantId(), "identity.wechat.claim", "wechat_binding", openid,
                    "微信手机号认领既有账号并绑定 openid", support.time.now(), ctx.traceId(),
                    AuditTrailPort.Outcome.ALLOWED));
            return new WechatSessionResult(
                    wechatIssueFor(claimed.tenantId(), claimed.accountId(), cmd, ctx.traceId()), "LOGIN");
        }
        var created = registerCall.apply(new RegisterCommand(phone, randomSecret(),
                "微信用户_" + openid.substring(openid.length() - 4), support.wechatDefaultSchoolId,
                requireRegistrationConsents(cmd)), ctx);
        support.wechatBindings.insert(created.homeSchoolId(), created.accountId(), openid);
        support.audit.record(new AuditTrailPort.AuditFact(created.accountId(), ActorRole.STUDENT,
                created.homeSchoolId(), "identity.wechat.bind", "wechat_binding", openid,
                "微信无感注册并绑定 openid", support.time.now(), ctx.traceId(), AuditTrailPort.Outcome.ALLOWED));
        return new WechatSessionResult(wechatIssueFor(created.homeSchoolId(), created.accountId(),
                cmd, ctx.traceId()), "REGISTER");
    }

    /**
     * 微信新客注册分支的同意门槛（V-20）：与账密注册同一张清单要求，逐条校验在
     * {@code RegistrationService#registerInTx} 里做；这里只挡"完全没带"——老客直登
     * 不经过本方法，不受影响。
     */
    private static List<ConsentInput> requireRegistrationConsents(WechatSessionCommand cmd) {
        if (cmd.consents() == null || cmd.consents().isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "缺少协议同意信息：新用户注册必须同意用户服务协议与隐私政策（consents）");
        }
        return cmd.consents();
    }

    /**
     * 微信 openid 免密签发链：按账号取凭据，绑定或注册后共用。
     *
     * <p><b>锁定口径（2026-10-30 定，与口令链/管理 MFA 同一张失败预算表、不同的闸）</b>：
     * {@code principal_login_state} 只拦截"可被猜的因素"——口令登录与 TOTP 验码先查锁再记失败；
     * 微信 openid 是微信侧签发、不可猜的独立身份证明，本路径<b>不查口令锁</b>：否则攻击者拿登录名
     * 连打 5 次错口令，就能把账号主人在锁定期内一并挡在免密登陆之外（把锁定变成可用性武器）。
     * 成功签发则与其余身份证明同口径 {@code resetOnSuccess}——证明强度不低于口令，沿用同一清零语义；
     * 该结论由 {@code WechatSessionLoginTest} 的"锁定后免密可登且清零"用例钉住。
     */
    private LoginResult wechatIssueFor(long tenantId, PublicId accountId, WechatSessionCommand cmd, String traceId) {
        Instant now = support.time.now();
        Credential credential = support.credentials.findByAccountId(accountId)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("微信绑定缺少凭据: " + accountId));
        Account account = support.accounts.findById(credential.accountId())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + credential.credentialId()));
        account.requireActive(support.time.now());
        support.schools.findBySchoolId(account.tenantId())
                .orElseThrow(() -> ErrorCode.TENANT_DISABLED.of("账号归属学校不存在"))
                .requireAcceptsWrites();
        TenantMembership home = MembershipSelection.select(
                        support.memberships.findAllByAccountAndTenant(account.accountId(), account.tenantId()))
                .orElseThrow(() -> ErrorCode.ACCESS_DENIED.of("账号未归属任何可登录学校"));
        support.loginStates.resetOnSuccess(account.accountId());
        support.credentials.markUsed(credential.credentialId(), now);
        DeviceDescriptor device = new DeviceDescriptor(cmd.deviceId(), cmd.deviceFingerprint(), "微信无感登陆");
        Account touched = support.accounts.update(account.recordSuccessfulLogin(now), account.version());
        IssuedTokens tokens = support.tokenIssuer.openFamily(touched, credential, home, device);
        support.audit.record(new AuditTrailPort.AuditFact(touched.accountId(), home.role(), touched.tenantId(),
                "identity.wechat.login", "device_session", tokens.sessionId().value(), "微信 openid 登陆",
                now, traceId, AuditTrailPort.Outcome.ALLOWED));
        support.metrics.authLogin("wechat", "success");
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
        IdentityServiceSupport.RANDOM.nextBytes(raw);
        StringBuilder hex = new StringBuilder(36);
        // 服务端生成的占位口令同样要过安全策略里的四个组成开关：
        // 前缀 Wx- 固定提供大写、小写与特殊字符，后缀 9 保证数字，剩余 32 位十六进制提供熵。
        // 纯十六进制（小写+数字）在开启"必须含大写"后会直接被策略拒掉，微信无感注册随之 500。
        hex.append("Wx-");
        for (byte item : raw) {
            hex.append(String.format("%02x", item));
        }
        hex.append('9');
        return hex.toString();
    }

    // ------------------------------------------------------------------ 口令登录

    public LoginResult login(LoginCommand cmd, RequestContext ctx) {
        Instant now = support.time.now();
        String identifier = Credential.normalize(cmd.identifier());
        DeviceDescriptor device = Objects.requireNonNull(cmd.device(), "device");
        String ipPrefix = ipPrefixOf(cmd.clientIp());
        String userAgent = truncate(cmd.userAgent(), 256);
        Credential credential = support.credentials.findByIdentifier(identifier).orElse(null);
        if (credential == null) {
            // 假校验：不花这份时间，"用户名不存在"会在响应延迟上直接暴露出来。
            support.verifier.burnComparableVerificationTime(cmd.password());
            auditSystemDenied(identifier, now, ctx.traceId(), "登录名不存在");
            recordLoginAttempt(null, 0L, identifier, false, "登录名不存在", ipPrefix, device,
                    userAgent, false, null, ctx.traceId(), now);
            support.metrics.authLogin("password", "failure");
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        Account account = support.accounts.findById(credential.accountId())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("凭据缺少对应账号: " + credential.credentialId()));
        if (cmd.clientClaimedSchoolId() != null && cmd.clientClaimedSchoolId() != account.tenantId()) {
            // 客户端提交的 schoolId 只留下痕迹，绝不参与判定。
            auditSystemDenied(identifier, now, ctx.traceId(),
                    "请求体 schoolId=" + cmd.clientClaimedSchoolId() + " 被忽略，安全租户=" + account.tenantId());
        }
        // 锁定判定基于持久化的登录状态（principal_login_state），而不是凭据行上的读模型快照：
        // 失败计数由多实例共享，重启不归零（HANDOFF §2.1）。
        if (support.loginStates.findByAccount(account.accountId())
                .map(state -> state.isLockedAt(now))
                .orElse(false)) {
            // 锁定态也必须先做口令等时校验，再分流：
            // 口令错误一律回 401 掩码（与"登录名不存在"同码同文案），否则攻击者用 5 次错口令
            // 就能把"账号存在且已锁"与"账号不存在"区分开（LOGIN_LOCKED 只在持正确口令时返回，
            // 那是账号持有人自己的信息，不构成枚举信道）。
            boolean passwordMatches = support.verifier.matches(cmd.password(), credential.passwordDigest());
            if (!passwordMatches) {
                auditSystemDenied(identifier, now, ctx.traceId(), "凭据处于锁定期且口令错误");
                recordLoginAttempt(account.accountId(), account.tenantId(), identifier, false,
                        "账号处于锁定期且口令错误", ipPrefix, device, userAgent, false, null, ctx.traceId(), now);
                support.metrics.authLogin("password", "failure");
                throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
            }
            auditSystemDenied(identifier, now, ctx.traceId(), "凭据处于锁定期");
            recordLoginAttempt(account.accountId(), account.tenantId(), identifier, false,
                    "账号处于锁定期", ipPrefix, device, userAgent, false, null, ctx.traceId(), now);
            support.metrics.authLogin("password", "failure");
            throw ErrorCode.LOGIN_LOCKED.of("账号因连续失败已锁定 "
                    + support.currentLockPolicy().lockDuration().toMinutes() + " 分钟，请稍后重试");
        }
        if (!support.verifier.matches(cmd.password(), credential.passwordDigest())) {
            // 失败计数走 LoginStateRepository 的条件更新（CAS + 重读重试在适配器内收敛）：
            // 并发失败共享同一预算，且绝不以 OPTIMISTIC_LOCK_CONFLICT 打断登录失败路径——
            // 旧实现每次失败 bump credential.version，并发时反而抛出假 409。
            LoginLockPolicy lockPolicy = support.currentLockPolicy();
            PrincipalLoginState punished = support.loginStates.recordFailure(account.accountId(),
                    account.tenantId(), lockPolicy, now);
            boolean lockedNow = punished.isLockedAt(now);
            if (lockedNow) {
                auditSystemDenied(identifier, now, ctx.traceId(),
                        "连续失败达到 " + lockPolicy.maxFailedAttempts() + " 次，锁定生效");
            }
            recordLoginAttempt(account.accountId(), account.tenantId(), identifier, false,
                    lockedNow ? "密码错误，已触发锁定" : "密码错误", ipPrefix, device, userAgent,
                    false, null, ctx.traceId(), now);
            support.metrics.authLogin("password", "failure");
            // 锁定与否不通过 401 文案区分：否则未登录者可以据此枚举哪些登录名存在。
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("账号或密码错误");
        }
        // 口令通过后才暴露账号状态，避免"先猜用户名再确认是否存在"。
        account.requireActive(support.time.now());
        support.schools.findBySchoolId(account.tenantId())
                .orElseThrow(() -> ErrorCode.TENANT_DISABLED.of("账号归属学校不存在"))
                .requireAcceptsWrites();
        TenantMembership home = MembershipSelection.select(
                        support.memberships.findAllByAccountAndTenant(account.accountId(), account.tenantId()))
                .orElseThrow(() -> ErrorCode.ACCESS_DENIED.of("账号未归属任何可登录学校"));
        support.loginStates.resetOnSuccess(account.accountId());
        // 成功登录只刷 last_used_at：credential.version 只属于真实凭据变更（改密），
        // 登录递增它会让并发登录互抛假乐观锁冲突。
        support.credentials.markUsed(credential.credentialId(), now);
        Account touched = support.accounts.update(account.recordSuccessfulLogin(now), account.version());
        IssuedTokens tokens = support.tokenIssuer.openFamily(touched, credential, home, device);
        support.audit.record(new AuditTrailPort.AuditFact(touched.accountId(), home.role(), touched.tenantId(),
                "identity.login", "device_session", tokens.sessionId().value(), "口令校验通过", now, ctx.traceId(),
                AuditTrailPort.Outcome.ALLOWED));
        // 异常登录判定：该账号此前从未在同一设备指纹或同一 /24 IP 上成功登录过。
        // V91：两个维度拆开判定，新设备/新 IP 各自由对应开关决定是否升级为管理员告警。
        boolean priorDevice = support.loginAudit == null
                || support.loginAudit.hasPriorDeviceLogin(touched.accountId(), device.fingerprintHash());
        boolean priorIp = support.loginAudit == null
                || support.loginAudit.hasPriorIpLogin(touched.accountId(), ipPrefix);
        boolean newDevice = !priorDevice;
        boolean newIp = !priorIp;
        boolean anomaly = newDevice || newIp;
        recordLoginAttempt(touched.accountId(), touched.tenantId(), identifier, true, null, ipPrefix,
                device, userAgent, anomaly, anomaly ? "新设备或新 IP 登录" : null, ctx.traceId(), now);
        emitLoginAlertIfSwitchedOn(touched, identifier, newDevice, newIp, device, ipPrefix, ctx.traceId(), now);
        support.metrics.authLogin("password", "success");
        return new LoginResult(touched.accountId(), touched.displayName(), touched.tenantId(), home.role(), tokens);
    }

    /** 记一条结构化登录审计；sink 未注入时短路。审计写失败绝不能阻断登录主流程。 */
    private void recordLoginAttempt(PublicId accountId, long tenantId, String identifier, boolean success,
                                    String failureReason, String ipPrefix, DeviceDescriptor device,
                                    String userAgent, boolean anomaly, String anomalyReason,
                                    String traceId, Instant now) {
        var sink = support.loginAudit;
        if (sink == null) {
            return;
        }
        try {
            // PII 最小化：login_audit 的 identifier 落库前脱敏（手机 138****1234 / 邮箱 a***@x.com）。
            // 查找仍走凭据表的 HMAC 索引，明文登录名不再进审计表，管理端登录日志也随之只下发展示值。
            String maskedIdentifier = com.feige.v2.identity.domain.LoginIdentifierMasker.mask(identifier);
            sink.record(new com.feige.v2.identity.port.LoginAuditPort.LoginAuditEntry(PublicId.random(), accountId,
                    tenantId, maskedIdentifier, success, failureReason, ipPrefix, device.deviceId(),
                    device.fingerprintHash(), userAgent, anomaly, anomalyReason, traceId, now));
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
        var sink = support.securityAlert;
        if (sink == null) {
            return;
        }
        // 告警正文面向管理员，登录名先脱敏：手机 -> 138****1234，邮箱 -> a***@example.com。
        String maskedIdentifier = com.feige.v2.identity.domain.LoginIdentifierMasker.mask(identifier);
        try {
            if (newDevice && support.newDeviceAlertEnabled.getAsBoolean()) {
                sink.emit(new com.feige.v2.identity.port.SecurityAlertPort.SecurityAlert(
                        touched.accountId(), touched.tenantId(), maskedIdentifier, touched.displayName(),
                        com.feige.v2.identity.port.SecurityAlertPort.Kind.NEW_DEVICE,
                        device.deviceId(), ipPrefix, now, traceId));
            }
            if (newIp && support.newIpAlertEnabled.getAsBoolean()) {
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

    private void auditSystemDenied(String identifier, Instant now, String traceId, String reason) {
        // security_event.detail 虽加密落库，仍按登录审计同一 PII 口径先脱敏再写，
        // 避免"换一张表就漏明文"的二次泄露面。
        support.audit.record(new AuditTrailPort.SystemActorFact("identity-login", 0L, "identity.login", "credential",
                com.feige.v2.identity.domain.LoginIdentifierMasker.mask(Credential.normalize(identifier)),
                reason, now, traceId, AuditTrailPort.Outcome.DENIED));
    }

    // ------------------------------------------------------------------ 刷新与登出

    /**
     * refresh 轮换。
     *
     * <p>重放判定：提交的明文能按哈希查到会话，但该会话已不是 ACTIVE，即视为同一明文被第二次使用。
     * 此时不区分"是本人重复提交还是攻击者"，一律撤销整条会话族——最坏情况只是让用户重新登录，
     * 而漏判的代价是攻击者拿到持久凭据。
     */
    public IssuedTokens refresh(RefreshCommand cmd, RequestContext ctx) {
        Instant now = support.time.now();
        if (cmd.refreshToken() == null || cmd.refreshToken().isBlank()) {
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("缺少刷新令牌");
        }
        String hash = support.tokens.hashRefreshToken(cmd.refreshToken());
        DeviceSession presented = support.sessions.findByRefreshTokenHash(hash)
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("刷新令牌不属于任何会话"));
        if (presented.status() == SessionStatus.REVOKED) {
            boolean replay = presented.revokedReason() == RevocationReason.ROTATED;
            support.tokenIssuer.revokeFamily(presented.familyId(), presented.accountId(), RevocationReason.REFRESH_REPLAY);
            support.audit.record(new AuditTrailPort.AuditFact(presented.accountId(), ActorRole.STUDENT,
                    presented.tenantId(),
                    replay ? "identity.refresh.replay" : "identity.refresh.revoked",
                    "device_session", presented.sessionId().value(),
                    "会话族 " + presented.familyId() + " 已整体撤销", now, ctx.traceId(),
                    AuditTrailPort.Outcome.DENIED));
            throw (replay ? ErrorCode.AUTH_REFRESH_REPLAY : ErrorCode.AUTH_TOKEN_REVOKED)
                    .of(replay ? "刷新令牌重复使用，该设备的全部会话已撤销" : "会话已被撤销");
        }
        if (presented.isExpired(now)) {
            support.sessions.findBySessionId(presented.sessionId())
                    .flatMap(session -> session.tryRevoke(presented.accountId(), RevocationReason.EXPIRED, now))
                    .ifPresent(session -> support.sessions.update(session, presented.version()));
            throw ErrorCode.AUTH_TOKEN_EXPIRED.of("刷新令牌已过期，请重新登录");
        }
        DeviceDescriptor device = Objects.requireNonNull(cmd.device(), "device");
        if (!presented.sameDevice(device)) {
            support.tokenIssuer.revokeFamily(presented.familyId(), presented.accountId(),
                    RevocationReason.REFRESH_REPLAY);
            support.audit.record(new AuditTrailPort.AuditFact(presented.accountId(), ActorRole.STUDENT,
                    presented.tenantId(), "identity.refresh.deviceMismatch", "device_session",
                    presented.sessionId().value(), "刷新令牌离开原设备，会话族已撤销", now, ctx.traceId(),
                    AuditTrailPort.Outcome.DENIED));
            throw ErrorCode.AUTH_REFRESH_REPLAY.of("刷新令牌与设备指纹不匹配，会话已全部撤销");
        }
        Account account = support.accounts.findById(presented.accountId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("账号不存在"));
        account.requireActive(support.time.now());
        Credential credential = support.credentials.findByAccountId(account.accountId())
                .orElseThrow(() -> ErrorCode.AUTH_TOKEN_REVOKED.of("账号缺少登录凭据"));
        TenantMembership membership = MembershipSelection.select(
                        support.memberships.findAllByAccountAndTenant(account.accountId(), presented.tenantId()))
                .orElseThrow(() -> ErrorCode.TENANT_SWITCH_NOT_ALLOWED.of("该会话所属学校关系已不存在"));
        if (!membership.versionMatches(presented.tenantVersion())) {
            support.tokenIssuer.revokeFamily(presented.familyId(), account.accountId(),
                    RevocationReason.STALE_TENANT);
            throw ErrorCode.AUTH_TOKEN_REVOKED.of("租户版本已变更，请重新登录");
        }
        // 轮换的 update(旧会话 ROTATED) + insert(新会话 ACTIVE) 必须同一事务：只成功一半会留下
        // "旧会话已死、新会话不存在"的半程，而重放检测依赖旧行仍然存在（BUG-02）。
        // 上面的重放/设备不匹配/过期分支在边界外：它们抛错前落的族撤销与审计必须持久化。
        return support.inTransaction(() -> support.tokenIssuer.rotate(presented, account, credential, membership));
    }

    /** 登出：撤当前会话族（含轮换出的兄弟），并把当前 access 令牌进黑名单。 */
    public LogoutResult logout(ActiveTenant actor, RequestContext ctx, LogoutCommand cmd) {
        Instant now = support.time.now();
        // 会话归属校验（含不属于自己的 DENIED 审计）在边界外：ACCESS_DENIED 抛出后审计必须留痕。
        DeviceSession session = cmd.everywhere() ? null : requireOwnSession(actor, ctx, cmd.sessionId());
        // 撤销 + 黑名单 + 动作审计同一事务：任一失败不留下"会话已撤但令牌未拉黑 / 审计缺行"。
        return support.inTransaction(() -> {
            int revoked = cmd.everywhere()
                    ? support.tokenIssuer.revokeAllForAccount(actor.actorId(), actor.actorId(),
                            RevocationReason.LOGOUT_EVERYWHERE)
                    : support.tokenIssuer.revokeFamily(session.familyId(), actor.actorId(),
                            RevocationReason.LOGOUT);
            support.tokenIssuer.denyAccessToken(ctx.tokenId(), support.tokenExpiryOf(ctx));
            support.audit.allow(actor, "identity.logout", "account", actor.actorId().value(),
                    cmd.everywhere() ? "退出所有设备" : "退出当前设备", now, ctx.traceId());
            return new LogoutResult(revoked, cmd.everywhere());
        });
    }

    // ------------------------------------------------------------------ 设备会话

    /** 设备会话列表：包含已撤销项，用户要能看到"这台设备上的旧登录态已经被踢掉"。 */
    public List<DeviceSessionView> listDeviceSessions(ActiveTenant actor, RequestContext ctx) {
        Instant now = support.time.now();
        List<DeviceSessionView> views = new ArrayList<>();
        for (DeviceSession session : support.sessions.findByAccount(actor.actorId())) {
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
        DeviceSession session = support.sessions.findBySessionId(sessionId)
                .filter(candidate -> candidate.belongsTo(actor.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        return new DeviceSessionView(session.sessionId(), session.familyId(), session.deviceId(),
                session.deviceLabel(), session.generation(), session.tenantId(), session.tenantVersion(),
                Objects.equals(ctx.sessionId(), session.sessionId()), session.isActive(support.time.now()),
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
     * 审计文案一行都没落过库。管理端要清别人的登录态走 {@code revokeAllSessionsOf}
     * （契约 {@code REVOKE_SESSIONS}，带真正的 MFA 口令与审计）。
     *
     * @return 被撤销的会话数（整族）
     */
    public int revokeDeviceSession(ActiveTenant actor, RequestContext ctx, PublicId sessionId) {
        Instant now = support.time.now();
        DomainGuard.requireNotNull(sessionId, ErrorCode.VALIDATION_FAILED, "设备会话标识");
        DeviceSession session = support.sessions.findBySessionId(sessionId)
                .filter(candidate -> candidate.belongsTo(actor.actorId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        int revoked = support.tokenIssuer.revokeFamily(session.familyId(), actor.actorId(), RevocationReason.LOGOUT);
        support.audit.record(new AuditTrailPort.AuditFact(actor.actorId(), actor.role(), actor.tenantId(),
                "identity.session.revoke", "device_session", sessionId.value(),
                "本人吊销", now, ctx.traceId(), AuditTrailPort.Outcome.ALLOWED));
        return revoked;
    }

    // ------------------------------------------------------------------ 自助改密与注销

    /**
     * 改密码：{@code passwordVersion} 递增后，所有旧 access 令牌在下一次校验即失效；
     * 除当前设备外的会话族一并撤销。
     */
    public PasswordChangeResult changePassword(ActiveTenant actor, RequestContext ctx, ChangePasswordCommand cmd) {
        Instant now = support.time.now();
        Credential credential = support.credentials.findByAccountId(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号缺少登录凭据"));
        if (!support.verifier.matches(cmd.currentPassword(), credential.passwordDigest())) {
            // 与登录失败同一条持久化路径：改密时的错口令同样计入失败预算（HANDOFF §2.1）。
            // 该写必须留在事务边界外——否则"改密失败"抛错会把失败计数一起回滚。
            support.loginStates.recordFailure(actor.actorId(), actor.tenantId(), support.currentLockPolicy(), now);
            throw ErrorCode.AUTH_INVALID_CREDENTIALS.of("当前密码不正确");
        }
        support.requireAcceptablePassword(cmd.newPassword(), credential.identifier());
        // 摘要计算（BCrypt）在事务外完成，避免长 CPU 工作占用数据库连接。
        Credential rotated = credential.rotatePassword(support.hasher.hash(cmd.newPassword()), actor.actorId(), now);
        // 凭据轮换 + 其他设备逐族撤销 + access 黑名单 + 审计同一事务：循环中途失败不得留下
        // "密码已换、其他设备会话仍可轮换"的窗口（BUG-02）。当前会话保留由 ctx.sessionId() 判定。
        return support.inTransaction(() -> {
            Credential saved = support.credentials.update(rotated, credential.version());
            // 当前口令已被证明正确：与登录成功同口径清失败预算，
            // 否则"错 4 次后改密成功"会带着 4 次残值，下一次输错就直接锁定。
            support.loginStates.resetOnSuccess(actor.actorId());
            int revokedOtherSessions = revokeOtherSessions(actor, ctx);
            support.tokenIssuer.denyAccessToken(ctx.tokenId(), support.tokenExpiryOf(ctx));
            support.audit.allow(actor, "identity.password.change", "credential",
                    credential.credentialId().value(), "口令旋转，同时撤销其他设备会话", now, ctx.traceId());
            return new PasswordChangeResult(saved.passwordVersion(), revokedOtherSessions,
                    ctx.sessionId() != null);
        });
    }

    /** 撤销除当前设备外的全部活跃会话族；返回实际撤销的会话条数（仅用于回执，不参与判定）。 */
    private int revokeOtherSessions(ActiveTenant actor, RequestContext ctx) {
        int revoked = 0;
        for (DeviceSession session : support.sessions.findByAccount(actor.actorId())) {
            if (ctx.sessionId() != null && ctx.sessionId().equals(session.sessionId())) {
                continue;
            }
            if (session.status() == SessionStatus.ACTIVE) {
                revoked += support.tokenIssuer.revokeFamily(session.familyId(), actor.actorId(),
                        RevocationReason.PASSWORD_ROTATED);
            }
        }
        return revoked;
    }

    /**
     * 注销（软删）。
     *
     * <p>只留墓碑：账本、订单、审核记录必须继续能追溯到这个账号，
     * 所以 {@code retentionUntil} 之前不做物理删除，本类也不提供任何 hardDelete 入口。
     */
    public Account deleteAccount(ActiveTenant actor, RequestContext ctx, DeleteAccountCommand cmd) {
        Instant now = support.time.now();
        Account account = support.accounts.findById(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
        Account deleted = account.markDeleted(actor.actorId(), cmd.reason(), now,
                support.policy.accountDataRetention());
        // 软删 + 会话全撤 + access 黑名单 + 审计同一事务：注销后不得留下仍可轮换的登录态。
        return support.inTransaction(() -> {
            Account saved = support.accounts.update(deleted, account.version());
            support.tokenIssuer.revokeAllForAccount(actor.actorId(), actor.actorId(),
                    RevocationReason.ACCOUNT_DELETED);
            support.tokenIssuer.denyAccessToken(ctx.tokenId(), support.tokenExpiryOf(ctx));
            support.audit.allow(actor, "identity.account.delete", "account", actor.actorId().value(),
                    cmd.reason() + "；数据保留至 " + saved.retentionUntil(), now, ctx.traceId());
            return saved;
        });
    }

    private DeviceSession requireOwnSession(ActiveTenant actor, RequestContext ctx, PublicId fallback) {
        PublicId sessionId = fallback != null ? fallback : ctx.sessionId();
        DomainGuard.requireNotNull(sessionId, ErrorCode.VALIDATION_FAILED, "设备会话标识");
        DeviceSession session = support.sessions.findBySessionId(sessionId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));
        if (!session.belongsTo(actor.actorId())) {
            support.audit.deny(actor, "identity.logout", "device_session", sessionId.value(),
                    "会话不属于当前账号", support.time.now(), ctx.traceId());
            throw ErrorCode.ACCESS_DENIED.of("不能吊销其他账号的设备会话");
        }
        return session;
    }
}
