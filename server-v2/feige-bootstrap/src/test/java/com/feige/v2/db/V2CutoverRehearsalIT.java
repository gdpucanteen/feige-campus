package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.containers.Container.ExecResult;

/**
 * V2 一次性切换排练（交付审查 Agent E / Task 15 的真库证据）。
 *
 * <p>V2 的失败处置只有一条："关闭写入口 + 按经账本校验的 V2 快照恢复"
 * （scripts/v2/blue-green-deploy.ps1 / restore-drill.ps1 的编排即据此写成）。
 * 本测试在真 MySQL 上排练这条链路的数据库侧关键性质：
 * <ol>
 *   <li>mysqldump（--single-transaction）快照可用、可校验和；</li>
 *   <li>快照恢复进隔离库后，资金事实逐数一致（行数、分录净额、钱包余额）；</li>
 *   <li>flyway_schema_history 随快照一起恢复：恢复库的 Flyway 认为自己已在 head，
 *       迁移 0 条执行——这正是切换时"恢复完直接接流"的前提，恢复库不需要 repair。</li>
 * </ol>
 * 进程强杀/网络分区/两副本等拓扑级故障注入属 staging 演练（recovery-drill.mjs 与
 * blue-green 编排），不在单测容器内冒充。
 *
 * <p>需要 Docker，打 {@code integration} 标签，由 surefire 默认排除。
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2CutoverRehearsalIT {

    private static final String DATABASE = "feige_campus_v2";
    private static final String RESTORE_DATABASE = "feige_campus_v2_cutover_drill";
    private static final String SNAPSHOT_PATH = "/tmp/v2-cutover-rehearsal-snapshot.sql";

    private static final org.testcontainers.containers.MySQLContainer<?> MYSQL = new org.testcontainers.containers.MySQLContainer<>("mysql:8.4").withDatabaseName(DATABASE).withUsername("feige").withPassword("feige").withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--log-bin=binlog", "--gtid-mode=ON", "--enforce-gtid-consistency=ON");

    static {
        MYSQL.start();
    }

    private JdbcTemplate source;
    private int expectedMigrations;

    @BeforeAll
    void installAndSeed() throws IOException, SQLException {
        expectedMigrations = new org.springframework.core.io.support.PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql").length;
        assertThat(flyway(DATABASE).migrate().migrationsExecuted).isEqualTo(expectedMigrations);
        source = jdbcTemplate(DATABASE);
        try (Connection connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/rehearsal/cutover-seed.sql"));
        }
    }

    @Test
    @DisplayName("种子数据自洽：分录净额 == 钱包余额（对账的先决条件）")
    void seedIsReconciled() {
        assertThat(ledgerNetAmount(source)).isEqualTo(3000L);
        assertThat(walletAvailable(source)).isEqualTo(3000L);
    }

    @Test
    @DisplayName("快照 → 恢复进隔离库：资金事实逐数一致，恢复库 Flyway 已在 head")
    void snapshotRestorePreservesFactsAndFlywayState() throws Exception {
        ExecResult dump = MYSQL.execInContainer("sh", "-c",
                "mysqldump -uroot -pfeige --single-transaction --default-character-set=utf8mb4 --set-gtid-purged=OFF "
                        + DATABASE + " > " + SNAPSHOT_PATH);
        assertThat(dump.getExitCode()).as("mysqldump 必须成功：备份不可用就没有切换资格").isZero();

        String checksum = execOutput("sha256sum " + SNAPSHOT_PATH).split(" ")[0];
        long snapshotBytes = Long.parseLong(execOutput("wc -c " + SNAPSHOT_PATH).split(" ")[0]);
        assertThat(checksum).hasSize(64);
        assertThat(snapshotBytes).as("快照不得为空文件").isGreaterThan(10_000);

        assertThat(execOutput("mysql -uroot -pfeige -e 'CREATE DATABASE IF NOT EXISTS " + RESTORE_DATABASE + "'")).isNotNull();
        ExecResult restore = MYSQL.execInContainer("sh", "-c",
                "mysql -uroot -pfeige --default-character-set=utf8mb4 " + RESTORE_DATABASE + " < " + SNAPSHOT_PATH);
        assertThat(restore.getExitCode()).as("快照必须能整库导入隔离库").isZero();

        JdbcTemplate restored = jdbcTemplate(RESTORE_DATABASE);

        Map<String, Long> sourceCounts = moneyFactCounts(source);
        Map<String, Long> restoredCounts = moneyFactCounts(restored);
        assertThat(restoredCounts).as("资金事实逐表行数必须一致").isEqualTo(sourceCounts);

        assertThat(ledgerNetAmount(restored)).as("恢复库分录净额必须与源库一致").isEqualTo(ledgerNetAmount(source));
        assertThat(walletAvailable(restored)).as("恢复库钱包余额必须与源库一致").isEqualTo(walletAvailable(source));

        Integer historyInSource = source.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1", Integer.class);
        Integer historyInRestored = restored.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1", Integer.class);
        assertThat(historyInRestored).as("恢复库的迁移历史必须完整").isEqualTo(historyInSource).isEqualTo(expectedMigrations);

        assertThat(flyway(RESTORE_DATABASE).migrate().migrationsExecuted).as("恢复库必须已在 head：切换后接流不需要 repair/重放").isZero();
    }

    private Map<String, Long> moneyFactCounts(JdbcTemplate jdbc) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : List.of("wallet_account", "money_ledger_entry", "payment_order")) {
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
            counts.put(table, count == null ? 0L : count);
        }
        return counts;
    }

    private long ledgerNetAmount(JdbcTemplate jdbc) {
        Long net = jdbc.queryForObject("SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE -amount_minor END), 0) FROM money_ledger_entry", Long.class);
        return net == null ? 0L : net;
    }

    private long walletAvailable(JdbcTemplate jdbc) {
        Long available = jdbc.queryForObject("SELECT COALESCE(SUM(available_minor), 0) FROM wallet_account", Long.class);
        return available == null ? 0L : available;
    }

    /** 在容器内执行一条只读命令并返回标准输出（去掉末尾换行）。 */
    private String execOutput(String command) throws Exception {
        ExecResult result = MYSQL.execInContainer("sh", "-c", command);
        assertThat(result.getExitCode()).as("容器内命令必须成功：%s", command).isZero();
        return result.getStdout().trim();
    }

    private Flyway flyway(String database) {
        // 恢复库是 root 在容器内新建的，feige 用户对它没有授权；容器内 root 口令即 withPassword 的值。
        return Flyway.configure().dataSource(jdbcUrlFor(database), "root", MYSQL.getPassword()).locations("classpath:db/migration").table("flyway_schema_history").validateOnMigrate(true).load();
    }

    private JdbcTemplate jdbcTemplate(String database) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(jdbcUrlFor(database));
        dataSource.setUsername("root");
        dataSource.setPassword(MYSQL.getPassword());
        return new JdbcTemplate(dataSource);
    }

    private String jdbcUrlFor(String database) {
        return MYSQL.getJdbcUrl().replace("/" + DATABASE, "/" + database);
    }
}
