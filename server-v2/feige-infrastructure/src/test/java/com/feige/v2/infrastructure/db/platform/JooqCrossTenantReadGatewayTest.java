package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.feige.v2.platform.port.CrossTenantReadGateway.CrossMetric;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqCrossTenantReadGateway} 的断言：空白名单 = 不返回任何数据（绝不回退成全量）、
 * 学校集合是显式 IN 条件、本网关对视图只读。
 */
class JooqCrossTenantReadGatewayTest {

    private static final Field<java.time.LocalDate> METRIC_DATE =
            field(name("metric_date"), java.time.LocalDate.class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> METRIC = field(name("metric"), String.class);
    private static final Field<BigDecimal> VALUE = field(name("value"), BigDecimal.class);

    private RecordingDatabase db;
    private JooqCrossTenantReadGateway gateway;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        gateway = new JooqCrossTenantReadGateway(db.dsl());
    }

    @Test
    @DisplayName("metrics：空学校集合 = 空结果且不发 SQL（绝不回退成不过滤）")
    void emptyTenantListReturnsNothing() {
        List<CrossMetric> metrics = gateway.metrics(LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 9, 19), List.of(), "dau");

        assertThat(metrics).isEmpty();
        assertThat(db.executed()).isEmpty();
    }

    @Test
    @DisplayName("metrics：日期窗口 + 显式学校 IN + 指标等值，学校是返回列")
    void metricsWithExplicitSchools() {
        db.enqueueRows(new Field<?>[] {METRIC_DATE, TENANT_ID, METRIC, VALUE},
                new Object[] {LocalDate.of(2026, 9, 18), 1L, "dau", new BigDecimal("1203.0000")});

        List<CrossMetric> metrics = gateway.metrics(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 19),
                List.of(1L, 2L), "dau");

        assertThat(db.wherePart()).contains("`metric_date`").contains("`tenant_id` in")
                .contains("`metric` = ?");
        assertThat(metrics).hasSize(1);
        assertThat(metrics.get(0).tenantId()).isEqualTo(1L);
        assertThat(metrics.get(0).value()).isEqualByComparingTo(new BigDecimal("1203.0000"));
    }

    @Test
    @DisplayName("availableMetrics：字典来自常量登记表而不是视图 distinct——空视图时下拉也有值，且不发 SQL")
    void availableMetricsDictionary() {
        assertThat(gateway.availableMetrics())
                .containsExactlyInAnyOrder("content_created", "comment_created", "errand_order_created",
                        "secondhand_order_created");
        assertThat(db.executed()).as("字典不得依赖视图里已有行（新库/空视图时也要能列出指标）").isEmpty();
    }
}
