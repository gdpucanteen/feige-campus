package com.feige.v2.identity;

import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.AdminCredentialReset;
import com.feige.v2.identity.application.IdentityApplicationService.AdminResetCredentialCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 管理端重置凭据（契约 {@code POST /admin/users} 的 {@code RESET_CREDENTIAL}）的领域用例：
 * MFA 门禁、目标定位（同校/平台管理员跨校）、一次性临时密码、会话全撤销与审计不含口令。
 *
 * <p>临时密码的投递归交付层（SMS 渠道，见 feige-web 的 RESET_CREDENTIAL 分支），本用例只保证
 * "密码确实换了、换成的确是返回的那一个、旧登录态确实全死了、审计里读不到它"。
 */
@DisplayName("管理端重置凭据：一次性临时密码换写凭据并清场全部会话")
class AdminCredentialResetTest {

    private IdentityHarness harness;
    private IdentityHarness.ManagedAdmin dean;
    private LoginResult target;

    @BeforeEach
    void seed() {
        harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        harness.seedSchool(IdentityHarness.SCHOOL_B);
        dean = harness.managedAdmin("dean-a", IdentityHarness.SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        harness.register("victim", IdentityHarness.SCHOOL_A);
        target = harness.login("victim");
        harness.login("victim", "dev-phone", "fp-phone");
    }

    @Test
    @DisplayName("成功路径：临时密码可通过 PasswordVerifier 校验、旧密码作废、两台设备会话全撤销、审计留行")
    void resetsCredentialAndWipesEverySession() {
        Credential before = credentialOf(target.accountId());

        AdminCredentialReset result = harness.services.identity().adminResetCredential(dean.tenant(),
                dean.context(), new AdminResetCredentialCommand(target.accountId(), "被盗号紧急重置",
                        IdentityHarness.VALID_OTP));

        assertThat(result.accountId()).isEqualTo(target.accountId());
        assertThat(result.tenantId()).as("结果带目标所在学校，交付层回执要写目标的租户")
                .isEqualTo(IdentityHarness.SCHOOL_A);
        assertThat(result.revokedSessions()).isEqualTo(2);

        // 临时密码满足策略：>=16 字符且三类字符齐备（requireAcceptablePassword 已在用例内强制通过）
        assertThat(result.temporaryPassword())
                .as("临时密码满足密码策略：>=16 字符且大小写、数字齐备")
                .hasSizeGreaterThanOrEqualTo(16)
                .matches(".*[A-Z].*")
                .matches(".*[a-z].*")
                .matches(".*[0-9].*");

        Credential after = credentialOf(target.accountId());
        assertThat(harness.verifier.matches(result.temporaryPassword(), after.passwordDigest()))
                .as("返回的临时密码必须就是刚落库的那一个（经 BCrypt 摘要）")
                .isTrue();
        assertThat(harness.verifier.matches(IdentityHarness.PASSWORD, after.passwordDigest()))
                .as("旧口令必须已经不能通过校验")
                .isFalse();
        assertThat(after.passwordVersion()).as("passwordVersion 递增会让存量 access 令牌下次校验即失效")
                .isEqualTo(before.passwordVersion() + 1);
        assertThat(after.rotatedBy()).isEqualTo(dean.login().accountId());

        List<DeviceSession> sessions = harness.sessionStore.findByAccount(target.accountId());
        assertThat(sessions).hasSize(2).allSatisfy(session -> {
            assertThat(session.status().usable()).as("会话 " + session.sessionId() + " 必须已不可用").isFalse();
            assertThat(session.revokedReason()).isEqualTo(RevocationReason.PASSWORD_ROTATED);
        });
        assertThat(harness.sessionStore.findByAccount(dean.login().accountId()))
                .as("操作者自己的登录态不是这次动作的目标")
                .isNotEmpty()
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());

        List<AuditTrailPort.Fact> auditRows = harness.audit.withAction("identity.credential.admin_reset");
        assertThat(auditRows).hasSize(1);
        assertThat(auditRows.get(0).outcome()).isEqualTo(AuditTrailPort.Outcome.ALLOWED);
        assertThat(harness.audit.dump())
                .as("临时密码绝不进审计：投递归交付层，这里只留事实")
                .doesNotContain(result.temporaryPassword());
    }

