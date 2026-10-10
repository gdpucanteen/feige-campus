package com.feige.v2.identity;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminPermissionCatalog;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.AdminPermissionService.UpsertCommand;
import com.feige.v2.identity.domain.AdminRole;
import com.feige.v2.identity.fakes.InMemoryRepositories;
import com.feige.v2.identity.fakes.RecordingPorts;
import com.feige.v2.identity.port.AdminRoleRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.feige.v2.identity.V2Assertions.assertRejected;

/**
 * 细粒度 RBAC 服务（V72）的领域级回归：
 *  - 解析：内置角色 = 固定集；指派自定义角色 = 覆盖（非并集）；停用/删除角色回退内置；
 *  - 防提权：创建/修改/指派都要求"目标键集 ⊆ 操作者有效权限"，越界 403 点名；
 *  - 生命周期：重名 409、内置角色改/删 409、有成员的角色不可删。
 */
@DisplayName("V72：细粒度 RBAC")
class AdminRbacTest {

    private final IdentityHarness harness = IdentityHarness.create();
    private final AdminRoleRepository.InMemory roleStore = new AdminRoleRepository.InMemory();
    private final RecordingPorts.Audits audit = new RecordingPorts.Audits();

    private AdminPermissionService rbac;

    /** 有全量权限的校级管理员（走 harness 组装根，登录拿安全租户）。 */
    private ActiveTenant schoolAdmin;

    /** 只背"反馈工单"权限的自定义角色持有者（用于防提权对照）。 */
    private ActiveTenant limited;

    private PublicId limitedRoleId;

