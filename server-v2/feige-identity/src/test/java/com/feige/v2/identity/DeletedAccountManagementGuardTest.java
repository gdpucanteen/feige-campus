package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.PASSWORD;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.VALID_OTP;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.AdminResetCredentialCommand;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.DeleteAccountCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.MuteCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RevokeSessionsCommand;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * CP-03 收口遗留（2026-11-07）：已注销（DELETED）账号是匿名化墓碑——PII 已被 tombstone
 * 覆写（display_name→已注销用户、手机号凭据 tombstone、微信绑定释放），任何管理处置
 * （凭据重置/封禁/禁言/会话吊销）都会把真实数据重新烙回墓碑，匿名化承诺就此失效。
 *
 * <p>{@code AdminIdentityOpsService#requireManagedTarget} 现按状态拒绝（CONFLICT + DENIED
 * 审计，位于 MFA 门禁之后）。本类走真链路（注册→登录→注销→四类处置）锁死该约定，并验证
 * ACTIVE 账号不受守卫影响；同手机号可重新注册的语义由 P1-10 真库 IT 单独承担。
 */
@DisplayName("CP-03 遗留守卫：已注销墓碑账号拒绝全部管理处置")
class DeletedAccountManagementGuardTest {

    private IdentityHarness harness;
    private IdentityHarness.ManagedAdmin admin;
    private PublicId victimId;
    private String victimPhone;

    @BeforeEach
    void setUp() {
        harness = new IdentityHarness(IdentityPolicy.standard());
        harness.seedSchool(SCHOOL_A);
        victimPhone = "13800090001";
        harness.register(victimPhone, SCHOOL_A);
        LoginResult victimLogin = harness.login(victimPhone);
        victimId = victimLogin.accountId();
        IdentityHarness.SessionContext holder = harness.context(victimLogin);
        harness.services.identity().deleteAccount(
                holder.tenant(), holder.context(), new DeleteAccountCommand("注销测试"));
        admin = harness.managedAdmin("guard-admin", SCHOOL_A, ActorRole.SCHOOL_ADMIN);
    }

    @Test
    @DisplayName("会话吊销对墓碑 CONFLICT 拒绝")
    void revokeSessionsRejectedOnTombstone() {
        assertRejected(ErrorCode.CONFLICT, () -> harness.services.identity().revokeAllSessionsOf(
                admin.tenant(), admin.context(), new RevokeSessionsCommand(victimId, "守卫", VALID_OTP)));
    }

    @Test
    @DisplayName("凭据重置对墓碑 CONFLICT 拒绝（匿名化后不得再烙 PII）")
    void resetCredentialRejectedOnTombstone() {
        assertRejected(ErrorCode.CONFLICT, () -> harness.services.identity().adminResetCredential(
                admin.tenant(), admin.context(), new AdminResetCredentialCommand(victimId, "守卫", VALID_OTP)));
    }

    @Test
    @DisplayName("封禁与禁言对墓碑 CONFLICT 拒绝")
    void banAndMuteRejectedOnTombstone() {
        assertRejected(ErrorCode.CONFLICT, () -> harness.services.identity().banAccount(
                admin.tenant(), admin.context(), new BanCommand(victimId, "守卫", VALID_OTP)));
        assertRejected(ErrorCode.CONFLICT, () -> harness.services.identity().muteAccount(
                admin.tenant(), admin.context(), new MuteCommand(victimId, 60, "守卫", VALID_OTP)));
    }

    @Test
    @DisplayName("守卫不改墓碑状态；ACTIVE 账号同类处置照常受理")
    void tombstoneStateKeptAndActiveUnaffected() {
        assertThat(harness.accountStore.findById(victimId).orElseThrow().status())
                .isEqualTo(AccountStatus.DELETED);

        String phone = "13800090002";
        harness.register(phone, SCHOOL_A);
        LoginResult login = harness.login(phone);
        var revoked = harness.services.identity().revokeAllSessionsOf(
                admin.tenant(), admin.context(), new RevokeSessionsCommand(login.accountId(), "守卫", VALID_OTP));
        assertThat(revoked.revokedSessions()).isGreaterThanOrEqualTo(0);
        assertThat(harness.accountStore.findById(login.accountId()).orElseThrow().status())
                .isEqualTo(AccountStatus.ACTIVE);
    }
}
