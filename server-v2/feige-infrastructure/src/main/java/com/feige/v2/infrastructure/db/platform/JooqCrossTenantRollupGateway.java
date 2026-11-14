package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.CrossTenantMetricCatalog;
import com.feige.v2.platform.port.CrossTenantRollupGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code cross_tenant_analytics_view} 的派生写侧（V6，CROSS_TENANT_READ_MODEL）。
 *
 * <p>V2 审查 W2-P-P1-001 的缺陷形状：视图建了、读端口通了、管理端服务也实现了，
 * 但全仓没有任何写入方，报表永远读到空表。这里补上唯一写入方。
 *
 * <p>三条硬约束：
 * <ul>
 *   <li><b>幂等重算</b>：先删窗口内、授权学校内的旧行，再按事实表重写；同一窗口重复
 *       执行结果一致（增量累加会把"源数据被删/改"永久固化）；</li>
 *   <li><b>白名单先行</b>：空 tenantIds 直接不写，绝不做"全量重算"；</li>
 *   <li><b>只数不金额</b>：指标只登记按天按校可数的行为计数，金额口径归财务，
 *       不在本模型里定义。</li>
 * </ul>
 */
public final class JooqCrossTenantRollupGateway implements CrossTenantRollupGateway {

    private static final Table<?> CROSS_VIEW = table(name("cross_tenant_analytics_view"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<LocalDate> METRIC_DATE = field(name("metric_date"), LocalDate.class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> METRIC = field(name("metric"), String.class);
    private static final Field<BigDecimal> VALUE = field(name("value"), BigDecimal.class);
    private static final Field<LocalDateTime> REFRESHED_AT = field(name("refreshed_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqCrossTenantRollupGateway(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public List<String> metrics() {
        return CrossTenantMetricCatalog.METRICS;
    }

    @Override
    public int rebuild(LocalDate from, LocalDate to, List<Long> tenantIds) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (tenantIds == null || tenantIds.isEmpty()) {
            return 0;
        }
        List<Long> tenants = List.copyOf(tenantIds);
        LocalDateTime refreshedAt = LocalDateTime.ofInstant(time.now(), ZoneOffset.UTC);

        return dsl.transactionResult(configuration -> {
            DSLContext tx = configuration.dsl();
            // 先清空窗口内的授权学校旧行：派生是"重算"不是"累加"
            tx.deleteFrom(CROSS_VIEW)
                    .where(METRIC_DATE.between(from, to))
                    .and(TENANT_ID.in(tenants))
                    .execute();
            int written = 0;
            for (MetricSpec spec : SPECS) {
                List<Cell> rows = aggregate(tx, spec, from, to, tenants);
                if (rows.isEmpty()) {
                    continue;
                }
                var insert = tx.insertInto(CROSS_VIEW, ID, METRIC_DATE, TENANT_ID, METRIC, VALUE, REFRESHED_AT);
                for (Cell row : rows) {
                    // 每次 .values(...) 都接回 insert：jOOQ 的实现是"往同一个语句追加一行"，但把返回值
                    // 丢掉等于赌实现细节——一旦哪天变成返回新实例，这段就会静默只写第一行（SpotBugs
                    // RV_RETURN_VALUE_IGNORED 报的正是这个形状）。
                    insert = insert.values(UuidBytes.toBytes(PublicId.random().uuid()), row.date(), row.tenantId(),
                            spec.metric(), row.value(), refreshedAt);
                }
                written += insert.execute();
            }
            return written;
        });
    }

    /** 按天按校聚合一张事实表。 */
    private List<Cell> aggregate(DSLContext tx, MetricSpec spec, LocalDate from, LocalDate to,
                                 List<Long> tenants) {
        Field<LocalDate> day = field("DATE({0})", LocalDate.class, field(name(spec.table(), "created_at")));
        Field<Long> tenant = field(name(spec.table(), "tenant_id"), Long.class);
        Condition where = field(name(spec.table(), "created_at")).ge(from.atStartOfDay())
                .and(field(name(spec.table(), "created_at")).lt(to.plusDays(1).atStartOfDay()))
                .and(tenant.in(tenants));
        if (spec.excludeSoftDeleted()) {
            where = where.and(field(name(spec.table(), "deleted_at")).isNull());
        }
        // 必须真的 GROUP BY：只有 count(*) 没有分组时 MySQL 8 的 only_full_group_by 会直接拒绝，
        // 而放开 sql_mode 的实例会返回"一行、值=全表总数"的错口径——两种都不能出现在派生里。
        return tx.select(day.as("metric_date"), tenant.as("tenant_id"), count().as("value"))
                .from(table(name(spec.table())))
                .where(where)
                .groupBy(day, tenant)
                .fetch(row -> new Cell(
                        row.get("metric_date", LocalDate.class),
                        row.get("tenant_id", Long.class),
                        BigDecimal.valueOf(row.get("value", Long.class))));
    }

    private record Cell(LocalDate date, long tenantId, BigDecimal value) {
    }

    private record MetricSpec(String metric, String table, boolean excludeSoftDeleted) {
    }

    private static final List<MetricSpec> SPECS = List.of(
            new MetricSpec(CrossTenantMetricCatalog.CONTENT_CREATED, "content", true),
            new MetricSpec(CrossTenantMetricCatalog.COMMENT_CREATED, "content_comment", true),
            new MetricSpec(CrossTenantMetricCatalog.ERRAND_ORDER_CREATED, "errand_order", false),
            new MetricSpec(CrossTenantMetricCatalog.SECONDHAND_ORDER_CREATED, "secondhand_order", false));

    /** 供装配层/诊断：当前登记的指标清单。 */
    public List<String> registeredMetrics() {
        return new ArrayList<>(CrossTenantMetricCatalog.METRICS);
    }
}
