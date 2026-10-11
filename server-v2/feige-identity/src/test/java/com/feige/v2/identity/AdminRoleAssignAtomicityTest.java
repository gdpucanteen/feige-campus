package com.feige.v2.identity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.AdminPermissionService.UpsertCommand;
import com.feige.v2.identity.domain.AdminRole;
import com.feige.v2.identity.fakes.RecordingPorts;
import com.feige.v2.identity.port.AdminRoleRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.feige.v2.identity.V2Assertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 角色指派的两步写（删旧行 + 插新行）必须落在同一个工作单元内。
 *
 * <p>被锁的缺陷形状：{@code JooqAdminRoleRepository.assign} 的实现是
 * {@code clearAssignment(...)} 之后再 {@code insertInto(...)}，其注释写明"调用方事务同界时原子"；
 * 而 {@code AdminPermissionService.assignRole} 曾经不开边界，两条语句于是各自 autocommit——
 * 插新行失败（并发指派撞唯一键 {@code (tenant_id, account_id)}，或角色被并发删除撞外键）时
 * 旧指派行已经消失，账号权限静默回退内置集，对外却只留下一个错误响应。
 *
 * <p>全仓没有 {@code @Transactional}、也没有请求级事务过滤器，显式 {@link UnitOfWork} 是唯一的
 * 边界来源，所以"调用方事务同界"这一前提必须由应用层兑现并在单测里可观测。
 * 物理回滚后的行残留由真库 IT 负责（内存替身不模拟回滚），本类锁的是边界存在性与异常契约。
 */
@DisplayName("V72：角色指派两步写的事务边界")
class AdminRoleAssignAtomicityTest {

    /** 边界探针：记录边界开合次数，并允许仓储在每条写语句发生时读回"此刻是否在边界内"。 */
    private static final class BoundaryProbe implements UnitOfWork {

        private boolean active;
        int begun;
        int committed;
        int failed;

        boolean inside() {
            return active;
        }

        /** 台架在 setUp 里已经开过边界，每条用例只判自己那一次调用，必须先把读数清零。 */
        void reset() {
            begun = 0;
            committed = 0;
            failed = 0;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            begun++;
            active = true;
            try {
                T result = action.get();
                committed++;
                return result;
            } catch (RuntimeException failure) {
                failed++;
                throw failure;
            } finally {
                active = false;
            }
        }
    }

    /**
     * 照抄生产实现形状的替身：{@code assign} = 删旧行 + 插新行两条语句（不是 InMemory 的单次 put），
     * 并把每条语句发生时的边界状态记进 {@link #steps}。
     */
    private static final class TwoStepRoleStore implements AdminRoleRepository {

        private final AdminRoleRepository.InMemory delegate = new AdminRoleRepository.InMemory();
        private final BoundaryProbe probe;
        final List<String> steps = new ArrayList<>();
        boolean failAssignmentInsert;

        TwoStepRoleStore(BoundaryProbe probe) {
            this.probe = probe;
        }

        private void record(String statement) {
            steps.add(statement + ":" + (probe.inside() ? "in" : "out"));
        }

        @Override
        public void assign(long tenantId, PublicId accountId, PublicId roleId, PublicId assignedBy, Instant now) {
            // 与 JooqAdminRoleRepository.assign 同序：先清旧行，再插新行。
            record("assignment_delete");
            delegate.clearAssignment(tenantId, accountId);
            record("assignment_insert");
            if (failAssignmentInsert) {
                throw ErrorCode.CONFLICT.of("模拟并发指派撞 uk_admin_account_role (tenant_id, account_id)");
            }
            delegate.assign(tenantId, accountId, roleId, assignedBy, now);
        }

        @Override
        public void clearAssignment(long tenantId, PublicId accountId) {
            record("assignment_delete");
            delegate.clearAssignment(tenantId, accountId);
        }

        @Override
        public AdminRole insert(AdminRole role) {
            record("role_insert");
            return delegate.insert(role);
        }

        @Override
        public void replacePermissions(PublicId roleId, List<String> permissionKeys) {
            record("permissions_replace");
            delegate.replacePermissions(roleId, permissionKeys);
        }

        @Override
        public Optional<AdminRole> findById(PublicId roleId) {
            return delegate.findById(roleId);
        }

        @Override
        public List<AdminRole> findByTenant(long tenantId) {
            return delegate.findByTenant(tenantId);
        }

        @Override
        public AdminRole update(AdminRole next, long expectedVersion) {
            return delegate.update(next, expectedVersion);
        }

        @Override
        public List<String> permissionKeysOf(PublicId roleId) {
            return delegate.permissionKeysOf(roleId);
        }

        @Override
        public void delete(PublicId roleId) {
            delegate.delete(roleId);
        }

        @Override
        public long countMembers(PublicId roleId) {
            return delegate.countMembers(roleId);
        }

        @Override
        public Optional<Assignment> findAssignment(long tenantId, PublicId accountId) {
            return delegate.findAssignment(tenantId, accountId);
        }

        @Override
        public com.feige.v2.kernel.pagination.CursorPage<RoleMember> findMembers(PublicId roleId,
                                                                               PublicId afterAccountId, int limit) {
            return delegate.findMembers(roleId, afterAccountId, limit);
        }

