package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptStatementFailedException;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * V2 迁移排练（交付审查 Agent E / Task 3"rollback、唯一键/外键、租户隔离"的真库证据）。
 *
 * <p>{@link V2SchemaInstallIT} 证明了"空库装得上、重复装不变"；本类补上它没有证明的三件事：
 * <ol>
 *   <li>完整回滚序列能逆序拆除整库并重新安装；</li>
 *   <li>schema_catalog 登记与真实 information_schema 逐表对得上（append-only / PII 密文列
 *       两套判据从"解析 SQL 文本"换成分母是"真库列"再算一遍，防解析器与 DDL 漂移）；</li>
 *   <li>租户列、唯一键、外键在真库上真的会拒绝坏数据，而不是只在文档里拒绝。</li>
 * </ol>
 *
 * <p>需要 Docker，打 {@code integration} 标签，由 surefire 默认排除（同 V2SchemaInstallIT）。
 * 所有写操作都是 {@code src/test/resources/db/rehearsal/} 下的固定夹具（数据全为字面量，
 * 无任何外部输入），经 ScriptUtils 执行；读操作经 JdbcTemplate 走调用点内联字面量。
 * 各测试用互不重叠的固定主键，顺序无关（回滚演练拆库重装后，schema 与初始状态逐列一致）。
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2MigrationRehearsalIT {

    private static final org.testcontainers.containers.MySQLContainer<?> MYSQL = new org.testcontainers.containers.MySQLContainer<>("mysql:8.4").withDatabaseName("feige_campus_v2").withUsername("feige").withPassword("feige").withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00");

    static {
        MYSQL.start();
    }

    @Test
    void errandCommitmentRollbackKeepsNonemptyEvidenceAndEmptyUndoReinstalls() throws Exception {
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(),MYSQL.getUsername(),MYSQL.getPassword())) {
            jdbc.update("insert into errand_approval_commitment(approval_id,tenant_id,order_id,schema_version,order_version,impact_revision,decision_json) "
                    + "values(uuid_to_bin('00000000-0000-0000-0000-000000000212'),1,uuid_to_bin(uuid()),1,1,repeat('a',64),'{}')");
            var undo = new ClassPathResource("db/migration/rollback/U213__errand_approval_commitment.sql");
            try {
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection,undo))
                        .isInstanceOf(ScriptStatementFailedException.class)
                        .hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("select count(*) from errand_approval_commitment",Integer.class)).isOne();
                assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name='errand_approval_commitment'",Integer.class)).isOne();
            } finally { jdbc.update("delete from errand_approval_commitment where approval_id=uuid_to_bin('00000000-0000-0000-0000-000000000212')"); }
            ScriptUtils.executeSqlScript(connection,undo);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name='errand_approval_commitment'",Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name='errand_approval_commitment'",Integer.class)).isZero();
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V213__errand_approval_commitment.sql"));
            assertThat(jdbc.queryForObject("select count(*) from errand_approval_commitment",Integer.class)).isZero();
        }
    }

    private JdbcTemplate jdbc;

    @Test
    void feedbackFollowUpRollbackPreservesEvidenceAndAllowsEmptyReinstall() throws Exception {
        long school = 28101L;
        String ticket = "01970000-0000-7000-8000-000000000281";
        String supplement = "01970000-0000-7000-8000-000000000282";
        var undo = new ClassPathResource("db/migration/rollback/U281__feedback_secondhand_follow_up.sql");
        try (var connection = connection()) {
            jdbc.update("""
                    INSERT INTO feedback_ticket(id, tenant_id, account_id, kind, detail_ciphertext, state, created_at)
                    VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 'OTHER', X'00', 'OPEN', UTC_TIMESTAMP(6))
                    """, ticket, school, ticket);
            try {
                assertThatThrownBy(() -> jdbc.update("""
                        INSERT INTO feedback_ticket_secondhand_source VALUES (?, UUID_TO_BIN(?), 'SECONDHAND_ORDER', UUID_TO_BIN(?))
                        """, school + 1, ticket, ticket))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                jdbc.update("""
                        INSERT INTO feedback_ticket_secondhand_source VALUES (?, UUID_TO_BIN(?), 'SECONDHAND_ORDER', UUID_TO_BIN(?))
                        """, school, ticket, ticket);
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_secondhand_source", Integer.class)).isOne();
                jdbc.update("DELETE FROM feedback_ticket_secondhand_source WHERE tenant_id=?", school);
                jdbc.update("""
                        INSERT INTO feedback_ticket_supplement
                        VALUES (?, UUID_TO_BIN(?), UUID_TO_BIN(?), UUID_TO_BIN(?), 'test-281-key', X'00', UTC_TIMESTAMP(6))
                        """, school, ticket, supplement, ticket);
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_supplement", Integer.class)).isOne();
            } finally {
                jdbc.update("DELETE FROM feedback_ticket_supplement WHERE tenant_id=?", school);
                jdbc.update("DELETE FROM feedback_ticket_secondhand_source WHERE tenant_id=?", school);
                jdbc.update("DELETE FROM feedback_ticket WHERE tenant_id=? AND id=UUID_TO_BIN(?)", school, ticket);
            }
            ScriptUtils.executeSqlScript(connection, undo);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V281__feedback_secondhand_follow_up.sql"));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_supplement", Integer.class)).isZero();
        }
    }

    @Test
    void errandActionReceiptRollbackPreservesNonemptyEvidenceAndEmptyUndoReinstalls() throws Exception {
        try (var connection = connection()) {
            jdbc.update("insert into errand_action_receipt(tenant_id,actor_id,key_hash,order_id,request_fingerprint,receipt_json,occurred_at) "
                    + "values(1,uuid_to_bin(uuid()),repeat('a',64),uuid_to_bin(uuid()),repeat('b',64),'{}',utc_timestamp(6))");
            var undo = new ClassPathResource("db/migration/rollback/U220__errand_action_receipt.sql");
            try {
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("select count(*) from errand_action_receipt", Integer.class)).isOne();
                assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name='errand_action_receipt'", Integer.class)).isOne();
            } finally { jdbc.update("delete from errand_action_receipt where tenant_id=1"); }
            ScriptUtils.executeSqlScript(connection, undo);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name='errand_action_receipt'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name='errand_action_receipt'", Integer.class)).isZero();
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V220__errand_action_receipt.sql"));
            assertThat(jdbc.queryForObject("select count(*) from errand_action_receipt", Integer.class)).isZero();
        }
    }

    @Test
    void errandUrgeReceiptRollbackPreservesNonemptyEvidenceAndEmptyUndoReinstalls() throws Exception {
        try (var connection = connection()) {
            jdbc.update("insert into errand_urge_receipt(tenant_id,actor_id,key_hash,order_id,request_fingerprint,urge_count,urged_at,cooldown_until) "
                    + "values(1,uuid_to_bin(uuid()),repeat('a',64),uuid_to_bin(uuid()),repeat('b',64),1,utc_timestamp(6),utc_timestamp(6))");
            var undo = new ClassPathResource("db/migration/rollback/U222__errand_urge_receipt.sql");
            try {
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("select count(*) from errand_urge_receipt", Integer.class)).isOne();
                assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name='errand_urge_receipt'", Integer.class)).isOne();
            } finally { jdbc.update("delete from errand_urge_receipt where tenant_id=1"); }
            ScriptUtils.executeSqlScript(connection, undo);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name='errand_urge_receipt'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name='errand_urge_receipt'", Integer.class)).isZero();
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V222__errand_urge_receipt.sql"));
            assertThat(jdbc.queryForObject("select count(*) from errand_urge_receipt", Integer.class)).isZero();
        }
    }

    @Test
    void legacyRepublishConsentRollbackPreservesNonemptyAuthorEvidenceAndReinstallsWhenEmpty() throws Exception {
        try (var connection = connection()) {
            String source = "00000000-0000-0000-0000-000000000227";
            jdbc.update("insert into secondhand_legacy_republish_consent(tenant_id,source_listing_id,"
                            + "republished_listing_id,seller_id,source_version,consent_version,consented_at) "
                            + "values(1,uuid_to_bin(?),uuid_to_bin(uuid()),uuid_to_bin(uuid()),3,"
                            + "'SECONDHAND_LEGACY_ANONYMOUS_REPUBLISH_V1',utc_timestamp(6))", source);
            var undo = new ClassPathResource(
                    "db/migration/rollback/U227__secondhand_legacy_republish_consent.sql");
            try {
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class)
                        .hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("select count(*) from secondhand_legacy_republish_consent",
                        Integer.class)).isOne();
                assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=?",
                        Integer.class, "secondhand_legacy_republish_consent")).isOne();
            } finally {
                jdbc.update("delete from secondhand_legacy_republish_consent where tenant_id=1 "
                        + "and source_listing_id=uuid_to_bin(?)", source);
            }
            ScriptUtils.executeSqlScript(connection, undo);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() "
                    + "and table_name='secondhand_legacy_republish_consent'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=?", Integer.class,
                    "secondhand_legacy_republish_consent")).isZero();
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V227__secondhand_legacy_republish_consent.sql"));
            assertThat(jdbc.queryForObject("select count(*) from secondhand_legacy_republish_consent", Integer.class))
                    .isZero();
        }
    }

    @Test
    void legacyNoticePolicyRollbackPreservesNonemptySchoolConfigurationAndReinstallsWhenEmpty() throws Exception {
        try (var connection = connection()) {
            jdbc.update("insert into secondhand_legacy_notice_policy(tenant_id,enabled,reminder_interval_hours,"
                    + "max_reminder_count,response_window_days,overdue_action,revision,updated_at,updated_by) "
                    + "values(1,1,72,4,30,'KEEP_PRIVATE',1,utc_timestamp(6),uuid_to_bin(uuid()))");
            var undo = new ClassPathResource("db/migration/rollback/U229__secondhand_legacy_notice_policy.sql");
            try {
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class)
                        .hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("select count(*) from secondhand_legacy_notice_policy", Integer.class))
                        .isOne();
                assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=?",
                        Integer.class, "secondhand_legacy_notice_policy")).isOne();
            } finally {
                jdbc.update("delete from secondhand_legacy_notice_policy where tenant_id=1");
            }
            ScriptUtils.executeSqlScript(connection, undo);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() "
                    + "and table_name='secondhand_legacy_notice_policy'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=?",
                    Integer.class, "secondhand_legacy_notice_policy")).isZero();
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V229__secondhand_legacy_notice_policy.sql"));
            assertThat(jdbc.queryForObject("select count(*) from secondhand_legacy_notice_policy", Integer.class))
                    .isZero();
        }
    }

    @Test
    void legacyOverdueAuditRollbackPreservesNonemptyEvidenceAndReinstallsWhenEmpty() throws Exception {
        try (var connection = connection()) {
            var contentId = UUID.randomUUID().toString();
            jdbc.update("insert into legacy_content_overdue_audit(id,tenant_id,content_family,content_id,action,"
                            + "source_state,first_notice_at,response_deadline,acted_at,operator_id,policy_revision) "
                            + "values(uuid_to_bin(uuid()),1,'FORUM_COMMENT',uuid_to_bin(?),'SOFT_DELETE',"
                            + "'POLICY_HIDDEN','2026-11-01 00:00:00','2026-12-01 00:00:00',"
                            + "'2026-12-02 00:00:00',uuid_to_bin(uuid()),4)", contentId);
            var undo = new ClassPathResource("db/migration/rollback/U230__legacy_content_overdue_audit.sql");
            try {
                assertThatThrownBy(() -> ScriptUtils.executeSqlScript(connection, undo))
                        .isInstanceOf(ScriptStatementFailedException.class)
                        .hasRootCauseInstanceOf(SQLException.class);
                assertThat(jdbc.queryForObject("select count(*) from legacy_content_overdue_audit",
                        Integer.class)).isOne();
                assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=?",
                        Integer.class, "legacy_content_overdue_audit")).isOne();
            } finally {
                jdbc.update("delete from legacy_content_overdue_audit where content_id=uuid_to_bin(?)", contentId);
            }
            ScriptUtils.executeSqlScript(connection, undo);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=database() "
                    + "and table_name='legacy_content_overdue_audit'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from schema_catalog where table_name=?", Integer.class,
                    "legacy_content_overdue_audit")).isZero();
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V230__legacy_content_overdue_audit.sql"));
            assertThat(jdbc.queryForObject("select count(*) from legacy_content_overdue_audit", Integer.class)).isZero();
        }
    }

    private int expectedMigrations;
    private List<Resource> rollbacks;

    @BeforeAll
    void installFromEmpty() throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        // 两组脚本来自同一次 Maven 资源复制，长测期间新增源码迁移不会改变本次快照。
        var migrations = resolver.getResources("classpath*:db/migration/V*__*.sql");
        rollbacks = Arrays.stream(resolver.getResources("classpath*:db/migration/rollback/U*__*.sql"))
                .sorted(Comparator.comparingInt(V2MigrationRehearsalIT::scriptVersion).reversed())
                .toList();
        expectedMigrations = migrations.length;
        assertThat(expectedMigrations).as("迁移目录不得为空").isPositive();
        assertThat(rollbacks.stream().map(V2MigrationRehearsalIT::scriptVersion).toList())
                .as("同一构建快照的迁移与回滚版本必须一一对应")
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(migrations)
                        .map(V2MigrationRehearsalIT::scriptVersion)
                        .toList());
        assertThat(flyway().migrate().migrationsExecuted).isEqualTo(expectedMigrations);
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(MYSQL.getJdbcUrl());
        dataSource.setUsername(MYSQL.getUsername());
        dataSource.setPassword(MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    @DisplayName("完整回滚序列逆序执行后整库只剩 flyway_schema_history，且能原样装回")
    void fullRollbackDrillTearsDownAndReinstalls() throws Exception {
        int baseTablesBefore = baseTableCount();
        for (Resource rollback : rollbacks) {
            try (Connection connection = connection()) {
                ScriptUtils.executeSqlScript(connection, rollback);
            }
        }

        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'", String.class)).as("逆序回滚后不得残留任何业务表").isEmpty();

        // 运维陷阱（回滚演练首跑实测）：U 脚本不删 flyway_schema_history，此时 migrate() 会
        // "成功执行 0 条"——history 声称已应用、实际是空库。整库重建必须先清 history。
        jdbc.execute("DROP TABLE flyway_schema_history");
        assertThat(flyway().migrate().migrationsExecuted).as("拆干净后必须能从空库原样装回").isEqualTo(expectedMigrations);
        assertThat(baseTableCount()).as("重装后的基表数必须与回滚前一致").isEqualTo(baseTablesBefore);
    }

    @Test
    @DisplayName("schema_catalog 与真实 information_schema 逐表对账（append-only / PII 密文列）")
    void catalogMatchesRealSchema() {
        Map<String, CatalogRow> catalog = new LinkedHashMap<>();
        jdbc.query("SELECT table_name, classification, append_only, pii_columns FROM schema_catalog", rs -> {
            catalog.put(rs.getString(1), new CatalogRow(rs.getString(2), rs.getInt(3), rs.getString(4)));
        });

        Map<String, List<String>> columnsByTable = new LinkedHashMap<>();
        jdbc.query("SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = DATABASE()", rs -> {
            columnsByTable.computeIfAbsent(rs.getString(1), k -> new java.util.ArrayList<>()).add(rs.getString(2));
        });

        List<String> base = jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'", String.class);
        // schema_catalog 是基表但按设计不登记自身（与 flyway_schema_history 同属"登记器"）。
        List<String> businessTables = base.stream().filter(name -> !"schema_catalog".equals(name)).toList();
        assertThat(businessTables).as("基表集合与登记集合必须一一对应：既不缺登也不多登").containsExactlyInAnyOrderElementsOf(catalog.keySet());

        for (String table : businessTables) {
            CatalogRow row = catalog.get(table);
            List<String> columns = columnsByTable.getOrDefault(table, List.of());
            assertThat(columns).as("表 %s 必须真实存在且有列", table).isNotEmpty();
            if (row.appendOnly() == 1) {
                assertThat(columns).as("append_only 表 %s 不得有可改写事实的列", table).doesNotContain("updated_at", "deleted_at");
            }
            List<String> declaredPii = row.piiColumns() == null || row.piiColumns().isBlank() ? List.of() : List.of(row.piiColumns().split(","));
            assertThat(columns.stream().filter(c -> c.endsWith("_ciphertext")).toList()).as("表 %s 的密文列必须全部登记进 pii_columns", table).allMatch(declaredPii::contains);
            assertThat(declaredPii).as("表 %s 登记的 pii_columns 必须真实存在", table).allMatch(columns::contains);
        }
    }

    @Test
    @DisplayName("租户列在真库上拒绝 NULL、隔离两校数据、唯一键拒绝重复授权")
    void tenantColumnEnforcesIsolation() throws SQLException {
        runFixture("db/rehearsal/account-tenant.sql");
        // ScriptUtils 把底层 SQLException 包成 ScriptStatementFailedException；
        // NULL tenant_id 是 1048、重复授权是 1062，根因都映射到完整性约束违规。
        assertThatThrownBy(() -> runFixture("db/rehearsal/membership-null-tenant.sql")).as("tenant_id NOT NULL 是跨校越权的第一道闸：NULL 必须被数据库拒绝").isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(java.sql.SQLIntegrityConstraintViolationException.class);

        runFixture("db/rehearsal/membership-tenant-100-a.sql");
        runFixture("db/rehearsal/membership-tenant-200.sql");
        Long tenant100Rows = jdbc.queryForObject("SELECT COUNT(*) FROM tenant_membership WHERE tenant_id = 100", Long.class);
        assertThat(tenant100Rows).as("租户过滤必须只看到本租户的授权").isEqualTo(1L);

        assertThatThrownBy(() -> runFixture("db/rehearsal/membership-tenant-100-b.sql")).as("uk_membership (tenant_id, account_id, role) 必须拒绝重复授权").isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(java.sql.SQLIntegrityConstraintViolationException.class);
    }

    @Test
    @DisplayName("全库唯一的外键 fk_credential_account 真的在拦孤儿凭据")
    void foreignKeyRejectsOrphanCredential() throws SQLException {
        runFixture("db/rehearsal/account-credential.sql");
        assertThatThrownBy(() -> runFixture("db/rehearsal/credential-orphan.sql")).as("凭据不得指向不存在的账号：fk_credential_account 必须拒绝").isInstanceOf(ScriptStatementFailedException.class).hasRootCauseInstanceOf(java.sql.SQLIntegrityConstraintViolationException.class);

        runFixture("db/rehearsal/credential-valid.sql");
        Long passwordCredentials = jdbc.queryForObject("SELECT COUNT(*) FROM credential WHERE kind = 'PASSWORD'", Long.class);
        assertThat(passwordCredentials).as("账号存在后合法凭据必须落库").isEqualTo(1L);
    }

    /** 执行一个固定夹具；语句失败时异常原样抛出，由调用方断言类型。 */
    private void runFixture(String classpathLocation) throws SQLException {
        Resource fixture = new ClassPathResource(classpathLocation);
        try (Connection connection = connection()) {
            ScriptUtils.executeSqlScript(connection, fixture);
        }
    }

    private int baseTableCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'", Integer.class);
        return count == null ? 0 : count;
    }

    private Flyway flyway() {
        return Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()).locations("classpath:db/migration").table("flyway_schema_history").validateOnMigrate(true).load();
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    }

    private static int scriptVersion(Resource script) {
        String filename = script.getFilename();
        return Integer.parseInt(filename.substring(1, filename.indexOf("__")));
    }

    private record CatalogRow(String classification, int appendOnly, String piiColumns) {
    }
}
