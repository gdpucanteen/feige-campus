package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.CampusAdminService.CreateCommand;
import com.feige.v2.identity.application.CampusAdminService.CampusView;
import com.feige.v2.identity.application.CampusAdminService.PublicCampus;
import com.feige.v2.identity.application.CampusAdminService.UpdateCommand;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.domain.SchoolStatus;
import com.feige.v2.identity.fakes.InMemoryRepositories;
import com.feige.v2.identity.fakes.InMemoryRepositories.Schools;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

import static com.feige.v2.identity.V2Assertions.assertRejected;
import static com.feige.v2.identity.V2Assertions.assertRejectedWithDetail;
import static org.assertj.core.api.Assertions.assertThat;

/** 校区管理用例（V78）：坐标持久化/校验、切校策略默认值、CAS 与权限面。 */
@DisplayName("V78 校区管理")
class CampusAdminServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-10-09T00:00:00Z");

    private final Schools schoolStore = new InMemoryRepositories.Schools();
    private final InMemoryRepositories.Memberships membershipStore = new InMemoryRepositories.Memberships();
    private final com.feige.v2.identity.fakes.RecordingPorts.Audits auditStore =
            new com.feige.v2.identity.fakes.RecordingPorts.Audits();
    private final TimeProvider time = () -> T0;
    private final java.util.List<Long> provisioned = new java.util.ArrayList<>();
    private final java.util.List<Long> subsidyAccountsProvisioned = new java.util.ArrayList<>();
    private final CampusAdminService service = new CampusAdminService(schoolStore, membershipStore,
            auditStore, new com.feige.v2.identity.application.DomainEventFactory(time), time,
            new com.feige.v2.identity.port.TenantAccountProvisioningPort() {
                @Override
                public void provisionPlatformRevenue(long tenantId, Instant at) {
                    provisioned.add(tenantId);
                }

                @Override
                public void provisionPlatformSubsidy(long tenantId, Instant at) {
                    subsidyAccountsProvisioned.add(tenantId);
                }
            }, com.feige.v2.kernel.tx.UnitOfWork.passthrough());

    private ActiveTenant platformAdmin;

    @BeforeEach
    void seed() {
        schoolStore.insert(School.open(TENANT, PublicId.random(), "肥哥示范大学", null,
                School.MemberSwitchPolicy.ALLOWED, T0));
        platformAdmin = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.PLATFORM_ADMIN, 1L,
                java.util.Set.of());
    }

    @Test
    @DisplayName("新建带坐标：DECIMAL(9,6) 精度往返，切校策略按请求落库")
    void createCarriesCoordinatesAndPolicy() {
        CampusView created = service.create(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t1"),
                new CreateCommand("望麓校区", School.MemberSwitchPolicy.LOCKED, null, null));
        // create 不带坐标（管理端可稍后编辑补配），先验证默认；再 update 两枚坐标验证 withCoordinates CAS。
        assertThat(created.latitude()).isNull();

        CampusView updated = service.update(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t2"),
                new UpdateCommand(created.schoolId(), null, null, School.MemberSwitchPolicy.LOCKED,
                        new java.math.BigDecimal("30.5"), new java.math.BigDecimal("114.0879"),
                        created.version(), "补录坐标"));
        assertThat(updated.latitude()).isEqualByComparingTo(new java.math.BigDecimal("30.5"));
        assertThat(updated.longitude()).isEqualByComparingTo(new java.math.BigDecimal("114.0879"));
        assertThat(updated.memberSwitchPolicy()).isEqualTo(School.MemberSwitchPolicy.LOCKED);
        assertThat(updated.version()).isEqualTo(created.version() + 1);
    }

    @Test
    @DisplayName("坐标越界在域构造期拒绝：|lat|>90 / |lng|>180")
    void outOfRangeCoordinatesRejected() {
        CampusView base = service.create(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t1"),
                new CreateCommand("坐标校区", School.MemberSwitchPolicy.ALLOWED, null, null));
        assertRejectedWithDetail(ErrorCode.VALIDATION_FAILED, "纬度",
                () -> service.update(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t2"),
                        new UpdateCommand(base.schoolId(), null, null, null,
                                new java.math.BigDecimal("91"), null, base.version(), "越界纬度")));
        assertRejectedWithDetail(ErrorCode.VALIDATION_FAILED, "经度",
                () -> service.update(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t3"),
                        new UpdateCommand(base.schoolId(), null, null, null,
                                null, new java.math.BigDecimal("181"), base.version(), "越界经度")));
    }

    @Test
    @DisplayName("publicDirectory 只出 ACTIVE 校区；停用即从目录摘除")
    void publicDirectoryFiltersDisabled() {
        service.create(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t1"),
                new CreateCommand("在营校区", School.MemberSwitchPolicy.LOCKED, null, null));
        CampusView disabled = service.create(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t2"),
                new CreateCommand("停用校区", School.MemberSwitchPolicy.ALLOWED, null, null));
        service.update(platformAdmin, com.feige.v2.identity.application.RequestContext.of("t3"),
                new UpdateCommand(disabled.schoolId(), null, SchoolStatus.DISABLED, null,
                        null, null, disabled.version(), "停办"));

        List<PublicCampus> directory = service.publicDirectory();
        assertThat(directory).extracting(PublicCampus::name)
                .contains("在营校区", "肥哥示范大学")
                .doesNotContain("停用校区");
    }

    @Test
    @DisplayName("非平台管理员不能新建校区；校级管理员只能调本校切校策略")
    void permissionBoundariesHold() {
        ActiveTenant schoolAdmin = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
        assertRejectedWithDetail(ErrorCode.ACCESS_DENIED, "平台管理员",
                () -> service.create(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("t1"),
                        new CreateCommand("私设校区", School.MemberSwitchPolicy.LOCKED, null, null)));

        CampusView own = service.list(platformAdmin).stream()
                .filter(view -> view.schoolId() == TENANT).findFirst().orElseThrow();
        // 校级管理员改本校切校策略：允许（名称/启停才平台独占）
        CampusView updated = service.update(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("t2"),
                new UpdateCommand(TENANT, null, null, School.MemberSwitchPolicy.LOCKED,
                        null, null, own.version(), "按产品要求锁定切校"));
        assertThat(updated.memberSwitchPolicy()).isEqualTo(School.MemberSwitchPolicy.LOCKED);
    }

    @Test
    @DisplayName("建校区同事务开平台收入户；开户失败即建校失败（不留收不了钱的学校）")
    void createProvisionsRevenueAccountAndFailsClosed() {
        CampusView created = service.create(platformAdmin, RequestContext.of("t-prov"),
                new CreateCommand("开户校区", School.MemberSwitchPolicy.ALLOWED, null, null));
        assertThat(provisioned).as("开户必须用新学校的 tenant_id").containsExactly(created.schoolId());
        assertThat(subsidyAccountsProvisioned).as("建校时同时开补贴负债池")
                .containsExactly(created.schoolId());

        CampusAdminService failing = new CampusAdminService(schoolStore, membershipStore, auditStore,
                new DomainEventFactory(time), time,
                (tenantId, at) -> {
                    throw ErrorCode.INTERNAL_ERROR.of("开户失败");
                }, com.feige.v2.kernel.tx.UnitOfWork.passthrough());
        org.assertj.core.api.Assertions.assertThat(org.assertj.core.api.Assertions.catchThrowable(
                        () -> failing.create(platformAdmin, RequestContext.of("t-prov-fail"),
                                new CreateCommand("开户失败校区", School.MemberSwitchPolicy.ALLOWED, null, null))))
                .as("开户失败不得被吞成建校成功").isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }
}
