package com.feige.v2.web.rest;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.ConsentInput;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.ChangePasswordCommand;
import com.feige.v2.identity.application.IdentityApplicationService.DeviceSessionView;
import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutResult;
import com.feige.v2.identity.application.IdentityApplicationService.PasswordChangeResult;
import com.feige.v2.identity.application.IdentityApplicationService.RefreshCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegistrationResult;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.application.TenantApplicationService.SwitchTenantCommand;
import com.feige.v2.identity.application.TenantApplicationService.TenantSwitchResult;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Principal;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证与租户切换接口（附录B Task 4 的交付面）。
 *
 * <p>Controller 只做三件事：绑定请求体、取 {@link RequestContext}/{@link ActiveTenant}、调 application service。
 * 一旦这里出现"再查一次库""自己拼 where 条件""自己判角色"，就越过了访问策略，必须下沉回 service。
 *
 * <h2>字段名以契约为准，而且只有一份</h2>
 * <p>本类的请求/响应记录<b>逐字对齐</b> {@code packages/api-contract/openapi.yaml} 的身份类 schema
 * （{@code credential} 而不是 {@code password}、{@code nickname} 而不是 {@code displayName}、
 * {@code scope} 枚举而不是 {@code everywhere} 布尔、{@code targetTenantId} 而不是 {@code targetSchoolId}）。
 * 之前两边各写一套：契约是前端类型的唯一来源（{@code Schemas['AuthLoginRequest']}），
 * 而服务端读的是另一套名字，于是<b>按契约生成的客户端注册/登录必然 400</b>，
 * 而 MockMvc 测试直接构造服务端 DTO，永远测不到这道缝（见 check-contract-sync 的 D 段）。
 *
 * <p>契约里被删掉的字段（{@code smsCode}、{@code mfaCode}、{@code trustDevice}）不是"忘了实现"，
 * 是服务端没有任何消费路径：短信渠道未接入、MFA 走 {@code /auth/mfa/verify} 两步、设备信任没有判定模型。
 * 留着它们只会让客户端以为"填了就生效"。
 */
@RestController
@RequestMapping("/api/v2/auth")
public class AuthController {

    /** 契约 {@code AuthTokens.tokenType} 的唯一取值。 */
    private static final String BEARER_TOKEN_TYPE = "Bearer";

    private final IdentityApplicationService identity;
    private final TenantApplicationService tenants;
    private final StudentVerificationApplicationService profiles;
    private final com.feige.v2.identity.application.CaptchaService captcha;
    /**
     * 验证码闸开关，默认<b>强制</b>。唯一合法的关闭场景是 Docker-backed 集成测试台架
     * （E2E 台架读不出图片里的 4 位码——这正是"明文不出服务"的设计结果），由测试配置
     * 显式置 {@code feige.v2.identity.captcha-required=false} 并随哑值字段过契约校验。
     * 生产/staging 配置缺失时按 true 收紧，不存在"忘配了就裸奔"的通道。
     */
    private final boolean captchaRequired;

    public AuthController(IdentityApplicationService identity, TenantApplicationService tenants,
                          StudentVerificationApplicationService profiles,
                          com.feige.v2.identity.application.CaptchaService captcha,
                          @org.springframework.beans.factory.annotation.Value(
                                  "${feige.v2.identity.captcha-required:true}") boolean captchaRequired) {
        this.identity = identity;
        this.tenants = tenants;
        this.profiles = profiles;
        this.captcha = captcha;
        this.captchaRequired = captchaRequired;
    }

    // ------------------------------------------------------------------ 请求体（字段名一律取契约，见类注释）

    /**
     * 契约 {@code AuthRegisterRequest}。
     *
     * <p>注册不签发令牌（契约 201 是 {@code AuthRegistrationResult}）；
     * {@code homeSchoolId} 走 TenantId 线格式（十进制字符串），因为 BIGINT 过 2^53 会在 JS 侧静默失真。
     * {@code consents} 必填（V-20 同意闭环）：逐条校验在 identity 侧 {@code registerInTx} 内完成，
     * 版本必须等于当前 PUBLISHED 版本（400 明细到条目）——版本取值来自
     * GET /api/v2/agreements/consents-required。
     */
    public record RegisterRequest(@NotBlank @Size(max = 32) String phone,
                                  @NotBlank @Size(max = 32) String nickname,
                                  @NotBlank @Size(min = 8, max = 64) String credential,
                                  @NotBlank @Size(max = 20) String homeSchoolId,
                                  @NotNull @Size(max = 5) @Valid List<ConsentItem> consents) {

        RegisterCommand toCommand() {
            return new RegisterCommand(phone, credential, nickname, tenantIdOf(homeSchoolId),
                    consents.stream().map(item -> new ConsentInput(item.docKey(), item.version())).toList());
        }
    }

