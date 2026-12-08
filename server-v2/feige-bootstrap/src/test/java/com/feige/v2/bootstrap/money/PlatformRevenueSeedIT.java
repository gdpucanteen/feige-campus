package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.money.JooqLedgerRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.settlement.SettlementLegPlanner;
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
 * 平台收入户播种（V97/U97）的真库验收。
 *
 * <p>这条播种不是"给个默认值"：{@code ledger_account} 此前<b>没有任何</b>开户脚本，平台收入户在生产上是
 * 空集，{@code SettlementLegPlanner.requireRevenue()} 拿到 null 直接 404——佣金那一截只能停在担保持有户上。
 *
 * <p>三条要钉的语义：
 * <ol>
 *   <li>播下的行必须<b>读得出来</b>：{@code LedgerAccount.tenantId} 是基元 long，GLOBAL(tenant_id NULL)
 *       行在 mapAccount 里按缺列处理，所以只能是租户级行——这条用例直接走真仓储的
 *       {@code findPlatformAccount} 读回，而不是只数行数；</li>
 *   <li><b>重复执行不重复播种</b>：唯一键对 NULL owner 不生效，守住这件事的只有 NOT EXISTS；</li>
 *   <li><b>回滚只删未动账的行</b>：余额非零说明分录已经落在这个户上，删掉它会让分录指向不存在的科目。</li>
 * </ol>
 *
 * <p>SQL 从迁移/回滚文件里逐字抠出来执行（不是在本文件里另写一份），因此本用例验的就是要上线的字节；
 * 迁移在真实库里的执行顺序由 Flyway 与本套件其它用例共同保证。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("平台收入户播种（V97/U97，真库）")
class PlatformRevenueSeedIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9701L;
    private static final long TENANT_WITH_MOVEMENT = 9702L;

    private static JdbcTemplate jdbc;
    private static JooqLedgerRepository ledger;

    @BeforeAll
    static void wireAgainstRealDatabase() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway（含 V97）必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(flywaySource);
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        org.jooq.impl.DefaultConfiguration configuration = new org.jooq.impl.DefaultConfiguration();
        configuration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        configuration.setTransactionProvider(new org.jooq.impl.ThreadLocalTransactionProvider(
                configuration.connectionProvider()));
        configuration.set(SQLDialect.MYSQL);
        ledger = new JooqLedgerRepository(DSL.using(configuration),
                new CursorCodec("feige-platform-revenue-it-cursor-0123456789".getBytes(StandardCharsets.UTF_8),
                        Duration.ofMinutes(30)),
                TimeProvider.system());
    }

    @Test
    @DisplayName("每所学校播一行收入户、能被真仓储读出、重复执行不重复播种，U97 精确删回")
    void seedIsReadableIdempotentAndReversible() throws IOException {
        seedSchool(TENANT);
        String seed = statementOf("src/main/resources/db/migration/V97__seed_platform_revenue_account.sql");
        String rollback = statementOf("src/main/resources/db/migration/rollback/U97__seed_platform_revenue_account.sql");

        jdbc.execute(seed);
        jdbc.execute(seed);

        assertThat(revenueRows(TENANT)).as("幂等：同一学校只能有一行").isEqualTo(1);
        LedgerAccount account = ledger.findPlatformAccount(TENANT, LedgerAccountType.PLATFORM_REVENUE,
                        AccountNature.REVENUE)
                .orElseThrow(() -> new AssertionError("播种行读不出来：GLOBAL/租户口径与读取侧不一致"));
        assertThat(account.tenantId()).isEqualTo(TENANT);
        assertThat(account.type()).isEqualTo(LedgerAccountType.PLATFORM_REVENUE);
        assertThat(account.nature()).isEqualTo(AccountNature.REVENUE);
        assertThat(account.ownerId()).as("平台科目不挂个人").isNull();
        assertThat(account.currency()).isEqualTo("CNY");
        assertThat(account.frozen()).isFalse();

        jdbc.execute(rollback);
        assertThat(revenueRows(TENANT)).as("U97 只删自己播下的那一行").isZero();
    }

    @Test
    @DisplayName("U97 不删动过账的收入户：余额非零时宁可留下空科目，也不能让分录指向不存在的账户")
    void rollbackKeepsAccountsThatAlreadyMovedMoney() throws IOException {
        seedSchool(TENANT_WITH_MOVEMENT);
        String seed = statementOf("src/main/resources/db/migration/V97__seed_platform_revenue_account.sql");
        String rollback = statementOf("src/main/resources/db/migration/rollback/U97__seed_platform_revenue_account.sql");
        jdbc.execute(seed);

        jdbc.update("UPDATE ledger_account SET balance_minor = 1 WHERE tenant_id = ? AND kind = 'PLATFORM_REVENUE'",
                TENANT_WITH_MOVEMENT);
        jdbc.execute(rollback);

        assertThat(revenueRows(TENANT_WITH_MOVEMENT)).as("有资金变动的科目不得被回滚删掉").isEqualTo(1);
    }

    @Test
    @DisplayName("V273 为存量学校幂等播种补贴负债池，U273 仅移除空账户")
    void subsidySeedIsReadableIdempotentAndReversible() throws IOException {
        seedSchool(TENANT + 10);
        String seed = statementOf("src/main/resources/db/migration/V273__seed_platform_subsidy_account.sql");
        String rollback = statementOf("src/main/resources/db/migration/rollback/U273__seed_platform_subsidy_account.sql");

        jdbc.execute(seed);
        jdbc.execute(seed);

        assertThat(subsidyRows(TENANT + 10)).as("重跑迁移语句不能重复开户").isEqualTo(1);
        LedgerAccount account = ledger.findPlatformAccount(TENANT + 10, LedgerAccountType.PLATFORM_SUBSIDY,
                        AccountNature.LIABILITY)
                .orElseThrow(() -> new AssertionError("V273 播种的补贴负债池必须能由账本读取"));
        assertThat(account.currency()).isEqualTo("CNY");
        assertThat(account.ownerId()).isNull();
        assertThat(account.frozen()).isFalse();
        assertThat(account.accountId().value())
                .isEqualTo(String.format("00000000-0000-7000-8001-%012x", TENANT + 10));

        jdbc.execute(rollback);
        assertThat(subsidyRows(TENANT + 10)).as("未使用的空补贴池可安全回滚").isZero();
    }

    @Test
    @DisplayName("U273 不移除已有账面余额的补贴账户")
    void subsidyRollbackKeepsAccountsWithBalance() throws IOException {
        long tenant = TENANT + 11;
        seedSchool(tenant);
        jdbc.execute(statementOf("src/main/resources/db/migration/V273__seed_platform_subsidy_account.sql"));
        jdbc.update("UPDATE ledger_account SET balance_minor = 1 WHERE tenant_id = ? AND kind = 'PLATFORM_SUBSIDY'",
                tenant);

        jdbc.execute(statementOf("src/main/resources/db/migration/rollback/U273__seed_platform_subsidy_account.sql"));

        assertThat(subsidyRows(tenant)).as("不得删除承载余额的账务科目").isEqualTo(1);
    }

    @Test
    @DisplayName("播种出的收入户让佣金腿真的可计划：担保持有户 → 平台收入户，借贷金额相等")
    void seededRevenueAccountMakesTheCommissionLegPlannable() throws IOException {
        final long tenant = 9703L;
        seedSchool(tenant);
        jdbc.execute(statementOf("src/main/resources/db/migration/V97__seed_platform_revenue_account.sql"));

        PublicId escrowId = PublicId.random();
        LedgerAccount escrow = ledger.openAccount(new LedgerAccount(escrowId, tenant,
                LedgerAccountType.PLATFORM_ESCROW, AccountNature.LIABILITY, null, "CNY", false, 1L));
        LedgerAccount revenue = ledger.findPlatformAccount(tenant, LedgerAccountType.PLATFORM_REVENUE,
                        AccountNature.REVENUE)
                .orElseThrow(() -> new AssertionError("收入户没播出来，佣金腿会停在 RESOURCE_NOT_FOUND"));

        // 与 SecondhandOrder.secondhandPlatformFeeCommand 同形：单边，payer=担保持有户，payee 由资金侧补
        Money fee = Money.ofCnyMinor(3_140L);
        SettlementCommand command = new SettlementCommand("it-platform-fee-" + tenant,
                SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE, PublicId.random(),
                "secondhand_order", tenant, escrow.accountId(), null, fee, Instant.now(), "t");

        List<LedgerLeg> legs = SettlementLegPlanner.INSTANCE.plan(command, Map.of(escrow.accountId(), escrow),
                PublicId.random(), new SettlementLegPlanner.PlatformAccounts(null, escrow, revenue, null, Map.of()));

        assertThat(legs).as("佣金腿必须恰好两条：担保户出账 + 收入户入账").hasSize(2);
        assertThat(legs).extracting(leg -> leg.accountId() + ":" + leg.direction().name() + ":"
                        + leg.amount().minor())
                .as("少一条就是收入没确认；方向反了就是负债越记越多")
                .containsExactlyInAnyOrder(
                        escrow.accountId() + ":DEBIT:" + fee.minor(),
                        revenue.accountId() + ":CREDIT:" + fee.minor());
    }

    // ------------------------------------------------------------------ 工具

    /** 抠出文件里的全部语句（去掉注释行后按分号切），供多语句迁移逐条执行。 */
    private static String[] statementsOf(String relativePath) throws IOException {
        String raw = Files.readString(Path.of(relativePath), StandardCharsets.UTF_8);
        StringBuilder sql = new StringBuilder();
        for (String line : raw.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            sql.append(line).append('\n');
        }
        // 先 strip 再切分：文件是 CRLF，末尾的 ";\r\n" 会切出一个只含换行的伪语句
        String[] statements = Arrays.stream(sql.toString().strip().split(";"))
                .map(String::strip)
                .filter(statement -> !statement.isEmpty())
                .toArray(String[]::new);
        assertThat(statements).as("迁移文件应至少包含一条语句: %s", relativePath).isNotEmpty();
        return statements;
    }

    /** 只允许单语句文件（V97/U97）：多语句时调用方应改用 {@link #executeAll}。 */
    private static String statementOf(String relativePath) throws IOException {
        String[] statements = statementsOf(relativePath);
        assertThat(statements).as("该文件应正好一条语句: %s", relativePath).hasSize(1);
        assertThat(statements[0]).as("抠出来的必须是 INSERT/DELETE 本身").matches("(?is)^(insert|delete)\\b.*");
        return statements[0];
    }

    /** 逐条执行迁移/回滚文件里的语句（用于验证回滚对真的可执行，而不只是文本配对）。 */
    private static void executeAll(String relativePath) throws IOException {
        for (String statement : statementsOf(relativePath)) {
            jdbc.execute(statement);
        }
    }

    private static void seedSchool(long tenantId) {
        // aggregate_id 是 V9 加的 NOT NULL 且无默认值列（事件流用的 PublicId），必须显式给
        jdbc.update("INSERT INTO school (id, aggregate_id, code, name, status, student_verification_enabled,"
                        + " access_policy_mode, policy_version, created_at, updated_at)"
                        + " VALUES (?, UNHEX(REPLACE(UUID(), '-', '')), ?, ?, 'ACTIVE', 0, 'OFF', 1,"
                        + " UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                tenantId, "SCH-" + tenantId, "播种用例学校" + tenantId);
    }

    private static int revenueRows(long tenantId) {
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_account"
                + " WHERE tenant_id = ? AND kind = 'PLATFORM_REVENUE'", Integer.class, tenantId);
        return rows == null ? 0 : rows;
    }

    private static int subsidyRows(long tenantId) {
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_account"
                + " WHERE tenant_id = ? AND kind = 'PLATFORM_SUBSIDY'", Integer.class, tenantId);
        return rows == null ? 0 : rows;
    }

    @Test
    @DisplayName("V99 元数据对齐：说明不再声称平台账户可无学校；U99/V99 回滚对真能执行")
    void schemaMetadataNoLongerClaimsASchoolLessAccount() throws IOException {
        assertThat(columnComment()).as("列注释必须说明平台科目也挂学校")
                .contains("必须挂学校").doesNotContain("为空，登记为 GLOBAL");
        assertThat(catalogReason()).as("目录说明不得再写无学校归属")
                .contains("按学校").doesNotContain("无学校归属");

        // 门禁只验"有配对的 U 文件"，那只是文本；这里真跑一遍回滚对：U99 改回旧文案、V99 再改回来
        executeAll("src/main/resources/db/migration/rollback/U99__ledger_account_tenant_owned_metadata.sql");
        assertThat(columnComment()).as("U99 只动元数据，可改回旧文案").contains("为空，登记为 GLOBAL");
        assertThat(catalogReason()).contains("无学校归属");
        executeAll("src/main/resources/db/migration/V99__ledger_account_tenant_owned_metadata.sql");
        assertThat(columnComment()).as("V99 可重放").contains("必须挂学校");
    }

    private static String columnComment() {
        return jdbc.queryForObject("SELECT COLUMN_COMMENT FROM information_schema.COLUMNS"
                + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ledger_account'"
                + " AND COLUMN_NAME = 'tenant_id'", String.class);
    }

    private static String catalogReason() {
        return jdbc.queryForObject("SELECT tenant_nullable_reason FROM schema_catalog"
                + " WHERE table_name = 'ledger_account'", String.class);
    }
}
