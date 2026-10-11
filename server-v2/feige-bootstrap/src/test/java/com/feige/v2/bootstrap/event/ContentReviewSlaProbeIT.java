package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.feige.v2.infrastructure.db.content.JooqContentReviewSlaProbe;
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
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 人审超时探针在<b>真 MySQL 8.4 + 真 Flyway 迁移</b>下的读数（OBSERVABILITY.md §3.7）。
 *
 * <p>为什么必须是 IT：{@code JooqContentReviewSlaProbeTest} 用的是不校验 schema 的假 DSL，
 * 只比 SQL 片段——把 {@code review_due_at} 写成 {@code due_at}、或把状态列写成 {@code status}
 * （content 表用的是 {@code state}），单测照样全绿，而真进程每 15 秒抛一次 BadSqlGrammar，
 * Gauge 永远停在 0：一条本该在 4 小时后喊人的告警于是永远不会响。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("人审超时探针：真库列名 + 到期谓词真的在过滤")
class ContentReviewSlaProbeIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static JdbcTemplate jdbc;
    private static JooqContentReviewSlaProbe probe;

    @BeforeAll
    static void wire() {
        assertThat(V2TestSchemas.migrate(V2TestSchemas.dataSource(MYSQL)))
                .as("Flyway 必须真的跑过（review_due_at 是 V69 加的）").isPositive();
        jdbc = new JdbcTemplate(V2TestSchemas.pooledDataSource(MYSQL));
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(
                V2TestSchemas.pooledDataSource(MYSQL)));
        jooqConfiguration.set(SQLDialect.MYSQL);
        probe = new JooqContentReviewSlaProbe(DSL.using(jooqConfiguration), TimeProvider.system());
    }

    @BeforeEach
    void ownTheDenominator() {
        // 本类的断言是整表计数：别的用例种过的 content 行会直接把"恰好 N 条"变成"N + 别人那几条"
        jdbc.update("delete from content");
        assertThat(probe.overdueReviewCount()).as("清空后必须读 0，否则下面的分母不成立").isZero();
    }

    @Test
    @DisplayName("只有\"UNDER_REVIEW 且到期时刻已过\"算超时：未到期/到期时刻为空/已出审核态都不算")
    void countsOnlyExpiredUnderReviewRows() {
        insert("UNDER_REVIEW", -60);    // 已超时 1 小时
        insert("UNDER_REVIEW", 3600);   // 还没到点
        insert("PUBLISHED", -60);       // 已出审核态
        insert("UNDER_REVIEW", NO_DUE_AT); // V69 前的存量行：没有承诺时刻

        assertThat(probe.overdueReviewCount())
                .as("四条种子里只有第一条超时")
                .isEqualTo(1L);
        // 谓词真的在过滤，而不是表本来就是空的
        assertThat(jdbc.queryForObject("select count(*) from content", Long.class)).isEqualTo(4L);
    }

    @Test
    @DisplayName("跨租户整表：租户 7301 与 7302 的超时行都进同一条读数")
    void aggregatesAcrossTenants() {
        insert("UNDER_REVIEW", -60, 7301L);
        insert("UNDER_REVIEW", -120, 7302L);

        assertThat(probe.overdueReviewCount()).isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "select count(*) from content where tenant_id = 7301", Long.class)).isEqualTo(1L);
    }

    @Test
    @DisplayName("到期时刻按 UTC 墙钟比较：+08:00 机器上\"3 小时后到点\"不能被算成已超时")
    void dueComparisonIsUtcRegardlessOfJvmZone() {
        // 这一格是真分叉点：若实现改用 JVM 默认时区（本机 +08:00）渲染比较值，比较时刻会整体后挪 8 小时，
        // 这条 3 小时后到点的行就被算成超时——读数从 0 变 1。假 DSL 测不到这一格，因为它比的是
        // 绑定值本身而不是数据库那一侧怎么把 DATETIME 读回来。
        insert("UNDER_REVIEW", 10800);

        assertThat(probe.overdueReviewCount())
                .as("还没到承诺时刻的行不算超时，无论跑测试的机器在哪个时区")
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from content", Long.class)).isEqualTo(1L);
    }

    /** "没有承诺时刻"（V69 之前写入的存量行）用哨兵表达，不用 null 走重载解析。 */
    private static final long NO_DUE_AT = Long.MIN_VALUE;

    /** dueOffsetSeconds 为负 = 已过点；由 MySQL 自己的 UTC 时钟推，避免测试输入被会话时区带偏。 */
    private static void insert(String state, long dueOffsetSeconds) {
        insert(state, dueOffsetSeconds, 7301L);
    }

    private static void insert(String state, long dueOffsetSeconds, long tenantId) {
        String id = UUID.randomUUID().toString().replace("-", "");
        String sql = "insert into content (id,tenant_id,author_id,kind,state,visibility,"
                + "author_verification,policy_version,created_at,updated_at,review_due_at) "
                + "values (unhex(?),?,unhex(?),'POST',?,'PUBLIC','VERIFIED',1, "
                + "UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), "
                + (dueOffsetSeconds == NO_DUE_AT ? "NULL"
                        : "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL ? SECOND)") + ")";
        Object[] args = dueOffsetSeconds == NO_DUE_AT
                ? new Object[] {id, tenantId, id, state}
                : new Object[] {id, tenantId, id, state, dueOffsetSeconds};
        assertThat(jdbc.update(sql, args))
                .as("种子内容必须真的落库，否则断言是空转").isEqualTo(1);
    }
}
