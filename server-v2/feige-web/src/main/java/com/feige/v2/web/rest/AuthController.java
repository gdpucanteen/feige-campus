package com.feige.v2.web.rest;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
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
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Principal;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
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
 */
@RestController
@RequestMapping("/api/v2/auth")
public class AuthController {

    private final IdentityApplicationService identity;
    private final TenantApplicationService tenants;
    private final StudentVerificationApplicationService profiles;

    public AuthController(IdentityApplicationService identity, TenantApplicationService tenants,
                          StudentVerificationApplicationService profiles) {
        this.identity = identity;
        this.tenants = tenants;
        this.profiles = profiles;
    }

    public record RegisterRequest(@NotBlank @Size(max = 64) String identifier,
                                  @NotBlank @Size(min = 8, max = 72) String password,
                                  @Size(max = 64) String displayName,
                                  @NotNull Long homeSchoolId,
                                  @NotBlank @Size(max = 128) String deviceId,
                                  @NotBlank @Size(max = 128) String deviceFingerprint,
                                  @Size(max = 64) String deviceLabel) {

        DeviceDescriptor device() {
            return new DeviceDescriptor(deviceId, deviceFingerprint, deviceLabel);
        }
    }

    public record LoginRequest(@NotBlank @Size(max = 64) String identifier,
                               @NotBlank @Size(max = 72) String password,
                               @NotBlank @Size(max = 128) String deviceId,
                               @NotBlank @Size(max = 128) String deviceFingerprint,
                               @Size(max = 64) String deviceLabel,
                               Long claimedSchoolId) {

        LoginCommand toCommand() {
            return new LoginCommand(identifier, password, new DeviceDescriptor(deviceId, deviceFingerprint, deviceLabel),
                    claimedSchoolId);
        }
    }

    public record RefreshRequest(@NotBlank @Size(max = 256) String refreshToken,
                                 @NotBlank @Size(max = 128) String deviceId,
                                 @NotBlank @Size(max = 128) String deviceFingerprint,
                                 @Size(max = 64) String deviceLabel) {

        RefreshCommand toCommand() {
            return new RefreshCommand(refreshToken, new DeviceDescriptor(deviceId, deviceFingerprint, deviceLabel));
        }
    }

    public record LogoutRequest(@NotNull String sessionId, boolean everywhere) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 72) String currentPassword,
                                        @NotBlank @Size(min = 8, max = 72) String newPassword) {
    }

    public record LoginView(String accountId, String displayName, String tenantId, String role, TokenView tokens) {
    }

    public record SessionListView(List<SessionView> sessions) {
    }

    public record SessionView(String sessionId, String deviceId, String label, int generation, String tenantId,
                              boolean current, boolean active, Instant lastSeenAt, Instant expiresAt) {
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegistrationResult register(@RequestBody @jakarta.validation.Valid RegisterRequest body,
                                       HttpServletRequest request) {
        RequestContext ctx = V2Requests.context(request);
        return identity.register(new RegisterCommand(body.identifier(), body.password(), body.displayName(),
                body.homeSchoolId()), ctx);
    }

    @PostMapping("/login")
    public LoginView login(@RequestBody @jakarta.validation.Valid LoginRequest body, HttpServletRequest request) {
        LoginResult result = identity.login(body.toCommand(), V2Requests.context(request));
        return new LoginView(result.accountId().value(), result.displayName(), V2Wire.tenant(result.tenantId()),
                result.role().name(), TokenView.of(result.tokens(), result.role()));
    }

    @PostMapping("/refresh")
    public TokenView refresh(@RequestBody @jakarta.validation.Valid RefreshRequest body, HttpServletRequest request) {
        return TokenView.of(identity.refresh(body.toCommand(), V2Requests.context(request)));
    }

    /**
     * 登出：撤销当前会话（{@code everywhere=true} 时撤销该账号全部会话）。
     *
     * <p>{@code ctx} 必须带 tokenId，否则 access 令牌会活到自己的过期时刻——"点了退出但还能用"就是从这里来的。
     */
    @PostMapping("/logout")
    public LogoutResult logout(@RequestBody @jakarta.validation.Valid LogoutRequest body, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        RequestContext ctx = V2Requests.context(request);
        return identity.logout(actor, ctx, new LogoutCommand(PublicId.parse(body.sessionId()), body.everywhere()));
    }

    @GetMapping("/sessions")
    public SessionListView sessions(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<SessionView> views = identity.listDeviceSessions(actor, V2Requests.context(request)).stream()
                .map(AuthController::toView)
                .toList();
        return new SessionListView(views);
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
    public SessionView session(@PathVariable String sessionId, HttpServletRequest request) {
        PublicId parsed;
        try {
            parsed = PublicId.parse(sessionId);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在");
        }
        ActiveTenant actor = V2Requests.tenant(request);
        return toView(identity.getDeviceSession(actor, V2Requests.context(request), parsed));
    }

    @PostMapping("/password")
    public PasswordChangeResult changePassword(@RequestBody @jakarta.validation.Valid ChangePasswordRequest body,
                                               HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return identity.changePassword(actor, V2Requests.context(request),
                new ChangePasswordCommand(body.currentPassword(), body.newPassword()));
    }

    /** 当前身份与服务端签发的租户上下文；两端客户端启动时都依赖这一条。 */
    @GetMapping("/me")
    public StudentVerificationApplicationService.CurrentProfile me(HttpServletRequest request) {
        return profiles.currentProfile(V2Requests.tenant(request));
    }

    @PostMapping("/schools/switch")
    public TenantSwitchView switchTenant(@RequestBody @jakarta.validation.Valid SwitchTenantRequest body,
                                         HttpServletRequest request) {
        V2Principal principal = V2Principal.from(request)
                .orElseThrow(() -> com.feige.v2.kernel.error.ErrorCode.TENANT_CONTEXT_MISSING.of("需要登录"));
        AuthenticatedRequest authenticated = new AuthenticatedRequest(principal.tenant(), principal.claims());
        TenantSwitchResult result = tenants.switchTenant(authenticated,
                V2Requests.context(request),
                new SwitchTenantCommand(body.targetSchoolId(), body.reason()));
        return new TenantSwitchView(V2Wire.tenant(result.tenant().tenantId()), result.tenant().tenantVersion(),
                TokenView.of(result.tokens()));
    }

    public record SwitchTenantRequest(@NotNull Long targetSchoolId, @Size(max = 200) String reason) {
    }

    public record TenantSwitchView(String tenantId, long tenantVersion, TokenView tokens) {
    }

    private static SessionView toView(DeviceSessionView view) {
        return new SessionView(view.sessionId().value(), view.deviceId(), view.deviceLabel(), view.generation(),
                V2Wire.tenant(view.tenantId()), view.current(), view.active(), view.issuedAt(), view.expiresAt());
    }
}
