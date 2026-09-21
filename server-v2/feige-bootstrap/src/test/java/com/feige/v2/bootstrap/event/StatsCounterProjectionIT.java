package com.feige.v2.bootstrap.event;

import static com.feige.v2.bootstrap.event.EventConsumerTestSupport.envelope;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.db.platform.JooqStatsCounterGateway;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.StatsCounterGateway;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * W5/W4 交叉：{@code stats_counter} 增量投影在<b>真 MySQL</b> 上跑通。
 *
 * <p>这个读模型此前只有 MockConnection 的形状断言——形状断言看不见"MySQL 拒收这条语句"。
 * 真库跑起来才发现两处必崩点（台账 §36）：jOOQ 对 MySQL 8.0.19+ 把插入值渲染成
 * {@code AS excluded} 行别名，于是 {@code ON DUPLICATE KEY UPDATE} 里不限定的自引用列
 * 全部变成歧义列（ERROR 1052），而且<b>空表上的第一条 insert 也报</b>——名称解析在语句准备期就完成，
 * 与是否真的撞主键无关。
 *
 * <p>入口取 {@link StatsCounterEventHandler}（stats 队列消费者的真形状），
 * 而不是直接调网关：断的是"事件进来之后计数真的落库"。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("统计计数投影（真库）：首行、累加、反向事实、对账覆盖、租户隔离")
class StatsCounterProjectionIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9905L;
    private static final long OTHER_TENANT = 9906L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private StatsCounterGateway counters;
    private StatsCounterEventHandler handler;

    @BeforeAll
    void migrate() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(dataSource);
        DSLContext dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);
        counters = new JooqStatsCounterGateway(dsl, Clock.fixed(NOW, ZoneOffset.UTC));
        handler = new StatsCounterEventHandler(counters);
    }

    private void consume(long tenantId, PublicId subjectId, String metric, long delta) {
        handler.onCounterIncremented(envelope(EventKind.STATS_COUNTER_INCREMENTED, PublicId.random().value(),
                tenantId, subjectId, Map.of("subjectType", "content", "subjectId", subjectId.value(),
                        "metric", metric, "delta", delta)));
    }

    @Test
    @DisplayName("空表上的第一条增量：建行分支绑定 delta 本身")
    void firstIncrementCreatesTheRow() {
        PublicId content = PublicId.random();

        consume(TENANT, content, "likes", 1L);

        assertThat(counters.value(TENANT, "content", content, "likes")).isEqualTo(1L);
    }

    @Test
    @DisplayName("同键第二次增量走 ODKU 分支：库内累加，不覆盖")
    void repeatIncrementAccumulates() {
        PublicId content = PublicId.random();

        consume(TENANT, content, "views", 3L);
        consume(TENANT, content, "views", 4L);

        assertThat(counters.value(TENANT, "content", content, "views")).isEqualTo(7L);
    }

    @Test
    @DisplayName("反向事实：撤销点赞把计数减回去，同一主键不产生新行")
    void reverseFactSubtractsFromSameRow() {
        PublicId content = PublicId.random();

        consume(TENANT, content, "likes", 1L);
        consume(TENANT, content, "likes", 1L);
        consume(TENANT, content, "likes", -1L);

        assertThat(counters.value(TENANT, "content", content, "likes")).isEqualTo(1L);
    }

    @Test
    @DisplayName("对账重算：覆盖为绝对值且幂等，之后仍能从该值继续累加")
    void recomputeOverwritesAndKeepsAccumulating() {
        PublicId content = PublicId.random();

        consume(TENANT, content, "orders", 5L);
        counters.recompute(TENANT, "content", content, "orders", 42L);
        counters.recompute(TENANT, "content", content, "orders", 42L);

        assertThat(counters.value(TENANT, "content", content, "orders")).isEqualTo(42L);

        consume(TENANT, content, "orders", 1L);
        assertThat(counters.value(TENANT, "content", content, "orders")).as("覆盖之后增量继续叠加")
                .isEqualTo(43L);
    }

    @Test
    @DisplayName("租户隔离：同一 subjectId + metric 在两个租户各自成行")
    void countersAreIsolatedPerTenant() {
        PublicId content = PublicId.random();

        consume(TENANT, content, "likes", 2L);
        consume(OTHER_TENANT, content, "likes", 9L);

        assertThat(counters.value(TENANT, "content", content, "likes")).isEqualTo(2L);
        assertThat(counters.value(OTHER_TENANT, "content", content, "likes")).isEqualTo(9L);
    }
}
