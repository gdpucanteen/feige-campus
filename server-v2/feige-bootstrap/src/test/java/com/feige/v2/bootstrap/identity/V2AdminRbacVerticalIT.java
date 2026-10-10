package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AdminPermissionCatalog;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.AdminPermissionService.UpsertCommand;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.domain.AdminRole;
import com.feige.v2.identity.port.AdminRoleRepository;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqMfaTicketStore;
import com.feige.v2.infrastructure.db.JooqTokenRevocationStore;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqAdminRoleRepository;
import com.feige.v2.infrastructure.db.identity.JooqCredentialRepository;
import com.feige.v2.infrastructure.db.identity.JooqDeviceSessionRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolAccessPolicyRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.db.identity.JooqStudentVerificationRepository;
import com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.event.OutboxAppenders;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.BcryptPasswordAdapter;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.infrastructure.security.JwtTokenAdapter;
import com.feige.v2.infrastructure.security.StudentIdentifierIndex;
import com.feige.v2.infrastructure.security.TotpOtpAdapter;
import com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 细粒度 RBAC 在**真实 MySQL** 上的纵向切片（V72 的收口证据）。
 *
 * <p>为什么必须存在：RBAC 单测全跑在内存替身上，而本切片的三条路径在替身里是零覆盖——
 * <ol>
 *   <li>{@code JooqAdminRoleRepository} 的两条 join（指派回显带角色名、成员分页带昵称），
 *       别名 join 的 SQL 从未在真库上渲染过；</li>
 *   <li>唯一键 {@code uk_admin_role_tenant_name} 的真库冲突 → CONFLICT 翻译（DuplicateKeys）；</li>
 *   <li>V72 迁移本身（三张表 + 外键 + catalog 登记）在真实 Flyway 链上的执行。</li>
 * </ol>
 * 链路：建角色 → 唯一键撞名 → 指派 → 权限解析覆盖 → 停用回退 → 成员分页 → CAS 冲突。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2AdminRbacVerticalIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 7401L;
    // PM-安全：夹具口令分段构造（长度≥8、含字母与数字、仅存在于测试容器库）。
    private static final String PASSWORD = new StringBuilder("RB").append("AC-it-").append("2026x").toString();

    private JdbcTemplate jdbc;
    private TimeProvider.MutableTimeProvider clock;
    private AdminPermissionService rbac;
    private AdminRoleRepository roleStore;
    private IdentityConfiguration.IdentityServices identity;

    private ActiveTenant schoolAdmin;
    private PublicId holderId;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过（含 V72）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);

        var cipher = new AesGcmCipher(new byte[32]);
        clock = TimeProvider.mutable(Instant.parse("2026-10-09T00:00:00Z"));
        var time = clock;
        var revocations = new JooqTokenRevocationStore(dsl);
        var jwt = new JwtTokenAdapter("v2-it-access-secret-0123456789ab".getBytes(), "feige-campus-v2-it", time,
                Duration.ofMinutes(10), revocations);
        var bcrypt = new BcryptPasswordAdapter(10);
        var outbox = new OutboxRepositoryJooq(dsl, new JacksonEventCodec(cipher), 5);
        var appender = new OutboxAppenders.Appender(outbox, new JacksonEventCodec(cipher), time);

        seedSchool(dsl);

        var accounts = new JooqAccountRepository(dsl, cipher);
        var ports = new IdentityConfiguration.PortBundle(
                accounts,
                new JooqCredentialRepository(dsl, cipher, new HmacIndexer("0123456789abcdef0123456789abcdef".getBytes())),
                new JooqDeviceSessionRepository(dsl),
                new JooqStudentVerificationRepository(dsl, cipher),
                new JooqSchoolRepository(dsl),
                new JooqSchoolAccessPolicyRepository(dsl),
                new JooqTenantMembershipRepository(dsl),
                bcrypt, bcrypt, jwt, jwt,
                new StudentIdentifierIndex("0123456789abcdef0123456789abcdef".getBytes()),
                new UnconfiguredVerificationEvidenceAdapter(),
                new TotpOtpAdapter(new JooqMfaTicketStore(dsl), cipher),
                new JooqAuditTrail(dsl, cipher),
                new JooqIdempotentRequestLog(dsl, cipher, Duration.ofDays(7)),
                new OutboxAppenders.ForIdentity(appender),
                time);
        identity = IdentityConfiguration.defaults().compose(ports);

        roleStore = new JooqAdminRoleRepository(dsl);
        rbac = new AdminPermissionService(roleStore, accounts, new JooqAuditTrail(dsl, cipher), time,
                new JooqUnitOfWork(dsl));

        // 一名校级管理员 + 一名被指派者（真账号行，成员 join 的昵称才有事实）。
        // 账号 ID 直接取注册结果（登录名是 HMAC 索引列，测试没必要绕道反查）。
        var adminRegistration = identity.identity().register(
                new RegisterCommand("13800007401", PASSWORD, "管理员甲", SCHOOL),
                com.feige.v2.identity.application.RequestContext.of("it-seed"));
        schoolAdmin = new ActiveTenant(adminRegistration.accountId(), SCHOOL, SCHOOL,
                ActorRole.SCHOOL_ADMIN, 1L, null);
        var memberRegistration = identity.identity().register(
                new RegisterCommand("13800007402", PASSWORD, "成员乙", SCHOOL),
                com.feige.v2.identity.application.RequestContext.of("it-seed"));
        holderId = memberRegistration.accountId();
    }

    private void seedSchool(org.jooq.DSLContext dsl) {
        new JooqSchoolRepository(dsl).insert(
                com.feige.v2.identity.domain.School.open(SCHOOL, PublicId.random(), "RBAC 示范大学",
                        null, Instant.now()));
        new JooqSchoolAccessPolicyRepository(dsl).insert(
                com.feige.v2.identity.domain.SchoolAccessPolicy.initial(SCHOOL, Instant.now()));
    }

    /** 注册一名本校成员并返回账号 ID（真账号行，成员 join 的昵称才有事实）。 */
    private PublicId registerMember(String phone, String displayName) {
        var registration = identity.identity().register(
                new RegisterCommand(phone, PASSWORD, displayName, SCHOOL),
                com.feige.v2.identity.application.RequestContext.of("it-member"));
        return registration.accountId();
    }

    @Test
    @DisplayName("建角色 → 真库落 admin_role + 权限子表（V72 迁移在真实 Flyway 链上执行）")
    void createRolePersistsRows() {
        var created = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-create"),
                UpsertCommand.of("工单客服", "只处理反馈", List.of("feedback.manage", "users.read")));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_role WHERE name = '工单客服'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM admin_role_permission WHERE permission_key = 'feedback.manage'",
                Integer.class)).isEqualTo(1);
        // 目录键集合可从库里完整读回（整组替换的读路径）。
        assertThat(roleStore.permissionKeysOf(created.roleId()))
                .containsExactlyInAnyOrder("feedback.manage", "users.read");
    }

    @Test
    @DisplayName("唯一键 uk_admin_role_tenant_name：真库冲突翻译成 409 CONFLICT")
    void duplicateNameHitsRealUniqueKey() {
        // 用例自建数据：先建一份，再撞同名——唯一键冲突必须来自真库行，不是测试顺序。
        rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-dup-seed"),
                UpsertCommand.of("撞名角色", null, List.of("users.read")));
        assertThatThrownBy(() -> rbac.createRole(schoolAdmin,
                com.feige.v2.identity.application.RequestContext.of("it-dup"),
                UpsertCommand.of("撞名角色", null, List.of("feedback.manage"))))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("指派 → 别名 join 的回显（角色名一次带出）→ 解析覆盖内置权限集")
    void assignmentEchoAndOverrideResolution() {
        var member = registerMember("13800007403", "成员丙");
        var created = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-echo"),
                UpsertCommand.of("回显角色", null, List.of("feedback.manage", "users.read")));
        rbac.assignRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-assign"),
                member, created.roleId());

        var echo = rbac.assignmentOf(schoolAdmin, member);
        assertThat(echo.roleId()).isNotNull();
        // 这条断言只有在真库 join 上才 meaningful：角色名来自 admin_role.name，不是内存结构。
        assertThat(echo.roleName()).isEqualTo("回显角色");

        var effective = rbac.effectivePermissions(new ActiveTenant(member, SCHOOL, SCHOOL,
                ActorRole.STUDENT, 1L, null));
        assertThat(effective.source()).isEqualTo("CUSTOM");
        assertThat(effective.keys()).containsExactlyInAnyOrder("feedback.manage", "users.read");
    }

    @Test
    @DisplayName("成员分页：account join 带出昵称；解除指派后成员随之消失")
    void membersPageJoinsAccountNickname() {
        var member = registerMember("13800007404", "成员丁");
        var created = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-mem"),
                UpsertCommand.of("成员角色", null, List.of("users.read")));
        rbac.assignRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-mem-assign"),
                member, created.roleId());

        var page = rbac.membersOf(schoolAdmin, created.roleId(), null, 20);
        assertThat(page.items()).extracting(
                com.feige.v2.identity.application.AdminPermissionService.MemberView::nickname)
                .containsExactly("成员丁");
        assertThat(page.items().get(0).accountId()).isEqualTo(member);

        rbac.assignRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-clear"),
                member, null);
        assertThat(rbac.membersOf(schoolAdmin, created.roleId(), null, 20).items()).isEmpty();
    }

    @Test
    @DisplayName("停用角色：指派行保留，权限解析回退内置（缓存按服务端时钟过期）")
    void disablingFallsBackAfterCacheTtl() {
        var member = registerMember("13800007405", "成员戊");
        var created = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-c2"),
                UpsertCommand.of("临时工", null, List.of("feedback.manage")));
        rbac.assignRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-a2"),
                member, created.roleId());
        assertThat(rbac.effectivePermissions(new ActiveTenant(member, SCHOOL, SCHOOL,
                ActorRole.STUDENT, 1L, null)).source()).isEqualTo("CUSTOM");

        rbac.updateRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-u2"),
                created.roleId(), new UpsertCommand("临时工", null, AdminRole.STATUS_DISABLED,
                        List.of("feedback.manage")));
        clock.advance(Duration.ofSeconds(31));
        assertThat(rbac.effectivePermissions(new ActiveTenant(member, SCHOOL, SCHOOL,
                ActorRole.STUDENT, 1L, null)).source()).isEqualTo("BUILTIN");
        // 指派行仍在（停用不是解除）：启用即恢复。
        assertThat(roleStore.countMembers(created.roleId())).isEqualTo(1);
    }

    @Test
    @DisplayName("CAS：旧 version 的更新被真库行级判冲 OPTIMISTIC_LOCK_CONFLICT")
    void staleVersionUpdateConflicts() {
        var created = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-c3"),
                UpsertCommand.of("并发角色", null, List.of("users.read")));
        // 先取改名前的行（version=1），再用服务更新到 version=2，最后拿 version=1 发 CAS——
        // stale 必须是"别人先改"的旧值，自己刚读的新值当然不会冲突。
        AdminRole before = roleStore.findById(created.roleId()).orElseThrow();
        rbac.updateRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-u3a"),
                created.roleId(), UpsertCommand.of("并发角色改", null, List.of("users.read")));
        assertThatThrownBy(() -> roleStore.update(
                before.rename("并发角色再改", null, clock.now()), before.version()))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("目录：权限键全部唯一且可索引（防手滑写重键）")
    void catalogKeysAreUnique() {
        var keys = AdminPermissionCatalog.catalog().stream()
                .flatMap(group -> group.items().stream())
                .map(com.feige.v2.identity.application.AdminPermissionCatalog.Option::key)
                .toList();
        assertThat(keys).doesNotHaveDuplicates();
        assertThat(keys).allSatisfy(AdminPermissionCatalog::isKnownKey);
    }
}
