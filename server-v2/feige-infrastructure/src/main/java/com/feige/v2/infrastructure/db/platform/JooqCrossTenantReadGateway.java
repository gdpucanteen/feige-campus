package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import com.feige.v2.platform.port.CrossTenantReadGateway;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code cross_tenant_analytics_view} 的只读 jOOQ 网关（V6，CROSS_TENANT_READ_MODEL）。
 *
 * <p>主执行文档 附录A §7：跨校聚合只能通过本端口，不得通过"给普通业务表去掉 tenant_id 条件"
 * 实现。落点：
 * <ul>
 *   <li><b>空学校集合 = 不返回任何数据</b>（而不是返回全部）：防御"忘记传白名单就拿到全量"；
 *       非空时 {@code tenant_id IN (显式授权集合)}，学校列是返回列而非隐式条件；</li>
 *   <li><b>指标字典</b>：{@link #availableMetrics()} 只回视图里实际登记过的指标，
 *       管理端下拉与校验共用这一份；</li>
 *   <li>本类是只读适配：视图行由对账任务派生（{@code refreshed_at}），这里没有任何写入。</li>
 * </ul>
 */
public final class JooqCrossTenantReadGateway implements CrossTenantReadGateway {

    private static final Table<?> CROSS_VIEW = table(name("cross_tenant_analytics_view"));
    private static final Field<LocalDate> METRIC_DATE = field(name("metric_date"), LocalDate.class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> METRIC = field(name("metric"), String.class);
    private static final Field<BigDecimal> VALUE = field(name("value"), BigDecimal.class);

    private final DSLContext dsl;

    public JooqCrossTenantReadGateway(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<CrossMetric> metrics(LocalDate from, LocalDate to, List<Long> tenantIds, String metric) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(metric, "metric");
        if (tenantIds == null || tenantIds.isEmpty()) {
            // 空白名单 = 显式拒绝全部，绝不是"不过滤"
            return List.of();
        }
        return dsl.select(METRIC_DATE, TENANT_ID, METRIC, VALUE)
                .from(CROSS_VIEW)
                .where(METRIC_DATE.ge(from))
                .and(METRIC_DATE.le(to))
                .and(TENANT_ID.in(tenantIds))
                .and(METRIC.eq(metric))
                .orderBy(METRIC_DATE, TENANT_ID)
                .limit(10_000)
                .fetch(this::map);
    }

    @Override
    public List<String> availableMetrics() {
        // 字典先于数据存在：新库/空视图时也必须能列出指标，否则"没数据→没指标→校验失败"
        // 会把派生的第一条数据永远挡在门外。视图里的 distinct 只用于诊断，不作为权威。
        return com.feige.v2.platform.operation.CrossTenantMetricCatalog.METRICS;
    }

    private CrossMetric map(Record row) {
        return new CrossMetric(
                Objects.requireNonNull(row.get(METRIC_DATE), "metric_date"),
                Objects.requireNonNull(row.get(TENANT_ID), "tenant_id"),
                Objects.requireNonNull(row.get(METRIC), "metric"),
                Objects.requireNonNull(row.get(VALUE), "value"));
    }
}
