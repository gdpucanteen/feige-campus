package com.feige.v2.identity;

import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.RevokeSessionsCommand;
import com.feige.v2.identity.application.IdentityApplicationService.SessionRevocation;
import com.feige.v2.identity.application.TenantApplicationService.RevokeMembershipCommand;
import com.feige.v2.identity.application.TenantApplicationService.RevokeRoleCommand;
import com.feige.v2.identity.domain.DeviceSession;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 管理端账号动作的两条身份侧用例：吊销某账号全部会话、按角色回收账号-学校关系
 * （契约 {@code POST /api/v2/admin/users} 的 {@code REVOKE_SESSIONS / GRANT_MODERATOR /
 * REVOKE_MODERATOR} 的落点）。
 *
 * <p>{@code revokeRole} 单独立一条而不是复用 {@code revokeMembership}，是这条用例存在的核心理由：
 * 后者的目标由 {@code (account, school)} 里"生效的那一条"决定，而那条选择的确定性次序把 STUDENT
 * 排在管理角色之前——用"回收版主"的按钮去点它，先被删掉的是这个人的<b>学生</b>关系。
 * {@link #plainMembershipRevokeWouldKillTheStudentRow()} 就是把这个陷阱钉成断言，
 * 免得下次有人顺手把两条 API 合并。
 */
@DisplayName("管理端账号动作：整账号会话清场与按角色回收关系")
class AdminAccountActionsTest {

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
    }

    @Test
    @DisplayName("吊销会话：目标账号两台设备全部撤销，操作者自己的会话一根汗毛都不掉")
    void revokesEverySessionOfTheTargetOnly() {
        harness.login("victim", "dev-phone", "fp-phone");
        assertThat(harness.sessionStore.findByAccount(target.accountId()))
                .as("先确认种子里确实有两条活跃会话，否则下面的断言是空转")
                .hasSize(2)
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());

        SessionRevocation result = harness.services.identity().revokeAllSessionsOf(dean.tenant(), dean.context(),
                new RevokeSessionsCommand(target.accountId(), "设备遗失，先清登录态", IdentityHarness.VALID_OTP));

        assertThat(result.accountId()).isEqualTo(target.accountId());
        assertThat(result.tenantId()).isEqualTo(IdentityHarness.SCHOOL_A);
        assertThat(result.revokedSessions()).isEqualTo(2);
        assertThat(harness.sessionStore.findByAccount(target.accountId()))
                .allSatisfy(session -> {
                    assertThat(session.status().usable()).as("会话 " + session.sessionId() + " 必须已不可用")
                            .isFalse();
                    assertThat(session.revokedReason()).isEqualTo(RevocationReason.ADMIN_REVOKE);
                });

        List<DeviceSession> deanSessions = harness.sessionStore.findByAccount(dean.login().accountId());
        assertThat(deanSessions).as("操作者自己的登录态不是这次动作的目标").isNotEmpty();
        assertThat(deanSessions).allSatisfy(session -> assertThat(session.status().usable()).isTrue());
    }

    @Test
    @DisplayName("吊销会话的三道闸：缺 MFA 口令、对自己下手、跨校下手都拒，且一条会话都不撤销")
    void sessionRevocationGatesRefuse() {
        assertRejected(ErrorCode.AUTH_MFA_REQUIRED, () -> harness.services.identity().revokeAllSessionsOf(
                dean.tenant(), dean.context(),
                new RevokeSessionsCommand(target.accountId(), "缺口令", null)));
        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.identity().revokeAllSessionsOf(
                dean.tenant(), dean.context(),
                new RevokeSessionsCommand(dean.login().accountId(), "清自己", IdentityHarness.VALID_OTP)));

        IdentityHarness.ManagedAdmin otherSchoolDean = harness.managedAdmin("dean-b", IdentityHarness.SCHOOL_B,
                ActorRole.SCHOOL_ADMIN);
        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.identity().revokeAllSessionsOf(
                otherSchoolDean.tenant(), otherSchoolDean.context(),
                new RevokeSessionsCommand(target.accountId(), "隔壁校来清", IdentityHarness.VALID_OTP)));

        assertThat(harness.sessionStore.findByAccount(target.accountId()))
                .as("被拒的请求一条会话都不能撤")
                .allSatisfy(session -> assertThat(session.status().usable()).isTrue());
    }

    @Test
    @DisplayName("按角色回收：版主关系被停用，同一账号的学生关系原封不动")
    void revokesOnlyTheNamedRole() {
        giveModeratorRole();
        assertThat(memberships()).as("种子状态：学生 + 版主两条关系并存").hasSize(2);

        TenantMembership revoked = harness.services.tenants().revokeRole(dean.tenant(), dean.context(),
                new RevokeRoleCommand(target.accountId(), IdentityHarness.SCHOOL_A, ActorRole.MODERATOR,
                        "值班结束", IdentityHarness.VALID_OTP));

        assertThat(revoked.role()).isEqualTo(ActorRole.MODERATOR);
        assertThat(revoked.status()).isEqualTo(MembershipStatus.REVOKED);
        assertThat(memberships()).filteredOn(row -> row.role() == ActorRole.STUDENT)
                .singleElement().satisfies(student -> {
                    assertThat(student.status()).as("回收版主绝不能顺手删掉学生的校园身份")
                            .isEqualTo(MembershipStatus.ACTIVE);
                    assertThat(student.status().grantsAccess()).isTrue();
                });
        assertThat(memberships()).filteredOn(row -> row.role() == ActorRole.MODERATOR)
                .singleElement().satisfies(row -> assertThat(row.status()).isEqualTo(MembershipStatus.REVOKED));
    }

    @Test
    @DisplayName("按角色回收找不到那条就 404：不许退化成随便回收一条")
    void roleTargetedRevokeRefusesToFallback() {
        assertThat(memberships()).as("只有学生关系").singleElement()
                .satisfies(row -> assertThat(row.role()).isEqualTo(ActorRole.STUDENT));

        assertRejected(ErrorCode.RESOURCE_NOT_FOUND, () -> harness.services.tenants().revokeRole(
                dean.tenant(), dean.context(),
                new RevokeRoleCommand(target.accountId(), IdentityHarness.SCHOOL_A, ActorRole.MODERATOR,
                        "没有版主可回收", IdentityHarness.VALID_OTP)));

        assertThat(memberships()).singleElement().satisfies(row -> assertThat(row.status())
                .as("404 之后学生关系仍在原处").isEqualTo(MembershipStatus.ACTIVE));
    }

    @Test
    @DisplayName("陷阱留档：不带角色的 revokeMembership 在同一个人身上会先删学生关系")
    void plainMembershipRevokeWouldKillTheStudentRow() {
        giveModeratorRole();

        TenantMembership killed = harness.services.tenants().revokeMembership(dean.tenant(), dean.context(),
                new RevokeMembershipCommand(target.accountId(), IdentityHarness.SCHOOL_A, "对照用例",
                        IdentityHarness.VALID_OTP));

        assertThat(killed.role())
                .as("这就是管理端不能拿它做回收版主的原因：先被选中的是 STUDENT 那条")
                .isEqualTo(ActorRole.STUDENT);
        assertThat(memberships()).filteredOn(row -> row.role() == ActorRole.STUDENT)
                .singleElement().satisfies(row -> assertThat(row.status()).isEqualTo(MembershipStatus.REVOKED));
    }

    /**
     * 版主身份是**另一行**关系，不是把学生那行改掉：{@code tenant_membership} 的唯一键是
     * {@code (tenant_id, account_id, role)}（V1:69），同一账号在同一学校可以并存多行。
     * 注意别用 {@code IdentityHarness#promoteRole} —— 它模拟的是初始化脚本，改的就是那一条
     * 已有关系（学生 -> 版主），拿到的是"单行换角色"而不是"双角色并存"。
     */
    private void giveModeratorRole() {
        harness.membershipStore.insert(TenantMembership.grant(PublicId.random(), target.accountId(),
                IdentityHarness.SCHOOL_A, ActorRole.MODERATOR, dean.login().accountId(), IdentityHarness.T0));
    }

    private List<TenantMembership> memberships() {
        return harness.membershipStore.findAllByAccountAndTenant(target.accountId(), IdentityHarness.SCHOOL_A);
    }
}
