package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V2 空库安装与重复执行证据（附录B Task 3 验证项："V2 新库从空库执行迁移成功；
 * 迁移重复执行不会产生不可预期结构"）。
 *
 * <p>需要 Docker，因此打 {@code integration} 标签、由 surefire 默认排除；CI 在有 Docker 的
 * runner 上执行 {@code mvn test -Dgroups=integration -Dsurefire.excludedGroups=}。
 * 本机无 Docker 时这是记录在案的证据缺口，不得声称已通过。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2SchemaInstallIT {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("feige_campus_v2")
            .withUsername("feige")
            .withPassword("feige")
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00");

    private JdbcTemplate jdbc;

    private Flyway flyway() {
        return Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration")
                .table("flyway_schema_history")
                .validateOnMigrate(true)
                .load();
    }

    @BeforeAll
    void install() throws Exception {
        // 期望值取自迁移目录本身，而不是写死常量：写死会让"新增一支迁移"必须记得来改这里，
        // 忘了就把一次真实的安装证据降级成一条假失败（V8 加进来时就踩过）。
        int expected = new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/migration/V*__*.sql").length;
        assertThat(expected).as("迁移目录不得为空").isPositive();
        assertThat(flyway().migrate().migrationsExecuted).isEqualTo(expected);
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(MYSQL.getJdbcUrl());
        dataSource.setUsername(MYSQL.getUsername());
        dataSource.setPassword(MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void secondMigrationRunIsANoOp() {
        assertThat(flyway().migrate().migrationsExecuted).isZero();

    }

    @Test
    void installsEveryTableAndRegistersAllOfThem() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class);
        assertThat(tables).contains("money_ledger_entry", "outbox_event", "inbox_event",
                "payment_callback_inbox", "schema_catalog", "secondhand_order", "student_verification");
        assertThat(tables).hasSizeGreaterThanOrEqualTo(90);

        int registered = jdbc.queryForObject("SELECT COUNT(*) FROM schema_catalog", Integer.class);
        // 未登记的表只允许有 flyway_schema_history（外加自身），其余必须被 schema_catalog 覆盖
        assertThat(tables).hasSize(registered + 2);
    }

    @Test
    void tenantOwnedTablesReallyHaveNotNullTenantColumn() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            ResultSet result = statement.executeQuery(
                    "SELECT c.table_name FROM schema_catalog c WHERE c.classification = 'TENANT_OWNED' AND NOT EXISTS ("
                            + "SELECT 1 FROM information_schema.columns col WHERE col.table_schema = DATABASE() "
                            + "AND col.table_name = c.table_name AND col.column_name = 'tenant_id' "
                            + "AND col.is_nullable = 'NO')");
            assertThat(result.next()).as("存在缺少 NOT NULL tenant_id 的 TENANT_OWNED 表").isFalse();
        }
    }

    @Test
    void ledgerRejectsDuplicateBusinessEvent() throws Exception {
        // 唯一键是 (business_event_id, account_id, direction)，不是 business_event_id 单列：
        // 一笔业务事件本就产生多条分录（借贷两侧），收窄成单列会把复式记账写死。
        // 因此这里的性质是"同一事件在同一账户的同一方向上不得入账两次"，
        // 并且要同时证明"不同方向的第二条腿仍然允许"，否则等于没测到过度约束的那一侧。
        String account = "019ca6b1dc0077c7967e2e72e8757d65";
        String insert = "INSERT INTO money_ledger_entry (id, business_event_id, account_id, direction, "
                + "amount_minor, currency, balance_after, source_type, source_id, occurred_at) VALUES ("
                + "UNHEX(REPLACE(UUID(),'-','')), 'evt-dup-test', UNHEX('" + account + "'), 'CREDIT', 100, 'CNY', "
                + "100, 'TOP_UP', UNHEX(REPLACE(UUID(),'-','')), UTC_TIMESTAMP(6))";
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(insert)).isEqualTo(1);
            assertThatThrownBy(() -> statement.executeUpdate(insert))
                    .isInstanceOf(java.sql.SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("uk_ledger_business_event");

            String otherLeg = insert.replace("'CREDIT'", "'DEBIT'");
            assertThat(statement.executeUpdate(otherLeg))
                    .as("同一事件的另一条腿必须允许，否则复式记账无法落账")
                    .isEqualTo(1);
        }
    }

    @Test
    void utf8mb4AndUtcAreEnforcedAtContainerLevel() throws Exception {
        assertThat(jdbc.queryForObject(
                "SELECT @@character_set_database", String.class)).isEqualTo("utf8mb4");
        assertThat(jdbc.queryForObject("SELECT @@session.time_zone", String.class)).isIn(List.of("+00:00", "SYSTEM"));
    }
}
