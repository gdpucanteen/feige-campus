package com.feige.v2.identity;

import static com.feige.v2.identity.IdentityHarness.SCHOOL_A;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_B;
import static com.feige.v2.identity.IdentityHarness.SCHOOL_C;
import static com.feige.v2.identity.V2Assertions.assertRejected;
import static com.feige.v2.identity.V2Assertions.assertRejectedWithDetail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.CrossSchoolQuery;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.MembershipSelection;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.application.TenantApplicationService.GrantMembershipCommand;
import com.feige.v2.identity.application.TenantApplicationService.RevokeMembershipCommand;
import com.feige.v2.identity.application.TenantApplicationService.SwitchTenantCommand;
import com.feige.v2.identity.application.TenantApplicationService.TenantSwitchResult;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** 租户隔离：安全租户只来自服务端签发的会话，客户端字段一概不参与判定。 */
@DisplayName("Task4 租户隔离")
class TenantIsolationTest {

    private IdentityHarness harness;

    @BeforeEach
    void seedSchools() {
        harness = IdentityHarness.create();
        harness.seedSchool(SCHOOL_A);
        harness.seedSchool(SCHOOL_B);
        harness.seedSchool(SCHOOL_C);
    }

    @Test
    @DisplayName("登录请求体里伪造 schoolId 不改变安全租户，只留一条 DENIED 审计")
    void clientSuppliedSchoolIdNeverChangesSecurityTenant() {
        harness.register("stu-a", SCHOOL_A);
        LoginResult login = harness.loginClaimingSchool("stu-a", SCHOOL_C);

        assertThat(login.tokens().tenantId()).isEqualTo(SCHOOL_A);
        AuthenticatedRequest request = harness.authenticate(login);
        assertThat(request.tenant().tenantId()).isEqualTo(SCHOOL_A);
        assertThat(request.tenant().homeSchoolId()).isEqualTo(SCHOOL_A);
        assertThat(request.tenant().viewScope()).containsExactly(SCHOOL_A);
        assertThat(harness.audit.denied())
                .anySatisfy(fact -> assertThat(String.valueOf(fact)).contains("被忽略"));
    }

    @Test
    @DisplayName("无账号-学校关系时切校被拒，并落 DENIED 审计")
    void switchWithoutMembershipIsRejected() {
        harness.register("stu-a", SCHOOL_A);
        LoginResult login = harness.login("stu-a");
        AuthenticatedRequest request = harness.authenticate(login);

        assertRejected(ErrorCode.TENANT_SWITCH_NOT_ALLOWED, () -> harness.services.tenants().switchTenant(request,
                request.toContext(harness.traceId("switch")), new SwitchTenantCommand(SCHOOL_C, "想去外校看")));
        assertThat(harness.audit.withAction("tenant.switch"))
                .singleElement()
                .satisfies(fact -> assertThat(fact.outcome()).isEqualTo(
                        com.feige.v2.identity.port.AuditTrailPort.Outcome.DENIED));
        // 被拒之后原上下文仍然可用：拒绝不能把用户的既有登录态一起打掉。
        assertThat(harness.authenticate(login).tenant().tenantId()).isEqualTo(SCHOOL_A);
    }

    @Test
    @DisplayName("V69：LOCKED 校区禁止非管理角色切出；管理角色不受限")
    void lockedSchoolDeniesStudentSwitchButNotAdmin() {
        IdentityHarness locked = IdentityHarness.create();
        locked.seedSchool(501L, com.feige.v2.identity.domain.School.MemberSwitchPolicy.LOCKED);
        locked.seedSchool(502L);
        locked.register("stu-lock", 501L);
        LoginResult student = locked.login("stu-lock");
        IdentityHarness.ManagedAdmin root = locked.managedAdmin("root-lock", 501L, ActorRole.PLATFORM_ADMIN);

        // 学生拿到邻校关系也切不出去：绑定即锁定
        locked.services.tenants().grantMembership(root.tenant(), root.context(),
                new GrantMembershipCommand(student.accountId(), 502L, ActorRole.STUDENT, "试探切校",
                        IdentityHarness.VALID_OTP));
        AuthenticatedRequest request = locked.authenticate(student);
        assertRejectedWithDetail(ErrorCode.TENANT_SWITCH_NOT_ALLOWED, "已绑定",
                () -> locked.services.tenants().switchTenant(request,
                        request.toContext(locked.traceId("switch")),
                        new SwitchTenantCommand(502L, "试探切校")));
        // 拒绝不打掉既有登录态
        assertThat(locked.authenticate(student).tenant().tenantId()).isEqualTo(501L);

        // 管理角色豁免：平台管理员可从 LOCKED 学校切出（运营必须能跨校工作）
        IdentityHarness.ManagedAdmin admin = locked.managedAdmin("admin-lock", 501L, ActorRole.PLATFORM_ADMIN);
        locked.services.tenants().grantMembership(admin.tenant(), admin.context(),
                new GrantMembershipCommand(admin.login().accountId(), 502L, ActorRole.SCHOOL_ADMIN, "运营跨校",
                        IdentityHarness.VALID_OTP));
        AuthenticatedRequest adminRequest = locked.authenticate(
                locked.login("admin-lock"));
        TenantSwitchResult switched = locked.services.tenants().switchTenant(adminRequest,
                adminRequest.toContext(locked.traceId("switch")), new SwitchTenantCommand(502L, "运营跨校"));
        assertThat(switched.tenant().tenantId()).isEqualTo(502L);
    }

