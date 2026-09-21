package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.StatsCounterGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * {@code stats_counter} 读模型的 jOOQ 网关（V6）。
 *
 * <p>表注释即规则："计数由事实表异步对账派生，禁止读改写"。本类没有一条
 * {@code SELECT value} 之后再 {@code UPDATE value=?} 的路径：
 * <ul>
 *   <li>{@link #increment}：单条原子 upsert（建行分支 {@code value = ?}，冲突分支
 *       {@code value = stats_counter.value + ?}），库内自增、应用层读不到中间值，不存在读改写窗口；</li>
 *   <li>{@link #recompute}：单条原子 upsert 覆盖为事实派生的绝对值（幂等，重复重算结果一致）。
 *       与被禁的 {@code onConflictDoNothing} 不同：upsert 显式写出冲突时的写法、不吞任何错误，
 *       列宽/非空违规照抛。</li>
 * </ul>
 * 主键 {@code (tenant_id, subject_id, metric)}；{@code subject_type} 随行登记并在 upsert 时刷新。
 */
public final class JooqStatsCounterGateway implements StatsCounterGateway {

    private static final Table<?> COUNTER = table(name("stats_counter"));
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> SUBJECT_TYPE = field(name("subject_type"), String.class);
    private static final Field<byte[]> SUBJECT_ID = field(name("subject_id"), byte[].class);
    private static final Field<String> METRIC = field(name("metric"), String.class);
    private static final Field<Long> VALUE = field(name("value"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    /**
     * {@code ON DUPLICATE KEY UPDATE} 分支里的"当前行"值，必须带表名限定：jOOQ 对 MySQL 8.0.19+
     * 把插入值渲染成行别名（{@code values (...) AS excluded}），不限定的 {@code value} 在
     * {@code stats_counter.value} 与 {@code excluded.value} 之间歧义，MySQL 在名称解析阶段就报
     * {@code ERROR 1052 Column 'value' in field list is ambiguous}——空表上的第一条 insert 也过不去。
     */
    private static final Field<Long> VALUE_OF_ROW = field(name("stats_counter", "value"), Long.class);

    private static final Field<?>[] COLUMNS = {TENANT_ID, SUBJECT_TYPE, SUBJECT_ID, METRIC, VALUE, UPDATED_AT};

    private final DSLContext dsl;
    private final Clock clock;

    public JooqStatsCounterGateway(DSLContext dsl, Clock clock) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void increment(long tenantId, String subjectType, PublicId subjectId, String metric, long delta) {
        upsert(tenantId, subjectType, subjectId, metric,
                // 建行分支：无中生有就是 0 + delta，绑定 delta 本身
                DSL.val(delta),
                // 冲突分支：原子增量，在库里对旧值做加法，不经过应用层
                VALUE_OF_ROW.add(delta));
    }

    @Override
    public void recompute(long tenantId, String subjectType, PublicId subjectId, String metric, long value) {
        // 绝对值覆盖：聚合修正的唯一入口，幂等；两个分支写法一致
        Field<Long> absolute = DSL.val(value);
        upsert(tenantId, subjectType, subjectId, metric, absolute, absolute);
    }

    private void upsert(long tenantId, String subjectType, PublicId subjectId, String metric,
                        Field<Long> initialValue, Field<Long> currentValue) {
        Objects.requireNonNull(subjectType, "subjectType");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(metric, "metric");
        dsl.insertInto(COUNTER)
                .set(TENANT_ID, tenantId)
                .set(SUBJECT_TYPE, subjectType)
                .set(SUBJECT_ID, bytes(subjectId))
                .set(METRIC, metric)
                .set(VALUE, initialValue)
                .set(UPDATED_AT, utc(clock.instant()))
                .onDuplicateKeyUpdate()
                .set(SUBJECT_TYPE, subjectType)
                .set(VALUE, currentValue)
                .set(UPDATED_AT, utc(clock.instant()))
                .execute();
    }

    @Override
    public long value(long tenantId, String subjectType, PublicId subjectId, String metric) {
        Record row = dsl.select(VALUE)
                .from(COUNTER)
                .where(predicate(tenantId, subjectType, subjectId, metric))
                .limit(1)
                .fetchOne();
        return row == null ? 0L : row.get(VALUE);
    }

    @Override
    public Map<PublicId, Long> values(long tenantId, String subjectType, Collection<PublicId> subjectIds,
                                      String metric) {
        Map<PublicId, Long> result = new LinkedHashMap<>();
        if (subjectIds == null || subjectIds.isEmpty()) {
            return result;
        }
        dsl.select(SUBJECT_ID, VALUE)
                .from(COUNTER)
                .where(TENANT_ID.eq(tenantId))
                .and(SUBJECT_TYPE.eq(subjectType))
                .and(METRIC.eq(metric))
                .and(SUBJECT_ID.in(subjectIds.stream().map(PlatformValues::bytes).toList()))
                .fetch()
                .forEach(row -> result.put(id(row.get(SUBJECT_ID)), row.get(VALUE)));
        // 缺行 = 尚无计数事实 = 0，与 value() 的缺省语义一致
        for (PublicId subjectId : subjectIds) {
            result.putIfAbsent(subjectId, 0L);
        }
        return result;
    }

    @Override
    public List<CounterRow> scan(long tenantId, String subjectType, PublicId cursor, int limit) {
        // 端口签名带 tenantId：扫描同样按租户收窄（跨租户聚合另有 CrossTenantReadGateway 承担，
        // 本类不提供去掉租户条件的路径，见适配器组移交清单的端口注释分歧项）
        Condition condition = TENANT_ID.eq(tenantId)
                .and(SUBJECT_TYPE.eq(subjectType))
                .and(cursor == null ? DSL.trueCondition() : SUBJECT_ID.greaterThan(bytes(cursor)));
        return dsl.select(COLUMNS)
                .from(COUNTER)
                .where(condition)
                .orderBy(SUBJECT_ID)
                .limit(limit)
                .fetch(this::mapRow);
    }

    private Condition predicate(long tenantId, String subjectType, PublicId subjectId, String metric) {
        return TENANT_ID.eq(tenantId)
                .and(SUBJECT_TYPE.eq(subjectType))
                .and(SUBJECT_ID.eq(bytes(subjectId)))
                .and(METRIC.eq(metric));
    }

    private CounterRow mapRow(Record row) {
        return new CounterRow(row.get(TENANT_ID),
                row.get(SUBJECT_TYPE),
                id(row.get(SUBJECT_ID)),
                row.get(METRIC),
                row.get(VALUE));
    }
}
