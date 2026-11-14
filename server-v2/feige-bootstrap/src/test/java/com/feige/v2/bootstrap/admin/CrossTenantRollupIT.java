package com.feige.v2.bootstrap.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jooq.DSLContext;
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

import com.feige.v2.infrastructure.db.platform.JooqCrossTenantReadGateway;
import com.feige.v2.infrastructure.db.platform.JooqCrossTenantRollupGateway;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.CrossTenantMetricCatalog;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * 跨校读模型派生（{@code W2-P-P1-001}）在真实 MySQL 上的验证。
 *
 * <p>内存替身照不见的三件事：
 * <ol>
 *   <li><b>派生 SQL 真能在这套 schema 上跑通</b>：{@code DATE(created_at)} 分组、{@code tenant_id IN}、
 *       软删列名写错时 MySQL 直接报错或给出另一批行；</li>
 *   <li><b>幂等</b>：重算先删窗口内旧行再写，重复触发不得把计数翻倍；</li>
 *   <li><b>作用域</b>：重算只动传入学校的行，别的学校既有派生行必须原样保留
 *       （"空名单=全量"是这类任务最容易犯的越权）。</li>
 * </ol>
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("跨校读模型派生（真库）：按天按校计数 / 软删排除 / 幂等 / 作用域")
class CrossTenantRollupIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL_A = 7401L;
    private static final long SCHOOL_B = 7402L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    private static final LocalDate DAY1 = LocalDate.of(2026, 3, 1);
    private static final LocalDate DAY2 = LocalDate.of(2026, 3, 2);

    private static JdbcTemplate jdbc;
    private static JooqCrossTenantRollupGateway rollup;
    private static JooqCrossTenantReadGateway read;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 V6 读模型表）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        DSLContext dsl = DSL.using(dataSource, SQLDialect.MYSQL);
        rollup = new JooqCrossTenantRollupGateway(dsl, TimeProvider.fixed(T0));
        read = new JooqCrossTenantReadGateway(dsl);
    }

    @Test
    @DisplayName("派生：同日同校两条只算一条（另一条软删）、他校异日各自成行；重复重算不翻倍")
    void rebuildCountsPerDayPerSchoolAndIsIdempotent() {
        insertContent(SCHOOL_A, "2026-03-01 09:00:00", null);
        insertContent(SCHOOL_A, "2026-03-01 10:00:00", "2026-03-01 11:00:00"); // 软删
        insertContent(SCHOOL_B, "2026-03-02 09:00:00", null);

        int written = rollup.rebuild(DAY1, DAY2, List.of(SCHOOL_A, SCHOOL_B));
        assertThat(written).as("两校两天只产出一行/校/天，软删那条不计").isEqualTo(2);

        assertThat(rollup.rebuild(DAY1, DAY2, List.of(SCHOOL_A, SCHOOL_B)))
                .as("幂等：重算先删后写，不得累加成 4").isEqualTo(2);

        assertThat(read.metrics(DAY1, DAY2, List.of(SCHOOL_A, SCHOOL_B), CrossTenantMetricCatalog.CONTENT_CREATED))
                .extracting(row -> row.tenantId() + "@" + row.metricDate() + "=" + row.value().stripTrailingZeros())
                .containsExactlyInAnyOrder(SCHOOL_A + "@" + DAY1 + "=1", SCHOOL_B + "@" + DAY2 + "=1");
    }

    @Test
    @DisplayName("作用域：只重算 A 校时 B 校既有派生行必须原样保留（空名单不重算全量）")
    void rebuildOnlyTouchesRequestedSchools() {
        insertContent(SCHOOL_A, "2026-03-01 12:00:00", null);
        rollup.rebuild(DAY1, DAY2, List.of(SCHOOL_A, SCHOOL_B));

        rollup.rebuild(DAY1, DAY2, List.of(SCHOOL_A));

        assertThat(read.metrics(DAY1, DAY2, List.of(SCHOOL_B), CrossTenantMetricCatalog.CONTENT_CREATED))
                .as("B 校的行不能被 A 校这次重算带走").hasSize(1);
        assertThat(rollup.rebuild(DAY1, DAY2, List.of())).as("空名单=不重算，绝不回退成全量").isZero();
    }

    @Test
    @DisplayName("指标字典：来自常量登记表，空视图时仍有值（否则第一条派生数据永远过不了校验）")
    void metricDictionaryIsIndependentOfRows() {
        jdbc.update("DELETE FROM cross_tenant_analytics_view");
        assertThat(read.availableMetrics()).containsExactlyInAnyOrderElementsOf(CrossTenantMetricCatalog.METRICS);
    }

    // ------------------------------------------------------------------ helpers

    private static void insertContent(long tenantId, String createdAt, String deletedAt) {
        jdbc.update("INSERT INTO content (id, tenant_id, author_id, kind, state, revision, visibility,"
                        + " anonymous, author_verification, policy_version, reply_policy, pinned, collapsed,"
                        + " version, created_at, updated_at, deleted_at)"
                        + " VALUES (?, ?, ?, 'POST', 'PUBLISHED', 1, 'PUBLIC', 0, 'NONE', 1, 'OPEN', 0, 0, 1, ?, ?, ?)",
                uuidBytes(), tenantId, uuidBytes(), createdAt, createdAt, deletedAt);
    }

    private static byte[] uuidBytes() {
        UUID uuid = UUID.randomUUID();
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }
}