        @Override
        public Optional<PublicId> assignedRoleId(long tenantId, PublicId accountId) {
            return delegate.assignedRoleId(tenantId, accountId);
        }
    }

    private final IdentityHarness harness = IdentityHarness.create();
    private final BoundaryProbe probe = new BoundaryProbe();
    private final TwoStepRoleStore roles = new TwoStepRoleStore(probe);
    private final RecordingPorts.Audits audit = new RecordingPorts.Audits();

    private AdminPermissionService rbac;
    private ActiveTenant schoolAdmin;
    private PublicId targetAccountId;
    private PublicId roleId;

    @BeforeEach
    void setUp() {
        rbac = new AdminPermissionService(roles, harness.accountStore, audit, harness.clock, probe);
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        var admin = harness.register("13800000001", IdentityHarness.SCHOOL_A);
        harness.promoteRole(admin.accountId(), IdentityHarness.SCHOOL_A, ActorRole.SCHOOL_ADMIN);
        schoolAdmin = harness.actorOf(harness.login("13800000001"));

        var target = harness.register("13800000002", IdentityHarness.SCHOOL_A);
        targetAccountId = harness.actorOf(harness.login("13800000002")).actorId();
        roleId = rbac.createRole(schoolAdmin, harness.trace("seed"),
                UpsertCommand.of("客服专员", null, List.of("feedback.manage"))).roleId();
    }

    @Test
    @DisplayName("量具自证（正/负对照）：同一个探针既能看见 createRole 在边界内写，也看见解除指派那条语句在边界外")
    void probeActuallyDistinguishesInsideFromOutside() {
        // 正对照：createRole 的两步写（角色行 + 权限集）早已包在 unitOfWork.inTransaction 里。
        probeAssertRoleCreateIsInsideBoundary();

        // 负对照：解除指派只有一条 DELETE 语句，本身不需要边界——探针必须报 out，
        // 否则"全都报 in"的坏量具也能让上面那条断言恒绿。
        rbac.assignRole(schoolAdmin, harness.trace("clear"), targetAccountId, null);
        assertThat(roles.steps)
                .as("单语句分支必须被探针判为边界外（这条同时证明探针不是恒真、且解除指派确实只有一条语句）")
                .isEqualTo(List.of("role_insert:in", "permissions_replace:in", "assignment_delete:out"));
    }

    private void probeAssertRoleCreateIsInsideBoundary() {
        roles.steps.clear();
        probe.reset();
        rbac.createRole(schoolAdmin, harness.trace("create"),
                UpsertCommand.of("另一个角色", null, List.of("feedback.manage")));
        assertThat(probe.begun).as("createRole 开一个工作单元").isEqualTo(1);
        assertThat(roles.steps)
                .as("角色行与权限集两步写都必须在同一边界内")
                .isEqualTo(List.of("role_insert:in", "permissions_replace:in"));
    }

    @Test
    @DisplayName("指派：删旧行与插新行必须落在同一个工作单元内（半提交会让权限静默回退内置集）")
    void assignRoleWrapsBothStatementsInOneBoundary() {
        roles.steps.clear();
        probe.reset();

        rbac.assignRole(schoolAdmin, harness.trace("assign"), targetAccountId, roleId);

        assertThat(probe.begun).as("两步写只开一个工作单元，不许两条语句各开一个").isEqualTo(1);
        assertThat(roles.steps)
                .as("DELETE 与 INSERT 都必须在边界内发生，顺序为删后插")
                .isEqualTo(List.of("assignment_delete:in", "assignment_insert:in"));
        assertThat(probe.committed).as("成功路径恰好提交一次").isEqualTo(1);
        assertThat(probe.failed).isZero();
    }

    @Test
    @DisplayName("插新行失败：异常原样穿透 CONFLICT，边界内失败、不提交，且不留 ALLOWED 指派审计")
    void assignmentInsertFailurePropagatesUnchanged() {
        roles.steps.clear();
        probe.reset();
        roles.failAssignmentInsert = true;

        assertRejected(ErrorCode.CONFLICT, () -> rbac.assignRole(
                schoolAdmin, harness.trace("assign"), targetAccountId, roleId));

        assertThat(probe.begun).as("失败也必须发生在工作单元边界内，否则旧指派行已 autocommit 删除").isEqualTo(1);
        assertThat(probe.failed).as("边界内失败计数一次").isEqualTo(1);
        assertThat(probe.committed).as("回滚路径不得报告提交").isZero();
        assertThat(audit.withAction("identity.role.assign"))
                .as("失败的指派不得留下 ALLOWED 审计（否则审计里会出现一次不存在的授权）")
                .isEmpty();
    }

    @Test
    @DisplayName("成功路径行为不回归：指派结果与解析来源仍是 CUSTOM")
    void successfulAssignStillTakesEffect() {
        var result = rbac.assignRole(schoolAdmin, harness.trace("assign"), targetAccountId, roleId);

        assertThat(result.roleId()).isEqualTo(roleId);
        var holder = harness.actorOf(harness.login("13800000002"));
        assertThat(rbac.effectivePermissions(holder).source()).isEqualTo("CUSTOM");
        assertThat(audit.withAction("identity.role.assign")).hasSize(1);
    }
}
