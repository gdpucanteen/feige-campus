package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.domain.School;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.db.money.JooqTenantAccountProvisioning;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.SQLDialect;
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
 * 新建校区 → 平台收入户开户（真库）：建校与开户同一事务。
 *
 * <p>两条必须成立的事实：
 * <ol>
 *   <li>建校成功后，资金侧就有这所学校的 {@code PLATFORM_REVENUE} 行——否则该校第一笔佣金确认
 *       会在资金侧以 {@code RESOURCE_NOT_FOUND} 被拒，放款永远停在"结算失败"；</li>
 *   <li>开户失败时学校行<b>不能留下来</b>：一所收不了钱的学校比建不出来更糟。</li>
 * </ol>
 *
 * <p>装配与生产同构（池化 + {@code ThreadLocalTransactionProvider}）：非池化下事务提供者不生效，
 * 第二条断言会假绿——这是本仓资金/交易 IT 的既有教训。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("新建校区开户事务（真库）")
class CampusAccountProvisioningIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static org.jooq.DSLContext dsl;
    private static JooqUnitOfWork unitOfWork;
    private static JooqSchoolRepository schools;
    private static TimeProvider time;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        org.jooq.impl.DefaultConfiguration configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        dsl = DSL.using(configuration);
        unitOfWork = new JooqUnitOfWork(dsl);
        var cipher = new AesGcmCipher(new byte[32]);
        schools = new JooqSchoolRepository(dsl, cipher);
        time = TimeProvider.system();
    }

    @Test
    @DisplayName("建校成功即开好收入户；开户失败则学校行随事务回滚")
    void createSchoolAndRevenueAccountAtomically() {
        CampusAdminService service = service(new JooqTenantAccountProvisioning(dsl));
        CampusAdminService.CampusView created = service.create(platformAdmin(), RequestContext.of("it-campus"),
                new CampusAdminService.CreateCommand("开户用例校区", School.MemberSwitchPolicy.ALLOWED, null, null));

        long schoolId = created.schoolId();
        assertThat(count("school", "id = " + schoolId)).as("学校必须真的落库").isEqualTo(1);
        assertThat(revenueRows(schoolId)).as("建校即开收入户").isEqualTo(1);
        assertThat(subsidyRows(schoolId)).as("建校即开零余额补贴负债池").isEqualTo(1);
        String seededId = jdbc.queryForObject("SELECT HEX(id) FROM ledger_account"
                + " WHERE tenant_id = ? AND kind = 'PLATFORM_REVENUE'", String.class, schoolId);
        assertThat(seededId).as("id 必须与 V97 同一确定性派生（00000000-0000-7000-8000-<租户 id 低 48 位>）")
                .isEqualTo(String.format("00000000000070008000%012x", schoolId)
                        .toUpperCase(java.util.Locale.ROOT));

        // 开户失败：学校行必须随事务回滚，不能留下一所收不了钱的学校
        CampusAdminService failing = service((tenantId, at) -> {
            throw new IllegalStateException("IT 注入的开户失败");
        });
        assertThatThrownBy(() -> failing.create(platformAdmin(), RequestContext.of("it-campus-fail"),
                new CampusAdminService.CreateCommand("开户失败校区", School.MemberSwitchPolicy.ALLOWED, null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IT 注入");
        Integer leftover = jdbc.queryForObject("SELECT COUNT(*) FROM school WHERE name = ?", Integer.class,
                "开户失败校区");
        assertThat(leftover).as("开户失败不得留下学校").isZero();
    }

    // ------------------------------------------------------------------ 工具

    private static CampusAdminService service(com.feige.v2.identity.port.TenantAccountProvisioningPort port) {
        AuditTrailPort audit = fact -> {
        };
        return new CampusAdminService(schools, new com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository(dsl),
                audit, new com.feige.v2.identity.application.DomainEventFactory(time), time, port, unitOfWork);
    }

    private static ActiveTenant platformAdmin() {
        return new ActiveTenant(PublicId.random(), 1L, 1L, ActorRole.PLATFORM_ADMIN, 1L, Set.of());
    }

    private static int revenueRows(long tenantId) {
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_account"
                + " WHERE tenant_id = ? AND kind = 'PLATFORM_REVENUE'", Integer.class, tenantId);
        return rows == null ? 0 : rows;
    }

    private static int subsidyRows(long tenantId) {
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_account"
                + " WHERE tenant_id = ? AND kind = 'PLATFORM_SUBSIDY' AND account_nature = 'LIABILITY'"
                + " AND balance_minor = 0 AND frozen_minor = 0", Integer.class, tenantId);
        return rows == null ? 0 : rows;
    }

    private static int count(String table, String where) {
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + where, Integer.class);
        return rows == null ? 0 : rows;
    }
}
