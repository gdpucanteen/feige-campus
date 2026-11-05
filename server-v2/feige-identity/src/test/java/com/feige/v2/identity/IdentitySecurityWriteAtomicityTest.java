package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.PASSWORD;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_B;
import static com.feige.v2.identity.IdentityHarness.VALID_OTP;
import static com.feige.v2.identity.IdentityHarness.WRONG_OTP;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.AdminCredentialReset;
import com.feige.v2.identity.application.IdentityApplicationService.AdminResetCredentialCommand;
import com.feige.v2.identity.application.IdentityApplicationService.BanCommand;
import com.feige.v2.identity.application.IdentityApplicationService.ChangePasswordCommand;
import com.feige.v2.identity.application.IdentityApplicationService.DeleteAccountCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutCommand;
import com.feige.v2.identity.application.IdentityApplicationService.PasswordChangeResult;
import com.feige.v2.identity.application.IdentityApplicationService.RefreshCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RevokeSessionsCommand;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.Credential;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.IdentityPolicy;
import com.feige.v2.identity.domain.IssuedTokens;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.SessionStatus;
import com.feige.v2.identity.fakes.FaultInjectingPorts;
import com.feige.v2.identity.fakes.SnapshotUnitOfWork;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * BUG-02（P1，2026-10-22 审计）：身份安全状态变更的高风险多写必须在同一事务边界内。
 *
 * <p>被锁的缺陷形状：{@code AdminIdentityOpsService} 的封禁/凭据重置/会话全清、
 * {@code SessionAuthService} 的改密/注销/登出、{@code SessionTokenIssuer} 的 refresh 轮换
 * 都是"状态行/凭据 → 会话撤销 → 审计"的顺序写。撤销或审计在第二步失败时，旧 refresh 仍可轮换、
 * 会话未清、审计不完整——"密码已重置但设备还能续命"的窗口。
 *
 * <p>本类用 {@link SnapshotUnitOfWork}（进入边界拍状态快照、动作抛错则恢复，模拟真库回滚）+
 * {@link FaultInjectingPorts}（在指定写语句抛 {@code INTERNAL_ERROR}）做故障注入，断言：
 * 第一步写入被回滚、无半完成动作审计、异常码原样穿透、每个用例只开一层边界。
 *
 * <p><b>边界位置的设计约束</b>：事务只包写阶段，不包 MFA/权限门禁——门禁的失败计数与 DENIED
 * 审计、refresh 重放/设备不匹配分支的族撤销必须在抛错后仍持久化，因此它们在边界外。
 * 这也是本修复没有把 {@code unitOfWork.inTransaction} 放在门面 public 方法最外层的原因
 * （整方法包裹会把上述安全事实一起回滚）；{@link #gateRejectionsStayOutsideTheBoundary()} 锁定该约定。
 *
 * <p>内存替身按快照模拟回滚，不证明并发隔离：真库 rollback 语义由 {@code JooqUnitOfWorkTest}
 * 与 identity 竖切片 IT 承担（本轮未跑 Docker IT，见证据文件）。
 */
@DisplayName("BUG-02：身份高风险多写的事务边界与故障回滚")
class IdentitySecurityWriteAtomicityTest {

    private SnapshotUnitOfWork unitOfWork;
    private IdentityHarness harness;
    private FaultInjectingPorts.FaultyDeviceSessions faultSessions;
    private FaultInjectingPorts.FailingAuditTrail faultAudit;
    private FaultInjectingPorts.FailingTokenVerifier faultTokenVerifier;
    private IdentityHarness.ManagedAdmin admin;
    private LoginResult victimLogin;
    private IdentityHarness.SessionContext victimHolder;

    @BeforeEach
    void setUp() {
        unitOfWork = new SnapshotUnitOfWork();
        harness = new IdentityHarness(IdentityPolicy.standard(), unitOfWork, bundle -> {
            FaultInjectingPorts.FaultyDeviceSessions decoratedSessions =
                    new FaultInjectingPorts.FaultyDeviceSessions(bundle.deviceSessions());
            faultSessions = decoratedSessions;
            FaultInjectingPorts.FailingAuditTrail decoratedAudit =
                    new FaultInjectingPorts.FailingAuditTrail(bundle.audit());
            faultAudit = decoratedAudit;
            FaultInjectingPorts.FailingTokenVerifier decoratedVerifier =
                    new FaultInjectingPorts.FailingTokenVerifier(bundle.tokenVerifier());
            faultTokenVerifier = decoratedVerifier;
            return new IdentityConfiguration.PortBundle(
                    bundle.accounts(), bundle.credentials(), decoratedSessions, bundle.studentVerifications(),
                    bundle.schools(), bundle.accessPolicies(), bundle.memberships(), bundle.passwordHasher(),
                    bundle.passwordVerifier(), bundle.tokenIssuer(), decoratedVerifier, bundle.hmacIndexer(),
                    bundle.evidence(), bundle.otp(), decoratedAudit, bundle.idempotency(), bundle.events(),
                    bundle.time(), bundle.publishedAgreements(), bundle.consents());
        });
        // 参与回滚的内存状态：账号、凭据、会话、审计行、access 黑名单。
        unitOfWork.participate(harness.accountStore)
                .participate(harness.credentialStore)
                .participate(harness.sessionStore)
                .participate(harness.audit)
                .participate(harness.tokenVerifier);

        harness.seedSchool(SCHOOL_A);
        harness.seedSchool(SCHOOL_B);
        admin = harness.managedAdmin("dean-a", SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        harness.register("victim", SCHOOL_A);
        victimLogin = harness.login("victim");
        harness.login("victim", "dev-phone", "fp-phone");
        victimHolder = harness.context(victimLogin);
        unitOfWork.resetCounters();
    }

    // ------------------------------------------------------------------ refresh 两写

    @Test
    @DisplayName("refresh 第二步 insert 失败：旧会话回滚为 ACTIVE，不出现“旧会话已 ROTATED、新会话不存在”")
    void refreshSecondWriteFailureRollsBackRotation() {
        faultSessions.failInsert = true;

        assertRejected(ErrorCode.INTERNAL_ERROR, () -> harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(victimLogin), harness.deviceOf("victim")),
                victimHolder.context()));

        assertSingleRolledBackBoundary();
        DeviceSession presented = harness.session(victimLogin.tokens().sessionId());
        assertThat(presented.status()).as("旧会话的 ROTATED 撤销必须随内层 insert 失败一起回滚")
                .isEqualTo(SessionStatus.ACTIVE);
        assertThat(presented.version()).as("update 的 CAS 版本不得前进").isEqualTo(1L);
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .as("两次登录两条会话：失败的轮换不得落下第三条半成品会话")
                .hasSize(2)
                .allSatisfy(session -> assertThat(session.status()).isEqualTo(SessionStatus.ACTIVE));
    }

    @Test
    @DisplayName("refresh 正常路径：一次边界提交两写，旧会话 ROTATED + 新会话 ACTIVE 同时可见")
    void refreshRotationCommitsBothWritesInOneBoundary() {
        IssuedTokens rotated = harness.services.identity().refresh(
                new RefreshCommand(harness.refreshToken(victimLogin), harness.deviceOf("victim")),
                victimHolder.context());

        assertSingleCommittedBoundary();
        assertThat(rotated.sessionGeneration()).isEqualTo(2);
        List<DeviceSession> family = harness.sessionStore.findByFamily(rotated.sessionFamilyId());
        assertThat(family).as("轮换后族内两行：父会话 ROTATED + 子会话 ACTIVE").hasSize(2);
        assertThat(harness.session(victimLogin.tokens().sessionId()).status())
                .isEqualTo(SessionStatus.REVOKED);
        assertThat(harness.session(victimLogin.tokens().sessionId()).revokedReason())
                .isEqualTo(RevocationReason.ROTATED);
        assertThat(harness.session(rotated.sessionId()).status()).isEqualTo(SessionStatus.ACTIVE);
    }

    // ------------------------------------------------------------------ 管理端：凭据重置

    @Test
    @DisplayName("凭据重置第二步会话撤销失败：passwordVersion/摘要回滚，旧口令仍可用，无动作审计")
    void adminResetSecondStepFailureRollsBackCredentialRotation() {
        Credential before = credentialOf(victimLogin.accountId());
        faultSessions.failRevokeAll = true;

        assertRejected(ErrorCode.INTERNAL_ERROR, () -> harness.services.identity().adminResetCredential(
                admin.tenant(), admin.context(), new AdminResetCredentialCommand(victimLogin.accountId(),
                        "被盗号紧急重置", VALID_OTP)));

        assertSingleRolledBackBoundary();
        Credential after = credentialOf(victimLogin.accountId());
        assertThat(after.passwordDigest()).as("重置失败不得留下已换掉的摘要").isEqualTo(before.passwordDigest());
        assertThat(after.passwordVersion()).as("passwordVersion 必须回滚，否则存量令牌已被判死")
                .isEqualTo(before.passwordVersion());
        assertThat(harness.verifier.matches(PASSWORD, after.passwordDigest()))
                .as("旧口令必须仍然可用：撤销失败时重置整体未发生").isTrue();
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .as("会话撤销失败，但两条会话本来就没被撤掉").hasSize(2)
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
        assertThat(harness.audit.withAction("identity.credential.admin_reset"))
                .as("凭据未换成功，不得留下 ALLOWED 动作审计").isEmpty();
        assertThat(harness.audit.withAction("mfa.CREDENTIAL_RESET"))
                .as("MFA 门禁发生在边界外，二次因子通过的事实不随业务动作回滚").hasSize(1);
    }

    @Test
    @DisplayName("凭据重置正常路径：一次边界提交凭据轮换 + 会话全撤 + 审计")
    void adminResetCommitsOnceAndKeepsFacts() {
        AdminCredentialReset result = harness.services.identity().adminResetCredential(
                admin.tenant(), admin.context(), new AdminResetCredentialCommand(victimLogin.accountId(),
                        "被盗号紧急重置", VALID_OTP));

        assertSingleCommittedBoundary();
        assertThat(result.revokedSessions()).isEqualTo(2);
        Credential after = credentialOf(victimLogin.accountId());
        assertThat(after.passwordVersion()).isEqualTo(2L);
        assertThat(harness.verifier.matches(result.temporaryPassword(), after.passwordDigest())).isTrue();
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .allSatisfy(session -> assertThat(session.revokedReason())
                        .isEqualTo(RevocationReason.PASSWORD_ROTATED));
        assertThat(harness.audit.withAction("identity.credential.admin_reset")).hasSize(1);
    }

    // ------------------------------------------------------------------ 自助改密

    @Test
    @DisplayName("改密第二步撤销其他设备失败：凭据轮换回滚，本人与其他设备会话都仍可用，无动作审计")
    void changePasswordRevocationFailureRollsBackCredentialAndSessions() {
        Credential before = credentialOf(victimLogin.accountId());
        faultSessions.failRevokeFamily = true;

        assertRejected(ErrorCode.INTERNAL_ERROR, () -> harness.services.identity().changePassword(
                victimHolder.tenant(), victimHolder.context(),
                new ChangePasswordCommand(PASSWORD, "Fresh-Passw0rd-9")));

        assertSingleRolledBackBoundary();
        Credential after = credentialOf(victimLogin.accountId());
        assertThat(after.passwordDigest()).isEqualTo(before.passwordDigest());
        assertThat(after.passwordVersion()).as("改密失败不得递增 passwordVersion").isEqualTo(1L);
        assertThat(harness.verifier.matches(PASSWORD, after.passwordDigest()))
                .as("旧口令仍是有效口令").isTrue();
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .as("撤销循环中途失败：已撤销的会话必须随事务回滚为 ACTIVE")
                .hasSize(2)
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
        assertThat(harness.tokenVerifier.denylistSize())
                .as("access 黑名单是写阶段的一部分，失败必须一起回滚").isZero();
        assertThat(harness.audit.withAction("identity.password.change")).isEmpty();
    }

    @Test
    @DisplayName("改密正常路径：一次边界提交凭据轮换 + 其他设备撤销 + 黑名单 + 审计")
    void changePasswordCommitsOnceAndKeepsCurrentSession() {
        PasswordChangeResult result = harness.services.identity().changePassword(
                victimHolder.tenant(), victimHolder.context(),
                new ChangePasswordCommand(PASSWORD, "Fresh-Passw0rd-9"));

        assertSingleCommittedBoundary();
        assertThat(result.passwordVersion()).isEqualTo(2L);
        assertThat(result.revokedOtherSessions()).isEqualTo(1);
        assertThat(credentialOf(victimLogin.accountId()).passwordVersion()).isEqualTo(2L);
        assertThat(harness.session(victimLogin.tokens().sessionId()).status().usable())
                .as("当前设备会话保留").isTrue();
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .filteredOn(session -> !session.sessionId().equals(victimLogin.tokens().sessionId()))
                .singleElement()
                .satisfies(session -> assertThat(session.revokedReason())
                        .isEqualTo(RevocationReason.PASSWORD_ROTATED));
        assertThat(harness.tokenVerifier.denylistSize()).isEqualTo(1);
        assertThat(harness.audit.withAction("identity.password.change")).hasSize(1);
    }

    // ------------------------------------------------------------------ 管理端：封禁

    @Test
    @DisplayName("封禁第二步会话撤销失败：账号状态回滚为 ACTIVE、会话未清、无 ALLOWED 审计")
    void banRevocationFailureRollsBackAccountState() {
        faultSessions.failRevokeAll = true;

        assertRejected(ErrorCode.INTERNAL_ERROR, () -> harness.services.identity().banAccount(
                admin.tenant(), admin.context(),
                new BanCommand(victimLogin.accountId(), "发布违规内容", VALID_OTP)));

        assertSingleRolledBackBoundary();
        assertThat(harness.accountStore.findById(victimLogin.accountId()).orElseThrow().status())
                .as("会话撤销失败必须回滚 DISABLED 状态").isEqualTo(AccountStatus.ACTIVE);
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
        assertThat(harness.audit.withAction("identity.account.ban")).isEmpty();
        assertThat(harness.audit.withAction("mfa.ACCOUNT_BAN"))
                .as("MFA 门禁事实在边界外保留").hasSize(1);
    }

    // ------------------------------------------------------------------ 登出 / 注销

    @Test
    @DisplayName("登出第三步审计失败：会话族撤销与 access 黑名单一起回滚，登录态仍有效")
    void logoutAuditFailureRollsBackRevocationAndDenylist() {
        faultAudit.failWhen(fact -> fact.action().equals("identity.logout"));

        assertRejected(ErrorCode.INTERNAL_ERROR, () -> harness.services.identity().logout(
                victimHolder.tenant(), victimHolder.context(), new LogoutCommand(null, false)));

        assertSingleRolledBackBoundary();
        assertThat(harness.authenticate(victimLogin).tenant().tenantId())
                .as("撤销被回滚，令牌与会话必须仍可用").isEqualTo(SCHOOL_A);
        assertThat(harness.session(victimLogin.tokens().sessionId()).status().usable()).isTrue();
        assertThat(harness.tokenVerifier.denylistSize())
                .as("黑名单写入在失败点之前，必须一起回滚").isZero();
        assertThat(harness.audit.withAction("identity.logout")).isEmpty();
    }

    @Test
    @DisplayName("注销第三步黑名单写入失败：软删与会话全撤回滚，账号仍 ACTIVE")
    void deleteAccountDenylistFailureRollsBackSoftDelete() {
        faultTokenVerifier.failRevoke = true;

        assertRejected(ErrorCode.INTERNAL_ERROR, () -> harness.services.identity().deleteAccount(
                victimHolder.tenant(), victimHolder.context(), new DeleteAccountCommand("不再使用")));

        assertSingleRolledBackBoundary();
        assertThat(harness.accountStore.findById(victimLogin.accountId()).orElseThrow().status())
                .isEqualTo(AccountStatus.ACTIVE);
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
        assertThat(harness.audit.withAction("identity.account.delete")).isEmpty();
    }

    // ------------------------------------------------------------------ 边界位置：门禁拒绝不得进事务

    @Test
    @DisplayName("门禁拒绝不开事务：MFA 失败计数与 DENIED 审计必须穿透抛错持久化")
    void gateRejectionsStayOutsideTheBoundary() {
        IdentityHarness.ManagedAdmin otherSchoolDean =
                harness.managedAdmin("dean-b", SCHOOL_B, ActorRole.SCHOOL_ADMIN);
        unitOfWork.resetCounters();

        assertRejected(ErrorCode.AUTH_MFA_INVALID, () -> harness.services.identity().banAccount(
                admin.tenant(), admin.context(),
                new BanCommand(victimLogin.accountId(), "码不对", WRONG_OTP)));
        assertThat(unitOfWork.begun()).as("MFA 门禁拒绝不得进入业务写事务").isZero();
        assertThat(harness.loginStateStore.findByAccount(admin.login().accountId()).orElseThrow()
                .failedAttempts()).as("MFA 失败预算必须落库，否则 6 位 TOTP 可无限爆破").isEqualTo(1);
        assertThat(harness.audit.withAction("mfa.ACCOUNT_BAN")).singleElement()
                .satisfies(fact -> assertThat(fact.outcome()).isEqualTo(AuditTrailPort.Outcome.DENIED));

        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.identity().revokeAllSessionsOf(
                otherSchoolDean.tenant(), otherSchoolDean.context(),
                new RevokeSessionsCommand(victimLogin.accountId(), "隔壁校来清会话", VALID_OTP)));
        assertThat(unitOfWork.begun()).as("跨校拒绝同样不得进入业务写事务").isZero();
        assertThat(harness.audit.withAction("identity.session.revoke_all")).singleElement()
                .satisfies(fact -> assertThat(fact.outcome()).isEqualTo(AuditTrailPort.Outcome.DENIED));
        assertThat(harness.sessionStore.findByAccount(victimLogin.accountId()))
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
    }

    // ------------------------------------------------------------------ 辅助

    private Credential credentialOf(PublicId accountId) {
        return harness.credentialStore.findByAccountId(accountId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("测试前置失败：凭据不存在"));
    }

    /** 被测动作恰好开了一层边界、失败一次、有回滚、无嵌套。 */
    private void assertSingleRolledBackBoundary() {
        assertThat(unitOfWork.begun()).as("用例只开一个工作单元").isEqualTo(1);
        assertThat(unitOfWork.committed()).as("失败路径不得提交").isZero();
        assertThat(unitOfWork.failed()).as("失败必须发生在边界内并触发回滚").isEqualTo(1);
        assertThat(unitOfWork.nestedCalls()).as("BUG-02 修复不得引入嵌套事务").isZero();
        assertThat(unitOfWork.maxDepth()).as("每用例只有一层事务边界").isEqualTo(1);
        assertThat(unitOfWork.active()).isFalse();
    }

    /** 被测动作恰好开了一层边界、提交一次、无嵌套。 */
    private void assertSingleCommittedBoundary() {
        assertThat(unitOfWork.begun()).as("用例只开一个工作单元").isEqualTo(1);
        assertThat(unitOfWork.committed()).as("正常路径恰好提交一次").isEqualTo(1);
        assertThat(unitOfWork.failed()).isZero();
        assertThat(unitOfWork.nestedCalls()).as("BUG-02 修复不得引入嵌套事务").isZero();
        assertThat(unitOfWork.maxDepth()).isEqualTo(1);
        assertThat(unitOfWork.active()).isFalse();
    }
}