    /** 契约 {@code ConsentInput}（注册与微信会话两条注册链路共用同一形状）。 */
    public record ConsentItem(@NotBlank @Size(max = 64) String docKey,
                              @NotBlank @Size(max = 32) String version) {
    }

    /**
     * 契约 {@code AuthLoginRequest}。设备两件套必填：{@code DeviceSession#sameDevice} 在刷新时比对
     * "同一个 deviceId 且同一个指纹"，不匹配即撤销整条会话族——登录时不登记设备，第一次刷新就把自己踢下线。
     *
     * <p>图形验证码两件套必填（V71）：答案在服务端只有 BCrypt 摘要，校验在 {@link #login} 里
     * 先于口令校验；一次尝试即作废，答错客户端必须重新拉图。
     */
    public record LoginRequest(@NotBlank @Size(max = 64) String identifier,
                               @NotBlank @Size(max = 128) String credential,
                               @NotBlank @Size(max = 128) String deviceId,
                               @NotBlank @Size(max = 128) String deviceFingerprint,
                               @Size(max = 64) String deviceName,
                               @NotBlank @Size(max = 64) String captchaId,
                               @NotBlank @Size(max = 8) String captchaCode) {

        LoginCommand toCommand(HttpServletRequest request) {
            // getRemoteAddr 已是 framework RemoteIpValve 还原后的真实客户端地址（与限流/审计同口径）。
            return new LoginCommand(identifier, credential,
                    new DeviceDescriptor(deviceId, deviceFingerprint, deviceName), null,
                    request.getRemoteAddr(), request.getHeader("User-Agent"));
        }
    }

    /** 契约 {@code AuthRefreshRequest}：轮换必须由签发时的同一台设备发起。 */
    public record RefreshRequest(@NotBlank @Size(max = 2048) String refreshToken,
                                 @NotBlank @Size(max = 128) String deviceId,
                                 @NotBlank @Size(max = 128) String deviceFingerprint) {

        RefreshCommand toCommand() {
            return new RefreshCommand(refreshToken, new DeviceDescriptor(deviceId, deviceFingerprint, null));
        }
    }

    /**
     * 契约 {@code AuthLogoutRequest}：撤销范围用枚举表达，而不是一个 {@code everywhere} 布尔。
     *
     * <p>{@code sessionId} 缺席时撤的是<b>当前令牌所属会话</b>（从已验签上下文取），
     * 绝不接受"客户端任选一个 sessionId"——那等于把别人的会话 ID 当成撤销入口。
     */
    public record LogoutRequest(@NotNull Scope scope, @Size(max = 36) String sessionId) {