    @Test
    @DisplayName("授权后切校成功，旧 access 令牌与旧租户一起失效")
    void grantedMembershipAllowsSwitchAndKillsOldAccessToken() {
        harness.register("stu-a", SCHOOL_A);
        LoginResult studentLogin = harness.login("stu-a");
        IdentityHarness.ManagedAdmin root = harness.managedAdmin("root", SCHOOL_A, ActorRole.PLATFORM_ADMIN);

        TenantMembership granted = harness.services.tenants().grantMembership(root.tenant(), root.context(),
                new GrantMembershipCommand(studentLogin.accountId(), SCHOOL_B, ActorRole.STUDENT, "交换学期",
                        IdentityHarness.VALID_OTP));
        assertThat(granted.schoolId()).isEqualTo(SCHOOL_B);

        AuthenticatedRequest request = harness.authenticate(studentLogin);
        TenantSwitchResult switched = harness.services.tenants().switchTenant(request,
                request.toContext(harness.traceId("switch")), new SwitchTenantCommand(SCHOOL_B, "交换学期"));

        assertThat(switched.tenant().tenantId()).isEqualTo(SCHOOL_B);
        assertThat(switched.tenant().homeSchoolId()).isEqualTo(SCHOOL_A);
        assertThat(switched.tenantVersion()).isEqualTo(2L);
        assertThat(switched.tenant().viewScope()).contains(SCHOOL_A, SCHOOL_B);
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED,
                () -> harness.authenticate(harness.accessToken(studentLogin)));
        assertThat(harness.authenticate(switched.tokens().accessToken().value()).tenant().tenantId())
                .isEqualTo(SCHOOL_B);
    }

    @Test
    @DisplayName("tenantVersion 落后于关系当前值的令牌被拒")
    void staleTenantVersionTokenIsRejected() {
        harness.register("stu-a", SCHOOL_A);
        LoginResult login = harness.login("stu-a");
        AuthenticatedRequest before = harness.authenticate(login);
        assertThat(before.tenant().tenantVersion()).isEqualTo(1L);

        // 另一台设备切出又切回本校：关系版本被递增，本设备令牌未进黑名单，只能靠版本比对拦住。
        TenantMembership live = MembershipSelection.select(
                harness.membershipStore.findAllByAccountAndTenant(login.accountId(), SCHOOL_A)).orElseThrow();
        harness.membershipStore.update(live.enteredAt(harness.clock.now()), live.version());

        assertRejectedWithDetail(ErrorCode.AUTH_TOKEN_REVOKED, "租户版本", () -> harness.authenticate(login));
        assertThat(harness.session(login.tokens().sessionId()).status().usable()).isTrue();
        assertThat(harness.tokenVerifier.isRevoked(before.claims().tokenId(), harness.clock.now())).isFalse();
    }

    @Test
    @DisplayName("跨校读取只在显式 viewScope 内允许")
    void crossSchoolReadRequiresExplicitViewScope() {
        harness.register("stu-a", SCHOOL_A);
        LoginResult login = harness.login("stu-a");
        IdentityHarness.ManagedAdmin root = harness.managedAdmin("root", SCHOOL_A, ActorRole.PLATFORM_ADMIN);
        harness.services.tenants().grantMembership(root.tenant(), root.context(),
                new GrantMembershipCommand(login.accountId(), SCHOOL_B, ActorRole.STUDENT, "联合运营",
                        IdentityHarness.VALID_OTP));
        ActiveTenant actor = harness.authenticate(login).tenant();
        assertThat(actor.viewScope()).containsExactlyInAnyOrder(SCHOOL_A, SCHOOL_B);

        Set<Long> granted = harness.services.tenants().requireViewScope(actor, harness.trace("view"),
                new CrossSchoolQuery(Set.of(SCHOOL_B), "联合运营周报"));
        assertThat(granted).containsExactlyInAnyOrder(SCHOOL_A, SCHOOL_B);

        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.tenants().requireViewScope(actor,
                harness.trace("view"), new CrossSchoolQuery(Set.of(SCHOOL_C), "顺手看看别的学校")));
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> harness.services.tenants().requireViewScope(actor,
                harness.trace("view"), new CrossSchoolQuery(Set.of(), "空集合")));
    }

    @Test
    @DisplayName("平台管理员哨兵 viewScope 覆盖任意学校，但哨兵本身不是可切入的租户")
    void platformAdminSentinelScopeCoversAnySchoolButIsNotATenant() {
        LoginResult login = registerAndLogin("root-2");
        harness.promoteRole(login.accountId(), SCHOOL_A, ActorRole.PLATFORM_ADMIN);
        harness.grantPlatformWide(login.accountId());
        ActiveTenant admin = harness.authenticate(login).tenant();

        assertThat(admin.isPlatformAdmin()).isTrue();
        assertThat(admin.viewScope()).contains(ActiveTenant.PLATFORM_SCOPE, SCHOOL_A);
        Set<Long> resolved = harness.services.tenants().requireViewScope(admin, harness.trace("view"),
                new CrossSchoolQuery(Set.of(SCHOOL_C), "平台侧巡检"));
        assertThat(resolved).contains(SCHOOL_C);

        assertRejected(ErrorCode.TENANT_SWITCH_NOT_ALLOWED, () -> harness.services.tenants().switchTenant(
                harness.authenticate(login), harness.trace("switch"), new SwitchTenantCommand(SCHOOL_C, "巡检")));
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> harness.services.tenants().switchTenant(
                harness.authenticate(login), harness.trace("switch"),
                new SwitchTenantCommand(ActiveTenant.PLATFORM_SCOPE, "把哨兵当租户")));
    }

    @Test
    @DisplayName("缺少令牌或令牌无法验签时一律按缺少租户上下文处理")
    void missingOrGarbageTokenYieldsNoTenant() {
        assertRejected(ErrorCode.TENANT_CONTEXT_MISSING, () -> harness.services.tenants().authenticate(null));
        assertRejected(ErrorCode.TENANT_CONTEXT_MISSING, () -> harness.services.tenants().authenticate("  "));
        int before = harness.tokenVerifier.signatureFailures();
        assertRejected(ErrorCode.AUTH_TOKEN_REVOKED, () -> harness.services.tenants().authenticate("AT[forged]"));
        assertThat(harness.tokenVerifier.signatureFailures()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("游客态租户不带角色也不带跨校范围")
    void anonymousVisitorTenantCarriesNoAuthority() {
        ActiveTenant visitor = harness.services.tenants().anonymousVisitor(SCHOOL_A);

        assertThat(visitor.isAdmin()).isFalse();
        assertThat(visitor.isPlatformAdmin()).isFalse();
        assertThat(visitor.viewScope()).isEmpty();
        assertThat(visitor.viewScopeAllowed(SCHOOL_A)).isTrue();
        assertThat(visitor.viewScopeAllowed(SCHOOL_B)).isFalse();
        assertRejected(ErrorCode.RESOURCE_NOT_FOUND,
                () -> harness.services.tenants().anonymousVisitor(SCHOOL_C + 700));
    }

    @Test
    @DisplayName("关系被回收后，仍然有效的令牌也无法组装出租户")
    void revokedMembershipDeniesSubsequentAuthentication() {
        harness.register("stu-a", SCHOOL_A);
        LoginResult login = harness.login("stu-a");
        IdentityHarness.ManagedAdmin root = harness.managedAdmin("root", SCHOOL_A, ActorRole.PLATFORM_ADMIN);

        harness.services.tenants().revokeMembership(root.tenant(), root.context(),
                new RevokeMembershipCommand(login.accountId(), SCHOOL_A, "毕业离校", IdentityHarness.VALID_OTP));

        assertRejectedWithDetail(ErrorCode.TENANT_SWITCH_NOT_ALLOWED, "已停用", () -> harness.authenticate(login));
    }

    @Test
    @DisplayName("校级管理员不能签发管理角色，也不能越校授予关系")
    void schoolAdminCannotGrantAdministrativeRole() {
        harness.register("stu-a", SCHOOL_A);
        PublicId studentId = harness.login("stu-a").accountId();
        IdentityHarness.ManagedAdmin schoolAdmin = harness.managedAdmin("dean", SCHOOL_A,
                ActorRole.SCHOOL_ADMIN);

        assertRejected(ErrorCode.ACCESS_DENIED, () -> harness.services.tenants().grantMembership(
                schoolAdmin.tenant(), schoolAdmin.context(),
                new GrantMembershipCommand(studentId, SCHOOL_A, ActorRole.MODERATOR, "想要版主",
                        IdentityHarness.VALID_OTP)));
        assertRejected(ErrorCode.TENANT_MISMATCH, () -> harness.services.tenants().grantMembership(
                schoolAdmin.tenant(), schoolAdmin.context(),
                new GrantMembershipCommand(studentId, SCHOOL_B, ActorRole.STUDENT, "越校授权",
                        IdentityHarness.VALID_OTP)));
    }

    private LoginResult registerAndLogin(String identifier) {
        harness.register(identifier, SCHOOL_A);
        return harness.login(identifier);
    }
}