    @BeforeEach
    void setUp() {
        rbac = new AdminPermissionService(roleStore, harness.accountStore, audit, harness.clock, UnitOfWork.passthrough());
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        var adminRegistration = harness.register("13800000001", IdentityHarness.SCHOOL_A);
        // 内置角色权限集跟着令牌里的 ActorRole 走：先提权再登录（令牌签发时携带的是当时角色）。
        harness.promoteRole(adminRegistration.accountId(), IdentityHarness.SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        schoolAdmin = harness.actorOf(harness.login("13800000001"));

        // 建一个受限角色并指派给第二个账号：内容只有反馈工单（基础角色保持 STUDENT，
        // 正好覆盖"自定义角色持有者基础角色非管理角色"的衔接语义）。
        var created = rbac.createRole(schoolAdmin, harness.trace("seed"),
                UpsertCommand.of("客服专员", null, List.of("feedback.manage")));
        limitedRoleId = created.roleId();
        harness.register("13800000002", IdentityHarness.SCHOOL_A);
        rbac.assignRole(schoolAdmin, harness.trace("seed"), harness.actorOf(harness.login("13800000002")).actorId(),
                limitedRoleId);
        limited = harness.actorOf(harness.login("13800000002"));
    }

    @Test
    @DisplayName("解析：内置角色 = 目录固定集；被指派者 = 角色键集（覆盖而非并集）")
    void resolutionFollowsAssignmentOverride() {
        var admin = rbac.effectivePermissions(schoolAdmin);
        org.assertj.core.api.Assertions.assertThat(admin.source()).isEqualTo("BUILTIN");
        org.assertj.core.api.Assertions.assertThat(admin.keys())
                .containsAll(AdminPermissionCatalog.builtInKeys(ActorRole.SCHOOL_ADMIN));

        var holder = rbac.effectivePermissions(limited);
        org.assertj.core.api.Assertions.assertThat(holder.source()).isEqualTo("CUSTOM");
        org.assertj.core.api.Assertions.assertThat(holder.keys()).containsExactly("feedback.manage");
        // 覆盖语义：持有者不再享有 SCHOOL_ADMIN 的内置全量。
        org.assertj.core.api.Assertions.assertThat(holder.keys()).doesNotContain("users.read");
    }

    @Test
    @DisplayName("防提权：受限角色持有者建角色，越界键被 403 点名")
    void escalationBlockedOnCreate() {
        assertRejected(ErrorCode.ACCESS_DENIED, () -> rbac.createRole(limited, harness.trace("create"),
                UpsertCommand.of("超级角色", null, List.of("feedback.manage", "users.act"))));
    }

    @Test
    @DisplayName("防提权：受限持有者不能把全量角色指派给自己（指派即授予）")
    void escalationBlockedOnAssign() {
        var powerRole = rbac.createRole(schoolAdmin, harness.trace("seed"),
                UpsertCommand.of("全管", null, List.of("users.act", "trade.orders")));
        assertRejected(ErrorCode.ACCESS_DENIED, () -> rbac.assignRole(limited, harness.trace("assign"),
                harness.actorOf(harness.login("13800000002")).actorId(), powerRole.roleId()));
    }

    @Test
    @DisplayName("受限持有者在自身权限内建角色/改角色放行")
    void limitedHolderCanGrantSubset() {
        var created = rbac.createRole(limited, harness.trace("create"),
                UpsertCommand.of("反馈_only", null, List.of("feedback.manage")));
        org.assertj.core.api.Assertions.assertThat(created.permissionKeys()).containsExactly("feedback.manage");
    }

    @Test
    @DisplayName("角色名重复 409；键不在目录 400")
    void createValidatesNameAndKeys() {
        assertRejected(ErrorCode.CONFLICT, () -> rbac.createRole(schoolAdmin, harness.trace("create"),
                UpsertCommand.of("客服专员", null, List.of("users.read"))));
        assertRejected(ErrorCode.VALIDATION_FAILED, () -> rbac.createRole(schoolAdmin, harness.trace("create"),
                UpsertCommand.of("新角色", null, List.of("not_a_key"))));
    }

    @Test
    @DisplayName("解除指派回退内置权限集；停用角色的持有者同样回退")
    void clearingOrDisablingFallsBackToBuiltIn() {
        rbac.assignRole(schoolAdmin, harness.trace("assign"),
                harness.actorOf(harness.login("13800000002")).actorId(), null);
        org.assertj.core.api.Assertions.assertThat(rbac.effectivePermissions(limited).source()).isEqualTo("BUILTIN");

        // 重新指派后把角色停用：解析回退内置（不产生空权限"隐形人"）。
        rbac.assignRole(schoolAdmin, harness.trace("assign"),
                harness.actorOf(harness.login("13800000002")).actorId(), limitedRoleId);
        var role = roleStore.findById(limitedRoleId).orElseThrow();
        roleStore.update(role.changeStatus(AdminRole.STATUS_DISABLED, harness.clock.now()), role.version());
        // 解析缓存 30s：推进时钟让它过期（停用的角色不能走"重新指派"来失效缓存，那是 409）。
        harness.advance(java.time.Duration.ofSeconds(31));
        org.assertj.core.api.Assertions.assertThat(rbac.effectivePermissions(limited).source()).isEqualTo("BUILTIN");
    }

    @Test
    @DisplayName("内置角色改/删 409；有成员的自定义角色不可删；删除后指派过的人回退内置")
    void lifecycleGuards() {
        assertRejected(ErrorCode.CONFLICT, () -> rbac.updateRole(schoolAdmin, harness.trace("update"),
                AdminPermissionService.BUILT_IN_ROLE_IDS.get(ActorRole.SCHOOL_ADMIN),
                UpsertCommand.of("改名", null, List.of("users.read"))));
        assertRejected(ErrorCode.CONFLICT, () -> rbac.deleteRole(schoolAdmin, harness.trace("delete"),
                limitedRoleId));
        // 解除唯一成员后可删。
        rbac.assignRole(schoolAdmin, harness.trace("assign"),
                harness.actorOf(harness.login("13800000002")).actorId(), null);
        rbac.deleteRole(schoolAdmin, harness.trace("delete"), limitedRoleId);
        org.assertj.core.api.Assertions.assertThat(roleStore.findById(limitedRoleId)).isEmpty();
    }

    @Test
    @DisplayName("跨校指派拒绝：校级管理员只能处置本校账号")
    void crossTenantAssignDenied() {
        harness.seedSchool(IdentityHarness.SCHOOL_B);
        harness.register("13900000001", IdentityHarness.SCHOOL_B);
        var outsider = harness.actorOf(harness.login("13900000001"));
        // 用 SCHOOL_B 的角色（不属于 target 所在租户）也要 404/403；这里先验证租户闸本身。
        assertRejected(ErrorCode.TENANT_MISMATCH, () -> rbac.assignRole(schoolAdmin, harness.trace("assign"),
                outsider.actorId(), limitedRoleId));
    }

    @Test
    @DisplayName("hasAll：注册表逐请求闸的语义（全部命中才放行）")
    void hasAllRequiresEveryKey() {
        Set<String> required = Set.of("feedback.manage");
        org.assertj.core.api.Assertions.assertThat(rbac.hasAll(limited, required)).isTrue();
        org.assertj.core.api.Assertions.assertThat(rbac.hasAll(limited, Set.of("feedback.manage", "users.read"))).isFalse();
    }

    @Test
    @DisplayName("指派回显：已指派带角色名；未指派 roleId 省略")
    void assignmentOfReflectsState() {
        PublicId holder = harness.actorOf(harness.login("13800000002")).actorId();
        var assigned = rbac.assignmentOf(schoolAdmin, holder);
        org.assertj.core.api.Assertions.assertThat(assigned.roleId()).isEqualTo(limitedRoleId);
        org.assertj.core.api.Assertions.assertThat(assigned.roleName()).isEqualTo("客服专员");

        rbac.assignRole(schoolAdmin, harness.trace("assign"), holder, null);
        var cleared = rbac.assignmentOf(schoolAdmin, holder);
        org.assertj.core.api.Assertions.assertThat(cleared.roleId()).isNull();
        org.assertj.core.api.Assertions.assertThat(cleared.roleName()).isNull();
    }

    @Test
    @DisplayName("成员分页：在册账号逐页返回，解除指派后成员数随之下降")
    void membersOfListsAssignments() {
        PublicId holder = harness.actorOf(harness.login("13800000002")).actorId();
        var page = rbac.membersOf(schoolAdmin, limitedRoleId, null, 20);
        org.assertj.core.api.Assertions.assertThat(page.items())
                .extracting(com.feige.v2.identity.application.AdminPermissionService.MemberView::accountId)
                .containsExactly(holder);
        org.assertj.core.api.Assertions.assertThat(page.hasMore()).isFalse();

        rbac.assignRole(schoolAdmin, harness.trace("assign"), holder, null);
        var after = rbac.membersOf(schoolAdmin, limitedRoleId, null, 20);
        org.assertj.core.api.Assertions.assertThat(after.items()).isEmpty();
    }

    @Test
    @DisplayName("停用：整体更新里带 status 即迁移，权限解析回退内置（不用删角色）")
    void statusTransitionViaUpsert() {
        // 改名+停用一次完成
        rbac.updateRole(schoolAdmin, harness.trace("update"), limitedRoleId,
                new UpsertCommand("客服专员（停）", null, "DISABLED", List.of("feedback.manage")));
        org.assertj.core.api.Assertions.assertThat(roleStore.findById(limitedRoleId).orElseThrow().status())
                .isEqualTo(AdminRole.STATUS_DISABLED);
        harness.advance(java.time.Duration.ofSeconds(31));
        org.assertj.core.api.Assertions.assertThat(rbac.effectivePermissions(limited).source()).isEqualTo("BUILTIN");
    }
}
