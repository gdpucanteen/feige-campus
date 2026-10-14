package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.min;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.port.CommerceAnomalyProbe;
import com.feige.v2.kernel.time.TimeProvider;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@link CommerceAnomalyProbe} 的 jOOQ 实现（Gauge 轮询频率 15s 级，四条语句都很轻）。
 *
 * <p>状态字面量向 {@link com.feige.v2.commerce.port.TimeoutFailureLedger.State} 与
 * {@link ErrandOrderState} 要，本类不另拼字符串：这两个词表同时是写入侧的口径，
 * 抄本分叉时指标照常有数据、只是永远数不到写入侧那一行。
 *
 * <p>四条读数都是**整表**口径（无租户谓词），见端口注释。
 */
public final class JooqCommerceAnomalyProbe implements CommerceAnomalyProbe {

    private static final Table<?> FAILURES = table(name("commerce_timeout_failure"));
    private static final Table<?> ERRAND_ORDERS = table(name("errand_order"));
    private static final Table<?> RECEIPT_CODES = table(name("errand_receipt_code"));

    private static final Field<String> TIMEOUT_KIND =
            field(name("commerce_timeout_failure", "timeout_kind"), String.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("commerce_timeout_failure", "aggregate_type"), String.class);
    private static final Field<String> STATE = field(name("commerce_timeout_failure", "state"), String.class);
    private static final Field<LocalDateTime> FIRST_FAILED_AT =
            field(name("commerce_timeout_failure", "first_failed_at"), LocalDateTime.class);

    private static final Field<String> ORDER_STATE = field(name("errand_order", "order_state"), String.class);
    private static final Field<LocalDateTime> LOCKED_UNTIL =
            field(name("errand_receipt_code", "locked_until"), LocalDateTime.class);

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqCommerceAnomalyProbe(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Map<BacklogKey, Long> timeoutFailureBacklog() {
        // GROUP BY 而不是全表取回：失败账是高水位表（每个卡住的单据一行），
        // 15s 一次的读数不该把整表拉进堆里；聚合后一行对应指标上的一个序列。
        Map<BacklogKey, Long> backlog = new LinkedHashMap<>();
        for (Record row : dsl.select(TIMEOUT_KIND, AGGREGATE_TYPE, STATE, count())
                .from(FAILURES)
                .groupBy(TIMEOUT_KIND, AGGREGATE_TYPE, STATE)
                .fetch()) {
            BacklogKey key = new BacklogKey(row.get(TIMEOUT_KIND), row.get(AGGREGATE_TYPE), row.get(STATE));
            Integer counted = row.get(count());
            backlog.put(key, counted == null ? 0L : counted.longValue());
        }
        return backlog;
    }

    @Override
    public long oldestTimeoutFailureSeconds() {
        LocalDateTime oldest = dsl.select(min(FIRST_FAILED_AT)).from(FAILURES).fetchOne(min(FIRST_FAILED_AT));
        if (oldest == null) {
            return 0L;
        }
        // 库列是 UTC 的 DATETIME(6)（写入侧统一走 CommerceValues.utc），这里按 UTC 还原成 Instant 再相减。
        Duration age = Duration.between(oldest.toInstant(java.time.ZoneOffset.UTC), time.now());
        // 时钟回拨/副本间漂移可能算出负数：负年龄在同一档告警上等价于 0，直接夹到 0，
        // 免得出现一个"最老失败 -3 秒"这种没人知道该怎么读的读数。
        return Math.max(0L, age.getSeconds());
    }

    @Override
    public long disputedErrandOrderCount() {
        return countErrandOrders(ErrandOrderState.DISPUTED.name(),
                ErrandOrderState.POST_COMPLETION_DISPUTE.name());
    }

    @Override
    public long receiptLockedOrderCount() {
        Integer counted = dsl.selectCount()
                .from(RECEIPT_CODES)
                .where(LOCKED_UNTIL.isNotNull())
                .and(LOCKED_UNTIL.gt(utc(time.now())))
                .fetchOne(0, Integer.class);
        return counted == null ? 0L : counted.longValue();
    }

    private long countErrandOrders(String... states) {
        Integer counted = dsl.selectCount()
                .from(ERRAND_ORDERS)
                .where(ORDER_STATE.in(states))
                .fetchOne(0, Integer.class);
        return counted == null ? 0L : counted.longValue();
    }
}
