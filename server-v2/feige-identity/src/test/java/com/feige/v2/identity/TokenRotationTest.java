package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.PASSWORD;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.VALID_OTP;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static com.feige.v2.identity.V2Assertions.assertRejectedWithDetail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.ChangePasswordCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutCommand;
import com.feige.v2.identity.application.IdentityApplicationService.PasswordChangeResult;
import com.feige.v2.identity.application.IdentityApplicationService.RefreshCommand;
import com.feige.v2.identity.application.IdentityApplicationService.UnbanCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.PrincipalLoginState;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 令牌与会话：轮换、重放族撤销、过期与吊销、口令版本绑定、管理员二次因子。 */
@DisplayName("Task4 令牌轮换与门禁")
class TokenRotationTest {

    private IdentityHarness harness;
    private LoginResult login;
    private AuthenticatedRequest request;
    private RequestContext ctx;

    @BeforeEach
    void seed() {
        harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL_A);
        harness.register("stu", SCHOOL_A);
        login = harness.login("stu");
        request = harness.authenticate(login);
        ctx = request.toContext("token-ctx");
    }

    @Test
    @DisplayName("refresh 轮换后旧明文再出现即判重放，整条会话族被撤销")
    void refreshReplayRevokesWholeFamily() {
        IssuedTokens rotated = harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(login), harness.deviceOf("stu")), ctx);
        assertThat(rotated.sessionGeneration()).isEqualTo(2);
        assertThat(rotated.accessTokenDraft().sessionId()).isEqualTo(rotated.sessionId());

        assertRejected(ErrorCode.AUTH_REFRESH_REPLAY, () -> harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(login), harness.deviceOf("stu")), ctx));

        List<DeviceSession> family = harness.sessionStore.findByFamily(rotated.sessionFamilyId());
        assertThat(family).hasSize(2);
        assertThat(family).allSatisfy(session -> assertThat(session.status()).isEqualTo(SessionStatus.REVOKED));
        assertThat(family).anySatisfy(session ->
                assertThat(session.revokedReason()).isEqualTo(RevocationReason.REFRESH_REPLAY));
        // 族已死，手里那把"新"refresh 也不能再用。
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, () -> harness.services.identity().refresh(
                new RefreshCommand(rotated.refreshToken().value(), harness.deviceOf("stu")), ctx));
        assertThat(harness.audit.withAction("identity.refresh.replay")).hasSize(1);
    }

    @Test
    @DisplayName("refresh 明文离开原设备（指纹变化）按重放处理")
    void refreshOnAnotherDeviceRevokesFamily() {
        assertRejected(ErrorCode.AUTH_REFRESH_REPLAY, () -> harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(login), harness.device("dev-stolen")), ctx));
        assertThat(harness.session(login.tokens().sessionId()).revokedReason())
                .isEqualTo(RevocationReason.REFRESH_REPLAY);
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, () -> harness.authenticate(login));
    }

    @Test
    @DisplayName("access 到期由 TimeProvider 判定，14 分钟仍有效、15 分钟失效")
    void accessTokenExpiryIsJudgedByTimeProvider() {
        harness.advance(Duration.ofMinutes(14));
        assertThat(harness.authenticate(login).tenant().tenantId()).isEqualTo(SCHOOL_A);

        harness.advance(Duration.ofMinutes(1));
        assertRejectedWithDetail(ErrorCode.AUTH_TOKEN_EXPIRED, "已过期", () -> harness.authenticate(login));
    }

    @Test
    @DisplayName("refresh 超过滑动窗口即过期，并留下撤销事实")
    void refreshTokenExpiryAfterSlidingWindow() {
        harness.advance(Duration.ofDays(31));
        assertRejected(ErrorCode.AUTH_TOKEN_EXPIRED, () -> harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(login), harness.deviceOf("stu")), ctx));
        assertThat(harness.session(login.tokens().sessionId()).status()).isEqualTo(SessionStatus.REVOKED);
    }

    @Test
    @DisplayName("登出：当前令牌进黑名单、会话族撤销，重放检测不误报")
    void logoutDeniesCurrentTokenAndRevokesFamily() {
        harness.services.identity().logout(request.tenant(), ctx, new LogoutCommand(null, false));

        assertRejectedWithDetail(ErrorCode.AUTH_TOKEN_REVOKED, "已被撤销", () -> harness.authenticate(login));
        assertRejectedWithDetail(ErrorCode.AUTH_TOKEN_REVOKED, "已被撤销", () -> harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(login), harness.deviceOf("stu")), ctx));
        assertThat(harness.audit.withAction("identity.refresh.replay")).isEmpty();
        assertThat(harness.tokenVerifier.denylistSize()).isEqualTo(1);
    }

    @Test
    @DisplayName("退出所有设备会把该账号名下每条会话族都撤销")
    void logoutEverywhereRevokesAllSessions() {
        LoginResult secondDevice = harness.login("stu", "dev-stu-2", "fp-stu-2");
        int revoked = harness.services.identity().logout(request.tenant(), ctx,
                new LogoutCommand(null, true)).revokedSessions();

        assertThat(revoked).isEqualTo(2);
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, () -> harness.authenticate(secondDevice));
        assertThat(harness.sessionStore.findByAccount(login.accountId()))
                .allSatisfy(session -> assertThat(session.status().usable()).isFalse());
    }

    @Test
    @DisplayName("改密码保留当前会话但撤销其他设备，旧令牌靠 passwordVersion/黑名单双重失效")
    void changePasswordKeepsCurrentSessionAndRevokesOthers() {
        LoginResult other = harness.login("stu", "dev-stu-2", "fp-stu-2");

        PasswordChangeResult result = harness.services.identity().changePassword(request.tenant(), ctx,
                new ChangePasswordCommand(PASSWORD, "Fresh-Passw0rd-9"));
        assertThat(result.passwordVersion()).isEqualTo(2L);
        assertThat(result.revokedOtherSessions()).isGreaterThanOrEqualTo(1);
        assertThat(result.currentSessionKept()).isTrue();

        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, () -> harness.authenticate(login));
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, () -> harness.authenticate(other));

        IssuedTokens refreshed = harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(login), harness.deviceOf("stu")), ctx);
        assertThat(refreshed.accessTokenDraft().passwordVersion()).isEqualTo(2L);
        assertThat(harness.authenticate(refreshed.accessToken().value()).tenant().actorId())
                .isEqualTo(login.accountId());
    }

    @Test
    @DisplayName("带外旋转口令（找回密码）后，会话仍存活的旧 access 令牌也被 passwordVersion 拦住")
    void outOfBandPasswordRotationRejectsLiveAccessToken() {
        Credential credential = harness.credentialStore.findByAccountId(login.accountId()).orElseThrow();
        harness.credentialStore.update(
                credential.rotatePassword(harness.hasher.hash("Rotated-Passw0rd-7"), login.accountId(),
                        harness.clock.now()),
                credential.version());

        assertRejectedWithDetail(ErrorCode.AUTH_TOKEN_REVOKED, "凭据版本", () -> harness.authenticate(login));
        assertThat(harness.session(login.tokens().sessionId()).status().usable()).isTrue();
        assertThat(harness.tokenVerifier.isRevoked(request.claims().tokenId(), harness.clock.now())).isFalse();
    }

    @Test
    @DisplayName("封禁即撤销会话并阻止登录；解封后恢复")
    void banRevokesSessionsAndBlocksLogin() {
        harness.services.identity().banAccount(admin().tenant(), admin().context(),
                new BanCommand(login.accountId(), "发布违规内容", VALID_OTP));

        // 封禁后的令牌校验先命中账号状态：403 比"会话失效"更能告诉客户端该做什么，两条路径都拒绝。
        assertRejected(ErrorCode.ACCOUNT_DISABLED, () -> harness.authenticate(login));
        assertThat(harness.sessionStore.findByAccount(login.accountId()))
                .allSatisfy(session -> assertThat(session.status().usable()).isFalse());
        assertRejected(ErrorCode.ACCOUNT_DISABLED, () -> harness.login("stu"));
        assertThat(harness.accountStore.findById(login.accountId()).orElseThrow().status())
                .isEqualTo(com.feige.v2.identity.domain.AccountStatus.DISABLED);

        harness.services.identity().unbanAccount(admin().tenant(), admin().context(),
                new UnbanCommand(login.accountId(), "申诉通过", VALID_OTP));
        assertThat(harness.login("stu").accountId()).isEqualTo(login.accountId());
    }

    @Test
    @DisplayName("连续失败达到阈值即锁定（落在 principal_login_state），解锁后密码正确才能登录")
    void consecutiveFailuresLockCredential() {
        IdentityHarness locked = IdentityHarness.withLock(3, Duration.ofMinutes(10));
        locked.seedSchool(SCHOOL_A);
        PublicId huntedId = locked.register("hunted", SCHOOL_A).accountId();

        for (int attempt = 1; attempt <= 3; attempt++) {
            int which = attempt;
            assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> locked.services.identity().login(
                    new LoginCommand("hunted", "Bad-Passw0rd-" + which, locked.device("dev-hunted"), null),
                    locked.trace("bad-login")));
        }
        PrincipalLoginState state = locked.loginStateStore.findByAccount(huntedId).orElseThrow();
        // 锁定生效时计数清零：解锁后重新获得完整预算，而不是"解锁只能再试一次"。
        assertThat(state.failedAttempts()).isZero();
        assertThat(state.isLockedAt(locked.clock.now())).isTrue();
        assertThat(state.lockedUntil()).isEqualTo(IdentityHarness.T0.plus(Duration.ofMinutes(10)));
        assertThat(locked.audit.denied()).anySatisfy(fact -> assertThat(String.valueOf(fact)).contains("锁定生效"));
        // 失败计数不再 bump 凭据行：凭据 version 只属于真实凭据变更（HANDOFF §2.1）。
        assertThat(locked.credentialStore.findByAccountId(huntedId).orElseThrow().version()).isEqualTo(1L);

        // 锁定期内即使密码正确也拒绝，且拒绝文案不区分（否则锁定状态本身成为枚举信号）。
        assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> locked.login("hunted"));
        locked.advance(Duration.ofMinutes(10).plusSeconds(1));
        assertThat(locked.login("hunted").accountId()).isEqualTo(huntedId);
        // 成功登录清零持久化的失败状态。
        assertThat(locked.loginStateStore.findByAccount(huntedId).orElseThrow().isLockedAt(locked.clock.now()))
                .isFalse();
        assertThat(locked.loginStateStore.findByAccount(huntedId).orElseThrow().failedAttempts()).isZero();
    }

    @Test
    @DisplayName("登录名不存在时也执行等价校验，避免响应时间成为账号枚举 oracle")
    void unknownIdentifierPaysVerificationCost() {
        assertRejected(ErrorCode.AUTH_INVALID_CREDENTIALS, () -> harness.login("ghost"));
        assertThat(harness.verifier.burns()).isEqualTo(1);
        assertThat(harness.verifier.lastComparedRaw()).isNotNull();
    }

    @Test
    @DisplayName("管理员未绑定 MFA 时，封禁/改策略/审核一律被拒；绑定后放行")
    void adminWithoutMfaCannotPerformHighRiskActions() {
        harness.register("dean-nomfa", SCHOOL_A);
        LoginResult nomfa = harness.login("dean-nomfa");
        harness.promoteRole(nomfa.accountId(), SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        IdentityHarness.SessionContext holder = harness.context(nomfa);

        assertRejected(ErrorCode.AUTH_MFA_REQUIRED, () -> harness.services.identity().banAccount(holder.tenant(),
                holder.context(), new BanCommand(login.accountId(), "无 MFA 的封禁", null)));
        assertThat(harness.accountStore.findById(login.accountId()).orElseThrow().status())
                .isEqualTo(com.feige.v2.identity.domain.AccountStatus.ACTIVE);

        harness.bindMfa(holder.tenant(), holder.context());
        assertRejected(ErrorCode.AUTH_MFA_INVALID, () -> harness.services.identity().banAccount(holder.tenant(),
                holder.context(), new BanCommand(login.accountId(), "码不对", IdentityHarness.WRONG_OTP)));
        harness.services.identity().banAccount(holder.tenant(), holder.context(),
                new BanCommand(login.accountId(), "码对了", IdentityHarness.VALID_OTP));
        assertThat(harness.accountStore.findById(login.accountId()).orElseThrow().status())
                .isEqualTo(com.feige.v2.identity.domain.AccountStatus.DISABLED);
    }

    @Test
    @DisplayName("签发的 access 声明携带服务端事实版本号，不来自客户端")
    void issuedClaimsCarryServerSideVersions() {
        assertThat(request.claims().passwordVersion()).isEqualTo(1L);
        assertThat(request.claims().tenantVersion()).isEqualTo(1L);
        assertThat(request.claims().role()).isEqualTo(ActorRole.STUDENT);
        assertThat(request.claims().tenantId()).isEqualTo(SCHOOL_A);
        assertThat(request.claims().sessionId()).isEqualTo(login.tokens().sessionId());
        assertThat(login.tokens().accessToken().expiredAt(harness.clock.now())).isFalse();
        assertThat(request.claims().remainingAt(harness.clock.now())).isEqualTo(Duration.ofMinutes(15));
    }

    private IdentityHarness.ManagedAdmin admin() {
        if (cachedAdmin == null) {
            cachedAdmin = harness.managedAdmin("root", SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        }
        return cachedAdmin;
    }

    private IdentityHarness.ManagedAdmin cachedAdmin;
}
