package com.feige.v2.identity;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.MembershipSelection;
import com.feige.v2.identity.domain.MembershipStatus;
import com.feige.v2.identity.domain.TenantMembership;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 同校多角色的确定性选择策略（HANDOFF §2.3）：
 * 仍生效优先 → STUDENT 优先 → 最早创建（membershipId 的 UUIDv7 时间序）。
 * 登录 home 租户解析、refresh、authenticate、切校、回收全部走这一个纯函数，
 * 单测把次序钉死，任何路径都不再"随机命中一条"。
 */
class MembershipSelectionTest {

    private static final Instant T0 = IdentityHarness.T0;

    /** membershipId 用受控的 UUIDv7 毫秒生成：毫秒更早的 id 在 PublicId.compare 下严格更小。 */
    private static TenantMembership grant(long createdAtMillis, ActorRole role) {
        return TenantMembership.grant(PublicId.random(createdAtMillis, new SecureRandom()), PublicId.random(),
                IdentityHarness.SCHOOL_A, role, PublicId.random(), T0);
    }

    private static TenantMembership withStatus(TenantMembership membership, MembershipStatus status) {
        return membership.changeStatus(status, membership.accountId(), "测试状态", T0);
    }

    @Test
    @DisplayName("空候选与全无效候选返回 empty，由调用方决定安全错误")
    void emptyOrAllInactiveYieldsEmpty() {
        assertThat(MembershipSelection.select(List.of())).isEmpty();
        assertThat(MembershipSelection.select(null)).isEmpty();

        TenantMembership revoked = withStatus(grant(T0.toEpochMilli(), ActorRole.STUDENT),
                MembershipStatus.REVOKED);
        assertThat(MembershipSelection.select(List.of(revoked))).isEmpty();
    }

    @Test
    @DisplayName("单角色账号行为不变：唯一 ACTIVE 关系即生效关系")
    void singleMembershipBehavesAsBefore() {
        TenantMembership student = grant(T0.toEpochMilli(), ActorRole.STUDENT);

        assertThat(MembershipSelection.select(List.of(student))).contains(student);
    }

    @Test
    @DisplayName("同校双角色：STUDENT 优先，即使 MODERATOR 创建得更早")
    void studentWinsEvenWhenModeratorIsOlder() {
        TenantMembership olderModerator = grant(T0.toEpochMilli() - 60_000, ActorRole.MODERATOR);
        TenantMembership newerStudent = grant(T0.toEpochMilli(), ActorRole.STUDENT);
        assertThat(PublicId.compare(olderModerator.membershipId(), newerStudent.membershipId()))
                .as("前置校验：MODERATOR 的 id 确实更早")
                .isNegative();

        var selected = MembershipSelection.select(List.of(olderModerator, newerStudent));

        assertThat(selected).contains(newerStudent);
    }

    @Test
    @DisplayName("没有 STUDENT 时取最早创建的生效关系（id 升序）")
    void fallsBackToEarliestWhenNoStudent() {
        TenantMembership earliestAdmin = grant(T0.toEpochMilli() - 60_000, ActorRole.SCHOOL_ADMIN);
        TenantMembership laterModerator = grant(T0.toEpochMilli(), ActorRole.MODERATOR);

        var selected = MembershipSelection.select(List.of(laterModerator, earliestAdmin));

        assertThat(selected).contains(earliestAdmin);
    }

    @Test
    @DisplayName("SUSPENDED 的 STUDENT 不遮蔽生效的 MODERATOR：先过滤再排序")
    void suspendedStudentDoesNotShadowActiveRole() {
        TenantMembership suspendedStudent =
                withStatus(grant(T0.toEpochMilli(), ActorRole.STUDENT), MembershipStatus.SUSPENDED);
        TenantMembership activeModerator = grant(T0.toEpochMilli(), ActorRole.MODERATOR);

        var selected = MembershipSelection.select(List.of(suspendedStudent, activeModerator));

        assertThat(selected).contains(activeModerator);
    }

    @Test
    @DisplayName("平台级哨兵关系不参与同校选择：哨兵不是可切入的租户")
    void platformWideSentinelNeverSelected() {
        TenantMembership sentinel = TenantMembership.grantPlatformWide(PublicId.random(), PublicId.random(),
                PublicId.random(), T0);
        TenantMembership student = grant(T0.toEpochMilli(), ActorRole.STUDENT);

        var selected = MembershipSelection.select(List.of(sentinel, student));

        assertThat(selected).contains(student);
        assertThat(MembershipSelection.select(List.of(sentinel))).isEmpty();
    }

    @Test
    @DisplayName("登录解析走同一策略：同校双角色账号登录得 STUDENT，authenticate 与之一致")
    void loginResolvesHomeRoleByTheSamePolicy() {
        IdentityHarness harness = IdentityHarness.create();
        harness.seedSchool(IdentityHarness.SCHOOL_A);
        var accountId = harness.register("dual", IdentityHarness.SCHOOL_A).accountId();
        // 追加同校第二条角色关系：uk_membership (tenant_id, account_id, role) 允许并存。
        harness.membershipStore.insert(TenantMembership.grant(harness.nextId(), accountId,
                IdentityHarness.SCHOOL_A, ActorRole.SCHOOL_ADMIN, accountId, IdentityHarness.T0));

        var login = harness.login("dual");

        assertThat(login.role())
                .as("home 租户角色按策略解析为 STUDENT，而不是随 tie-break 随机命中")
                .isEqualTo(ActorRole.STUDENT);
        // authenticate 取当前关系表事实：与登录同一选择次序，token claim 的 tenantVersion 对得上行。
        assertThat(harness.authenticate(login).tenant().role()).isEqualTo(ActorRole.STUDENT);
    }
}