    @Test
    @DisplayName("两次重置生成不同的临时密码：固定前缀会把一次性凭据做成公共口令")
    void temporaryPasswordsDifferAcrossResets() {
        String first = harness.services.identity().adminResetCredential(dean.tenant(), dean.context(),
                new AdminResetCredentialCommand(target.accountId(), "第一次重置",
                        IdentityHarness.VALID_OTP)).temporaryPassword();
        String second = harness.services.identity().adminResetCredential(dean.tenant(), dean.context(),
                new AdminResetCredentialCommand(target.accountId(), "第二次重置",
                        IdentityHarness.VALID_OTP)).temporaryPassword();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    @DisplayName("四道闸：缺 MFA 口令、对自己下手、目标不存在、跨校校级管理员都拒，且凭据原封不动")
    void resetGatesRefuseWithoutTouchingTheCredential() {
        Credential before = credentialOf(target.accountId());
        int sessionsBefore = harness.sessionStore.findByAccount(target.accountId()).size();

        assertRejected(ErrorCode.AUTH_MFA_REQUIRED, () -> harness.services.identity().adminResetCredential(
                dean.tenant(), dean.context(),
                new AdminResetCredentialCommand(target.accountId(), "缺口令", null)));
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.identity().adminResetCredential(
                dean.tenant(), dean.context(),
                new AdminResetCredentialCommand(dean.login().accountId(), "对自己下手",
                        IdentityHarness.VALID_OTP)));
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.identity().adminResetCredential(
                dean.tenant(), dean.context(),
                new AdminResetCredentialCommand(PublicId.random(), "目标不存在", IdentityHarness.VALID_OTP)));

        IdentityHarness.ManagedAdmin otherSchoolDean = harness.managedAdmin("dean-b", IdentityHarness.SCHOOL_B,
                ActorRole.SCHOOL_ADMIN);
        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.identity().adminResetCredential(
                otherSchoolDean.tenant(), otherSchoolDean.context(),
                new AdminResetCredentialCommand(target.accountId(), "隔壁校来重置", IdentityHarness.VALID_OTP)));

        Credential after = credentialOf(target.accountId());
        assertThat(after.passwordDigest()).as("被拒的请求一次凭据都不能换").isEqualTo(before.passwordDigest());
        assertThat(after.passwordVersion()).isEqualTo(before.passwordVersion());
        assertThat(harness.sessionStore.findByAccount(target.accountId())).hasSize(sessionsBefore)
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
        assertThat(harness.audit.withAction("identity.credential.admin_reset"))
                .as("跨校越权在领域层被挡下时留 DENIED 档，这是攻击面探测的唯一信号")
                .singleElement()
                .satisfies(fact -> assertThat(fact.outcome()).isEqualTo(AuditTrailPort.Outcome.DENIED));
    }

    @Test
    @DisplayName("平台管理员跨校重置放行：requireManagedTarget 的既有跨校判定对本用例同样生效")
    void platformAdminResetsAcrossSchools() {
        IdentityHarness.ManagedAdmin root = harness.managedAdmin("root", IdentityHarness.SCHOOL_A,
                ActorRole.PLATFORM_ADMIN);
        harness.register("foreign-victim", IdentityHarness.SCHOOL_B);
        LoginResult foreign = harness.login("foreign-victim");

        AdminCredentialReset result = harness.services.identity().adminResetCredential(root.tenant(),
                root.context(), new AdminResetCredentialCommand(foreign.accountId(), "跨校协助处置",
                        IdentityHarness.VALID_OTP));

        assertThat(result.accountId()).isEqualTo(foreign.accountId());
        assertThat(result.tenantId()).isEqualTo(IdentityHarness.SCHOOL_B);
        assertThat(harness.verifier.matches(result.temporaryPassword(),
                credentialOf(foreign.accountId()).passwordDigest())).isTrue();
    }

    private Credential credentialOf(PublicId accountId) {
        return harness.credentialStore.findByAccountId(accountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("测试前置失败：凭据不存在"));
    }
}