        /** 契约 {@code AuthLogoutRequest.scope} 取值域。 */
        public enum Scope {
            CURRENT_SESSION, ALL_SESSIONS
        }
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 72) String currentPassword,
                                        @NotBlank @Size(min = 8, max = 72) String newPassword) {
    }

    /**
     * 契约 {@code AuthDeleteAccountRequest}：注销请求体。
     *
     * <p>{@code reason} 必填（{@link com.feige.v2.identity.application.IdentityApplicationService.DeleteAccountCommand}
     * 的构造守卫）：用于审计日志与法务留存，不能空着——空原因等于把"为什么注销"这个合规事实丢了。
     */
    public record DeleteAccountRequest(@NotBlank @Size(max = 500) String reason) {
    }

    /** 契约 {@code SchoolSwitchRequest}：目标学校是 TenantId 线格式。 */
    public record SwitchTenantRequest(@NotBlank @Size(max = 20) String targetTenantId) {
    }

    // ------------------------------------------------------------------ 响应体（契约形状）

    /**
     * 契约 {@code AuthTokens}：令牌的唯一对外形状。
     *
     * <p>{@code tokenType} 必填恒为 Bearer、有效期以<b>秒数</b>而不是两个绝对时刻下发：客户端要的是
     * "还能用多久"，相减的口径由服务端一次定死，不让每台客户端各按自己的时钟算（漂移会把刷新时机算偏）。
     */
    public record AuthTokensView(String accessToken, String refreshToken, String tokenType, long expiresInSeconds,
                                 String tenantId, long tenantVersion) {

        static AuthTokensView of(IssuedTokens tokens) {
            long seconds = tokens.accessToken().expiresAt().getEpochSecond() - tokens.issuedAt().getEpochSecond();
            return new AuthTokensView(tokens.accessToken().value(), tokens.refreshToken().value(),
                    BEARER_TOKEN_TYPE, Math.max(0L, seconds), V2Wire.tenant(tokens.tenantId()), tokens.tenantVersion());
        }

        @Override
        public String toString() {
            return "AuthTokensView{tenant=" + tenantId + ", expiresInSeconds=" + expiresInSeconds + '}';
        }
    }

    /** 契约 {@code AuthSessionTokens}（登录响应 = AuthTokens + 本次会话）。 */
    public record AuthSessionTokensView(String accessToken, String refreshToken, String tokenType,
                                        long expiresInSeconds, String tenantId, long tenantVersion,
                                        AuthSessionView session) {

        static AuthSessionTokensView of(LoginResult result) {
            IssuedTokens tokens = result.tokens();
            AuthTokensView base = AuthTokensView.of(tokens);
            // 这里的会话只带签发时已成立的事实；deviceName/IP/最后活跃由 GET /auth/sessions 从会话行读，
            // 在响应里凭请求参数补一份就是第二个真源。
            return new AuthSessionTokensView(base.accessToken(), base.refreshToken(), base.tokenType(),
                    base.expiresInSeconds(), base.tenantId(), base.tenantVersion(),
                    new AuthSessionView(tokens.sessionId().value(), null, AuthSessionView.STATUS_ACTIVE, true,
                            base.tenantId(), tokens.issuedAt(), null));
        }
    }

    /** 契约 {@code AuthRegistrationResult}：注册成功但尚未登录。 */
    public record AuthRegistrationView(String accountId, String nickname, String tenantId) {
    }

    /** 契约 {@code AuthSession}（{@code trusted}/{@code ipMasked}/{@code clientVersion} 没有服务端事实，不下发）。 */
    public record AuthSessionView(String id, String deviceName, String status, boolean current, String tenantId,
                                  Instant createdAt, Instant lastSeenAt) {

        static final String STATUS_ACTIVE = "ACTIVE";
        static final String STATUS_REVOKED = "REVOKED";
        static final String STATUS_EXPIRED = "EXPIRED";

        static AuthSessionView of(DeviceSessionView view) {
            // REVOKED 与 EXPIRED 必须在服务端分清楚：客户端据此区分"这台设备已被踢掉"与"该重新登录了"。
            String status = view.revokedReason() != null ? STATUS_REVOKED : view.active() ? STATUS_ACTIVE : STATUS_EXPIRED;
            // lastSeenAt 留空：会话行只有 issuedAt/expiresAt，"最后一次活跃"没有事实源，
            // 拿签发时间冒充会让用户以为这台设备今天还在用。
            return new AuthSessionView(view.sessionId().value(), view.deviceLabel(), status, view.current(),
                    V2Wire.tenant(view.tenantId()), view.issuedAt(), null);
        }
    }

    /** 契约 {@code AuthSessionListResponse}：账号的设备会话数量有限，一次全给，因此 hasMore 恒 false。 */
    public record AuthSessionListView(List<AuthSessionView> items, boolean hasMore) {
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthRegistrationView register(@RequestBody @jakarta.validation.Valid RegisterRequest body,
                                         HttpServletRequest request) {
        RegistrationResult created = identity.register(body.toCommand(), V2Requests.context(request));
        return new AuthRegistrationView(created.accountId().value(), created.displayName(),
                V2Wire.tenant(created.homeSchoolId()));
    }

    @PostMapping("/login")
    public AuthSessionTokensView login(@RequestBody @jakarta.validation.Valid LoginRequest body,
                                       HttpServletRequest request) {
        // 匿名自动化门禁先于身份用例：验证码不过，口令校验不发生（也不计登录失败——
        // 失败计数语义属于"真人口令输错"，脚本撞闸走限流与验证码成本）。
        if (captchaRequired) {
            captcha.requireValid(com.feige.v2.identity.domain.CaptchaChallenge.PURPOSE_AUTH,
                    body.captchaId(), body.captchaCode());
        }
        return AuthSessionTokensView.of(identity.login(body.toCommand(request), V2Requests.context(request)));
    }

    /** 契约 {@code AuthCaptchaIssue}：图片以 PNG data URL 表达，客户端直接作为 img src。 */
    public record AuthCaptchaView(String captchaId, String imagePngDataUrl, long expiresInSeconds) {
    }

    @GetMapping("/captcha")
    public AuthCaptchaView captcha() {
        com.feige.v2.identity.application.CaptchaService.IssuedCaptcha issued = captcha.issue();
        return new AuthCaptchaView(issued.captchaId(), issued.imagePngDataUrl(), issued.expiresInSeconds());
    }

    /**
     * 微信无感登陆（契约 {@code POST /api/v2/auth/wechat/session}，V56，weapp 专用）。
     *
     * <p>判定全部在 {@code IdentityApplicationService#wechatSession}：老客（openid 已绑定）
     * 200 直登；新客未带手机号授权码 409 AUTH_WECHAT_NEED_PHONE（客户端拉起微信手机号授权
     * 按钮后携 phoneCode + 新 jsCode 重发）；微信渠道未配置 503 fail-closed。
     */
    @PostMapping("/wechat/session")
    public WechatSessionView wechatSession(@RequestBody @jakarta.validation.Valid WechatSessionRequest body,
                                           HttpServletRequest request) {
        var outcome = identity.wechatSession(body.toCommand(), V2Requests.context(request));
        return WechatSessionView.of(outcome);
    }

    /**
     * 契约 {@code AuthWechatSessionRequest}：phoneCode 仅新客注册时随重发请求携带；
     * {@code consents} 同样仅 REGISTER 分支必填（V-20：老客直登不需要，新客缺清单 400——
     * 微信链路与账密注册同一同意门槛，绝不静默建无同意记录的账号）。
     */
    public record WechatSessionRequest(
            @NotBlank @Size(max = 512) String jsCode,
            @Size(max = 512) String phoneCode,
            @NotBlank @Size(max = 128) String deviceId,
            @NotBlank @Size(max = 128) String deviceFingerprint,
            @Size(max = 5) @Valid List<ConsentItem> consents) {

        IdentityApplicationService.WechatSessionCommand toCommand() {
            return new IdentityApplicationService.WechatSessionCommand(
                    jsCode, phoneCode, deviceId, deviceFingerprint,
                    consents == null ? null
                            : consents.stream().map(item -> new ConsentInput(item.docKey(), item.version())).toList());
        }
    }

    /** 契约 {@code AuthWechatSessionResponse}：tokens 形状与账密登录完全一致（平铺）+ state 标记。 */
    public record WechatSessionView(String accessToken, String refreshToken, String tokenType,
                                    long expiresInSeconds, String tenantId, long tenantVersion,
                                    AuthSessionView session, String state) {

        static WechatSessionView of(IdentityApplicationService.WechatSessionResult outcome) {
            AuthSessionTokensView base = AuthSessionTokensView.of(outcome.login());
            return new WechatSessionView(base.accessToken(), base.refreshToken(), base.tokenType(),
                    base.expiresInSeconds(), base.tenantId(), base.tenantVersion(), base.session(),
                    outcome.state());
        }
    }

    @PostMapping("/refresh")
    public AuthTokensView refresh(@RequestBody @jakarta.validation.Valid RefreshRequest body,
                                  HttpServletRequest request) {
        return AuthTokensView.of(identity.refresh(body.toCommand(), V2Requests.context(request)));
    }

    /**
     * 登出：撤当前会话或该账号全部会话，返回 204。
     *
     * <p>{@code ctx} 必须带 tokenId，否则 access 令牌会活到自己的过期时刻——"点了退出但还能用"就是从这里来的。
     *
     * <p>客户端提交别的 sessionId 直接拒：撤销入口只能是"自己这条令牌所属的会话"，
     * 否则会话 ID 就成了可枚举的撤销目标。
     */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestBody @jakarta.validation.Valid LogoutRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RequestContext ctx = V2Requests.context(request);
        PublicId own = ctx.sessionId();
        if (body.sessionId() != null && !body.sessionId().isBlank()) {
            PublicId claimed = PublicId.parse(body.sessionId());
            if (!claimed.equals(own)) {
                throw ErrorCode.ACCESS_DENIED.of("只能撤销当前令牌所属的会话");
            }
        }
        identity.logout(actor, ctx, new LogoutCommand(own, body.scope() == LogoutRequest.Scope.ALL_SESSIONS));
    }

    @GetMapping("/sessions")
    public AuthSessionListView sessions(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<AuthSessionView> views = identity.listDeviceSessions(actor, V2Requests.context(request)).stream()
                .map(AuthSessionView::of)
                .toList();
        return new AuthSessionListView(views, false);
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeSession(@PathVariable String sessionId, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        identity.revokeDeviceSession(actor, V2Requests.context(request), PublicId.parse(sessionId));
    }

    /**
     * 查询单个设备会话（契约 {@code getAuthSession}）：只能看到本人会话。
     *
     * <p>畸形 ID、他人会话、不存在的会话一律 404：契约只声明了 401/404 两个错误分支，
     * 且区分"存在但不属于你"会帮探测者确认会话 ID 的存在性。
     */
    @GetMapping("/sessions/{sessionId}")
    public AuthSessionView session(@PathVariable String sessionId, HttpServletRequest request) {
        PublicId parsed;
        try {
            parsed = PublicId.parse(sessionId);
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在");
        }
        ActiveTenant actor = V2Requests.tenant(request);
        return AuthSessionView.of(identity.getDeviceSession(actor, V2Requests.context(request), parsed));
    }

    @PostMapping("/password")
    public PasswordChangeResult changePassword(@RequestBody @jakarta.validation.Valid ChangePasswordRequest body,
                                               HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return identity.changePassword(actor, V2Requests.context(request),
                new ChangePasswordCommand(body.currentPassword(), body.newPassword()));
    }

    /**
     * 账号注销（{@code DELETE /api/v2/auth/account}，合规硬要求——《个人信息保护法》第十五条）。
     *
     * <p>服务端做的事（{@code SessionAuthService.deleteAccount}）：
     * <ol>
     *   <li>软删账号（{@code account.markDeleted}，留墓碑，{@code retentionUntil} 前不物理删）；</li>
     *   <li>撤销该账号全部会话族（{@code tokenIssuer.revokeAllForAccount}）；</li>
     *   <li>把当前 access 令牌加入黑名单（{@code denyAccessToken}）——注销后 token 立即失效，
     *       不等过期；</li>
     *   <li>写审计日志（{@code identity.account.delete}，含原因与 retentionUntil）。</li>
     * </ol>
     *
     * <p>前端必须二次确认（弹窗明示"帖子/订单/钱包余额/聊天记录将按法规处理，操作不可撤销"），
     * 幂等键由客户端 IdempotencyKey 头带上——重复提交同一幂等键不会二次注销（账号已是 DELETED
     * 状态，{@code markDeleted} 的状态机会拒绝迁移）。
     *
     * <p>返回 204 No Content：注销成功后客户端应立即清 token/缓存并 reLaunch 到登录页。
     */
    @DeleteMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAccount(@RequestBody @jakarta.validation.Valid DeleteAccountRequest body,
                              HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        identity.deleteAccount(actor, V2Requests.context(request),
                new IdentityApplicationService.DeleteAccountCommand(body.reason()));
    }

    /** 当前身份与服务端签发的租户上下文；两端客户端启动时都依赖这一条。 */
    @GetMapping("/me")
    public StudentVerificationApplicationService.CurrentProfile me(HttpServletRequest request) {
        return profiles.currentProfile(V2Requests.tenant(request));
    }

    /**
     * 切换学校并换发新令牌（契约响应就是 {@code AuthTokens}——新租户与版本已经在里面）。
     */
    @PostMapping("/schools/switch")
    public AuthTokensView switchTenant(@RequestBody @jakarta.validation.Valid SwitchTenantRequest body,
                                       HttpServletRequest request) {
        V2Principal principal = V2Principal.from(request)
                .orElseThrow(() -> ErrorCode.TENANT_CONTEXT_MISSING.of("需要登录"));
        AuthenticatedRequest authenticated = new AuthenticatedRequest(principal.tenant(), principal.claims());
        TenantSwitchResult result = tenants.switchTenant(authenticated,
                V2Requests.context(request),
                new SwitchTenantCommand(tenantIdOf(body.targetTenantId()), null));
        return AuthTokensView.of(result.tokens());
    }

    // ------------------------------------------------------------------ 私有

    /**
     * TenantId 线格式 → 服务端 long。契约把它定成十进制字符串（BIGINT 过 2^53 会在 JS 侧静默失真），
     * 因此入口必须显式解析，并且把非法值判成 400 而不是让 NumberFormatException 冒成 500。
     */
    private static long tenantIdOf(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!trimmed.matches("[0-9]{1,19}")) {
            throw ErrorCode.VALIDATION_FAILED.of("租户标识必须是十进制整数字符串");
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException overflow) {
            throw ErrorCode.VALIDATION_FAILED.of("租户标识超出可表示范围");
        }
    }
}
