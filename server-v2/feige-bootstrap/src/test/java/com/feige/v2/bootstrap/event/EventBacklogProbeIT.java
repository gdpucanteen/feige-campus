package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.feige.v2.infrastructure.db.platform.JooqEventBacklogProbe;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
 * 事件积压探针在真 MySQL 8.4 + 真驱动下的读数（OBSERVABILITY.md §3 的四条聚合）。
 *
 * <p>为什么必须是 IT：{@link JooqEventBacklogProbe} 的既有单测用的是不校验 schema 的假
 * DSL，只比 SQL 片段——四组聚合里有两组把 outbox 的状态列/时间列写成了
 * {@code state}/{@code create_time}（真列名 {@code status}/{@code created_at}），
 * 单测照样全绿，而真进程每 15 秒抛 BadSqlGrammar、Gauge 永远停在 0。
 * 这里让四条聚合各跑一次真库：列名再错就是异常，不再是一个安静的 0。
 *
 * <p>{@code created_at} 用 MySQL 自己的 {@code UTC_TIMESTAMP(6) - n SECOND} 写入，
 * 测试输入因此与 JVM/会话时区无关——被检的正是探针把 UTC 墙钟换算回 Instant 那一步。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("事件积压探针：真库列名 + 最老年龄 + 按类型分组")
class EventBacklogProbeIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static JooqEventBacklogProbe probe;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource flywaySource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(flywaySource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(V2TestSchemas.pooledDataSource(MYSQL));
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(
                V2TestSchemas.pooledDataSource(MYSQL)));
        jooqConfiguration.set(SQLDialect.MYSQL);
        probe = new JooqEventBacklogProbe(DSL.using(jooqConfiguration), TimeProvider.system());
    }

    @BeforeEach
    void emptyBus() {
        jdbc.update("delete from outbox_event");
        // durable_job 的读数按 (job_type,state) 分组，本类的断言要独占分母：
        // 别的用例若先种过任务，这里不清就会把"恰好 5 条"变成"5 + 别人那几条"。
        jdbc.update("delete from durable_job");
    }

    @Test
    @DisplayName("outbox 积压按事件类型统计，数全部未投递状态（PENDING/PUBLISHING/FAILED）；年龄取最老一条而非任意一条")
    void readsRealOutboxColumns() {
        // PK 顺序 = 最新 → 中间 → 最老：任何"取第一行"的实现都会把 3600s 误报成 60s
        insert("00000000000000000000000000000001", "w7.backlog.newest", "PENDING", 60);
        insert("00000000000000000000000000000002", "w7.backlog.newest", "PUBLISHING", 600);
        insert("00000000000000000000000000000003", "w7.backlog.oldest", "PENDING", 3600);
        insert("00000000000000000000000000000004", "w7.backlog.done", "PUBLISHED", 7200);

        Map<String, Long> pending = probe.outboxPendingByEventType();
        assertThat(pending).containsExactlyInAnyOrderEntriesOf(Map.of(
                "w7.backlog.newest", 2L, "w7.backlog.oldest", 1L));

        long oldest = probe.outboxOldestPendingSeconds();
        assertThat(oldest).as("最老未投递事件应当是那条 3600 秒前的，且按秒计不得漂移").isBetween(3600L, 3660L);
    }

    @Test
    @DisplayName("没有积压时年龄读 0，而不是 null 或异常")
    void zeroWhenNothingPending() {
        assertThat(probe.outboxPendingByEventType()).isEmpty();
        assertThat(probe.outboxOldestPendingSeconds()).isZero();
    }

    @Test
    @DisplayName("单条积压也必须报出自己的年龄")
    void singlePendingRowReportsItsOwnAge() {
        insert("000000000000000000000000000000aa", "w7.backlog.lonely", "PENDING", 3600);

        // 注意：这一条在修复前的形状下也能过（本容器的连接时区恰好把 +8h 抵掉），
        // 钉住那个错位的是下一条 ageUnderProductionJdbcUrlShape。
        assertThat(probe.outboxOldestPendingSeconds())
                .as("库里就一条一小时前的 PENDING，读数不能是 0")
                .isBetween(3600L, 3660L);
    }

    /**
     * 生产口径的 JDBC URL（application.yml 带 {@code serverTimezone=UTC}）下再读一次。
     *
     * <p>这一条不是重复劳动：Testcontainers 默认 URL 不带该参数，连接时区就等于 JVM 时区，
     * 派生表列的 +8h 错位在那个环境里恰好互相抵消——修复前的形状在这里能过、在生产配置里
     * 读出 0（本机 2026-09-21 用真 jOOQ + 真驱动实测：值成了 {@code 2026-09-21T07:53:12}，
     * 年龄 -26293 秒，被"不输出负年龄"的守卫静默吞成 0）。不带这个参数的 IT 是一把假尺子。
     */
    @Test
    @DisplayName("生产 URL（serverTimezone=UTC）下的年龄读数不能被时区挪掉")
    void ageUnderProductionJdbcUrlShape() {
        DriverManagerDataSource prodUrlSource = new DriverManagerDataSource();
        prodUrlSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        // 容器给的 URL 未必带查询串，拼参数前先看有没有 "?"（拼错的话库名会连着参数一起被吃掉）
        prodUrlSource.setUrl(MYSQL.getJdbcUrl() + (MYSQL.getJdbcUrl().contains("?") ? "&" : "?") + "serverTimezone=UTC");
        prodUrlSource.setUsername(MYSQL.getUsername());
        prodUrlSource.setPassword(MYSQL.getPassword());
        org.jooq.impl.DefaultConfiguration prodJooq = new org.jooq.impl.DefaultConfiguration();
        prodJooq.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(prodUrlSource));
        prodJooq.set(SQLDialect.MYSQL);
        JooqEventBacklogProbe prodShapedProbe = new JooqEventBacklogProbe(
                DSL.using(prodJooq), TimeProvider.system());

        insert("000000000000000000000000000000bb", "w7.backlog.produrl", "PENDING", 3600);

        assertThat(prodShapedProbe.outboxOldestPendingSeconds())
                .as("serverTimezone=UTC 下一条一小时前的积压应当读约 3600 秒，不是 0")
                .isBetween(3600L, 3660L);
        assertThat(prodShapedProbe.outboxPendingByEventType()).containsEntry("w7.backlog.produrl", 1L);
    }

    @Test
    @DisplayName("inbox / 死信 / durable_job 三组聚合在真 schema 上可执行（列名写错即抛）")
    void otherAggregationsExecuteAgainstRealSchema() {
        assertThat(probe.inboxUnprocessed()).isZero();
        assertThat(probe.deadLetterOpenByEventType()).isEmpty();
        assertThat(probe.durableJobsByTypeAndState()).isEmpty();
    }

    /**
     * 只要一条事件还会被 worker 再抢一次，它就必须出现在两条 RPO 指标上。
     *
     * <p>{@code FAILED} 正是这种状态：{@code OutboxState#terminal()} 不认它是终态，而
     * {@code OutboxRepositoryJooq#claimDue} 的谓词是 {@code status in (PENDING, FAILED)}
     * 且 {@code next_retry_at} 已到期。修复前探针只数 PENDING/PUBLISHING，这里种的 30 分钟前的
     * FAILED 于是完全隐形——计数里没有它，最老年龄读到那条 60 秒的 PENDING，
     * {@code V2OutboxOldestAgeExceedsRPO}（&gt;300s）在这种真实积压上根本不会响。
     */
    @Test
    @DisplayName("已到退避时间、等着被重新抢占的 FAILED 行仍算未投递")
    void retryableFailedRowIsStillUndelivered() {
        insert("000000000000000000000000000000c1", "w7.state.pending", "PENDING", 60);
        insertWithRetryAt("000000000000000000000000000000c2", "w7.state.failed", "FAILED", 1800, -60);
        insert("000000000000000000000000000000c3", "w7.state.published", "PUBLISHED", 7200);
        insert("000000000000000000000000000000c4", "w7.state.dead", "DEAD", 7200);

        assertThat(probe.outboxPendingByEventType())
                .as("终态（PUBLISHED/DEAD）不算积压，未投递的三种状态都算")
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "w7.state.pending", 1L, "w7.state.failed", 1L));
        assertThat(probe.outboxOldestPendingSeconds())
                .as("最老的未投递事件是那条 30 分钟前的 FAILED，不是 60 秒前的 PENDING")
                .isBetween(1800L, 1860L);
    }

    /**
     * {@code durable_job} 按 V5 的保留口径要留 400 天，SUCCEEDED 行只增不减。
     * 没有状态谓词时这条聚合每 15 秒把全部历史 GROUP BY 一遍，报出来的还是"累计开过多少任务"，
     * 而 OBSERVABILITY §3 写的口径是"未收敛状态分布"。
     */
    @Test
    @DisplayName("durable_job 读数只含未收敛状态：SUCCEEDED 是历史，不是待办")
    void durableJobReadsExcludeSucceededHistory() {
        for (String state : List.of("READY", "RUNNING", "RETRY", "BLOCKED", "FAILED", "SUCCEEDED")) {
            insertJob("w7.job.a", "bk-" + state, state);
        }
        insertJob("w7.job.b", "bk-only-done", "SUCCEEDED");

        Map<String, Long> open = probe.durableJobsByTypeAndState();
        assertThat(open).containsOnlyKeys("w7.job.a:READY", "w7.job.a:RUNNING", "w7.job.a:RETRY",
                "w7.job.a:BLOCKED", "w7.job.a:FAILED");
        assertThat(open.values()).containsOnly(1L);
        // 谓词真的在过滤，而不是表本来就是空的
        assertThat(jdbc.queryForObject("select count(*) from durable_job", Long.class)).isEqualTo(7L);
    }

    /** ageSeconds 取自 MySQL 自己的 UTC 时钟，避免驱动时区把测试输入也一起带偏。 */
    private static void insert(String idHex, String eventType, String status, long ageSeconds) {
        insertWithRetryAt(idHex, eventType, status, ageSeconds, 3600);
    }

    /** retryOffsetSeconds 为负 = 退避已到期（claimDue 现在就抢得到），为正 = 还在退避。 */
    private static void insertWithRetryAt(String idHex, String eventType, String status,
                                          long ageSeconds, long retryOffsetSeconds) {
        String uuid = UUID.randomUUID().toString();
        jdbc.update("insert into outbox_event (id,event_id,event_type,event_version,aggregate_type,"
                        + "aggregate_id,tenant_id,producer,queue_name,priority,payload_ciphertext,"
                        + "payload_hash,status,attempts,next_retry_at,created_at,version) values "
                        + "(unhex(?),?,?,?,?,?,?,?,?,'NORMAL',0x00,repeat('0',64),?,?, "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL ? SECOND), "
                        + "DATE_SUB(UTC_TIMESTAMP(6), INTERVAL ? SECOND),1)",
                idHex, uuid, eventType, 1, "W7Backlog", uuid, 7301L, "w7-it", "feige.w7.backlog.queue",
                status, 0, retryOffsetSeconds, ageSeconds);
    }

    private static void insertJob(String jobType, String businessKey, String state) {
        int updated = jdbc.update("insert into durable_job (id,job_type,business_key,state,run_after,"
                        + "created_at,updated_at,version) values (unhex(?),?,?,?, "
                        + "UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 1)",
                UUID.randomUUID().toString().replace("-", ""), jobType, businessKey, state);
        assertThat(updated).as("种子任务必须真的落库，否则下面的断言是空转").isEqualTo(1);
    }
}
