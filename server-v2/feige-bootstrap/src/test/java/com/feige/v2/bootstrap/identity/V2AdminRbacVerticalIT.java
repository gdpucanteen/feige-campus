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
    private JooqUnitOfWork unitOfWork;
    private IdentityConfiguration.IdentityServices identity;

    private ActiveTenant schoolAdmin;
    private PublicId holderId;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过（含 V72）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        // 池化 + ThreadLocalTransactionProvider，与生产唯一出处逐字同构（见 V2TestSchemas.transactionalDsl
        // 里那四种装配的实测表）。旧写法 `DSL.using(dataSource, MYSQL)` 根本没有事务提供者，
        // `JooqUnitOfWork.inTransaction` 在这里是空边界——本类所有"要么全成、要么全无"的承诺都只在替身
        // 上成立（§81.4 第 9 行），所以补了 assignmentTwoStepWrite* 那一对实测用例。
        var dsl = V2TestSchemas.transactionalDsl(V2TestSchemas.pooledDataSource(MYSQL));

        var cipher = new AesGcmCipher(new byte[32]);
        clock = TimeProvider.mutable(Instant.parse("2026-10-09T00:00:00Z"));
        var time = clock;
        var revocations = new JooqTokenRevocationStore(dsl);
        var jwt = new JwtTokenAdapter("v2-it-access-secret-0123456789ab".getBytes(), "feige-campus-v2-it", time,
                Duration.ofMinutes(10), revocations);
        var bcrypt = new BcryptPasswordAdapter(10);
        var outbox = new OutboxRepositoryJooq(dsl, new JacksonEventCodec(cipher), 5);
        var appender = new OutboxAppenders.Appender(outbox, new JacksonEventCodec(cipher), time);

        seedSchool(dsl, cipher);

        var accounts = new JooqAccountRepository(dsl, cipher);
        var ports = new IdentityConfiguration.PortBundle(
                accounts,
                new JooqCredentialRepository(dsl, cipher, new HmacIndexer("0123456789abcdef0123456789abcdef".getBytes())),
                new JooqDeviceSessionRepository(dsl),
                new JooqStudentVerificationRepository(dsl, cipher),
                new JooqSchoolRepository(dsl, cipher),
                new JooqSchoolAccessPolicyRepository(dsl),
                new JooqTenantMembershipRepository(dsl),
                bcrypt, bcrypt, jwt, jwt,
                new StudentIdentifierIndex("0123456789abcdef0123456789abcdef".getBytes()),
                new UnconfiguredVerificationEvidenceAdapter(),
                new TotpOtpAdapter(new JooqMfaTicketStore(dsl), cipher),
                new JooqAuditTrail(dsl, cipher),
                new JooqIdempotentRequestLog(dsl, cipher, Duration.ofDays(7)),
                new OutboxAppenders.ForIdentity(appender),
                time,
                new com.feige.v2.infrastructure.db.identity.JooqPublishedAgreementAdapter(dsl),
                new com.feige.v2.infrastructure.db.identity.JooqConsentRepository(dsl));
        identity = IdentityConfiguration.defaults().compose(ports);

        roleStore = new JooqAdminRoleRepository(dsl);
        // 与 rbac 共用同一个实例：JooqUnitOfWork 的深度记在本实例的 ThreadLocal 上，
        // 两个实例各自记账，嵌套时都会以为自己是外层（该类注释把这条约束写死了）。
        unitOfWork = new JooqUnitOfWork(dsl);
        rbac = new AdminPermissionService(roleStore, accounts, new JooqAuditTrail(dsl, cipher), time, unitOfWork);

        // 一名校级管理员 + 一名被指派者（真账号行，成员 join 的昵称才有事实）。
        // 账号 ID 直接取注册结果（登录名是 HMAC 索引列，测试没必要绕道反查）。
        var adminRegistration = identity.identity().register(
                new RegisterCommand("13800007401", PASSWORD, "管理员甲", SCHOOL, itConsents()),
                com.feige.v2.identity.application.RequestContext.of("it-seed"));
        schoolAdmin = new ActiveTenant(adminRegistration.accountId(), SCHOOL, SCHOOL,
                ActorRole.SCHOOL_ADMIN, 1L, null);
        var memberRegistration = identity.identity().register(
                new RegisterCommand("13800007402", PASSWORD, "成员乙", SCHOOL, itConsents()),
                com.feige.v2.identity.application.RequestContext.of("it-seed"));
        holderId = memberRegistration.accountId();
    }

    private void seedSchool(org.jooq.DSLContext dsl, AesGcmCipher cipher) {
        new JooqSchoolRepository(dsl, cipher).insert(
                com.feige.v2.identity.domain.School.open(SCHOOL, PublicId.random(), "RBAC 示范大学",
                        null, Instant.now()));
        new JooqSchoolAccessPolicyRepository(dsl).insert(
                com.feige.v2.identity.domain.SchoolAccessPolicy.initial(SCHOOL, Instant.now()));
        // V-20 同意闭环：注册校验只认 PUBLISHED 版本——发布两份必同意协议到测试版本。
        dsl.execute(org.jooq.impl.DSL.sql(
                "UPDATE agreement_document SET status='PUBLISHED', version='v1.0', updated_at=UTC_TIMESTAMP(6) "
                        + "WHERE doc_key IN ('USER_AGREEMENT','PRIVACY_POLICY')"));
    }

    /** V-20 注册同意清单（两条必同意协议 + 测试版本）。 */
    private static java.util.List<com.feige.v2.identity.application.ConsentInput> itConsents() {
        return java.util.List.of(
                new com.feige.v2.identity.application.ConsentInput("USER_AGREEMENT", "v1.0"),
                new com.feige.v2.identity.application.ConsentInput("PRIVACY_POLICY", "v1.0"));
    }

    /** 注册一名本校成员并返回账号 ID（真账号行，成员 join 的昵称才有事实）。 */
    private PublicId registerMember(String phone, String displayName) {
        var registration = identity.identity().register(
                new RegisterCommand(phone, PASSWORD, displayName, SCHOOL, itConsents()),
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
                "SELECT COUNT(*) FROM admin_role_permission WHERE role_id = ? AND permission_key = 'feedback.manage'",
                Integer.class, UuidBytes.toBytes(created.roleId().uuid())))
                // 原写法按 permission_key 数全表（"COUNT(*) WHERE permission_key='feedback.manage' = 1"），
                // 那是在数"整张表里恰好有一个角色背这个键"——多一个用例就红，且红了也说不清是谁的行。
                // 按 role_id 收窄才是本用例真正要钉的那件事：这个角色的权限子表里有这一行。
                .as("权限行必须归属于刚建的角色，而不是数全表")
                .isEqualTo(1);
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

    // ------------------------------------------------------ 两步写的真库原子性（§81.4 第 5/9 行）

    /** 建两个角色并把 member 指派到第一个（走生产路径：服务内已有工作单元）。 */
    private PublicId[] seedTwoRolesAndAssignFirst(PublicId member) {
        // 角色名必须逐例唯一（uk_admin_role_tenant_name）：UUIDv7 的**前 8 个字符是时间前缀**，
        // 同一秒内注册的成员会撞在一起，所以整串拿来做后缀，别截断。
        var first = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-rb-1"),
                UpsertCommand.of("回滚甲-" + member.value(), null, List.of("users.read"))).roleId();
        var second = rbac.createRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-rb-2"),
                UpsertCommand.of("回滚乙-" + member.value(), null, List.of("feedback.manage"))).roleId();
        rbac.assignRole(schoolAdmin, com.feige.v2.identity.application.RequestContext.of("it-rb-a"), member, first);
        return new PublicId[]{first, second};
    }

    private int assignmentRowsFromAnotherConnection(PublicId member) {
        // jdbc 挂在另一个 DriverManagerDataSource 上（与池化那组连接彼此独立），
        // 这一读就是 V2TestSchemas 实测表里那句"从**另一条**连接数"。
        Integer counted = jdbc.queryForObject(
                "SELECT COUNT(*) FROM admin_account_role WHERE tenant_id = ? AND account_id = ?",
                Integer.class, SCHOOL, UuidBytes.toBytes(member.uuid()));
        return counted == null ? -1 : counted;
    }

    @Test
    @DisplayName("真库边界有牙：改派的两步写失败后，旧指派行仍在（另一条连接读到甲角色）")
    void assignmentTwoStepWriteRollsBackOnRealDatabase() {
        var member = registerMember("13800007406", "成员己");
        var roles = seedTwoRolesAndAssignFirst(member);
        var first = roles[0];
        var second = roles[1];

        assertThatThrownBy(() -> unitOfWork.inTransaction(() -> {
            roleStore.assign(SCHOOL, member, second, schoolAdmin.actorId(), clock.now());
            // 生产上的失败点是"并发指派撞 uk_admin_account_role"或"角色被并发删除"，单线程造不出那个交错；
            // 要判定的不是异常从哪儿来，而是边界有没有把前面那条 DELETE 一起撤销。
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("模拟两步写之后的失败");
        })).isInstanceOf(V2Exception.class);

        assertThat(roleStore.assignedRoleId(SCHOOL, member))
                .as("回滚后账号应仍指向甲角色（不是乙、也不是空）")
                .contains(first);
        assertThat(assignmentRowsFromAnotherConnection(member))
                .as("另一条连接上仍恰好 1 行 ⇒ 边界内的两条语句一起消失了")
                .isEqualTo(1);
        assertThat(roleStore.countMembers(second)).as("乙角色不该留下在册成员").isZero();
    }

    @Test
    @DisplayName("对照：同一形状不带边界 ⇒ 旧指派真的消失（改前生产形状，两例读数相反才证明判据测的是边界）")
    void sameShapeWithoutBoundaryHalfCommits() {
        var member = registerMember("13800007407", "成员庚");
        var roles = seedTwoRolesAndAssignFirst(member);
        var first = roles[0];
        var second = roles[1];

        assertThatThrownBy(() -> {
            roleStore.assign(SCHOOL, member, second, schoolAdmin.actorId(), clock.now());
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("同样在两步写之后失败");
        }).isInstanceOf(V2Exception.class);

        // 这一例必须读到与上一例**相反**的结果：DELETE 已 autocommit、INSERT 也已 autocommit，
        // 失败只发生在这两条都落下之后 ⇒ 账号被改派到乙、甲那行没了，而对外是一个错误响应。
        assertThat(roleStore.assignedRoleId(SCHOOL, member))
                .as("无边界时乙角色那行留下了（半提交）")
                .contains(second);
        assertThat(roleStore.assignedRoleId(SCHOOL, member))
                .as("甲角色那行已经 autocommit 删掉，回滚救不回来")
                .get().isNotEqualTo(first);
        assertThat(roleStore.countMembers(second)).as("半提交在真库里是可数的").isEqualTo(1);
    }
}
