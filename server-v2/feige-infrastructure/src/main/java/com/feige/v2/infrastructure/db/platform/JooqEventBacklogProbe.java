package com.feige.v2.infrastructure.db.platform;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record1;
import org.jooq.Record2;
import org.jooq.Result;
import org.jooq.Table;
import org.jooq.impl.DSL;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.EventBacklogProbe;

import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * {@link EventBacklogProbe} 的 jOOQ 实现：四条整表聚合 SQL（Gauge 轮询频率 15s 级）。
 *
 * <p>动态列没有列元数据，时间列按运行时类型收取后再换 {@code Instant}（Handoff §2.5 的
 * 时间列强转教训，与 {@code OutboxRepositoryJooq#instant} 同一口径）；
 * 所有聚合不加租户谓词——积压监控是平台全局视角，与
 * {@code StatsCounterGateway#scan} 的 GLOBAL 口径一致。
 */
public final class JooqEventBacklogProbe implements EventBacklogProbe {

    private static final Table<?> OUTBOX = table(name("outbox_event"));
    /**
     * outbox 的状态列是 {@code status}、时间列是 {@code created_at}（V1 基线的命名），
     * 而 inbox / dead_letter / durable_job 三张表用的才是 {@code state}。
     * 写成 {@code state}/{@code create_time} 不会在单测里暴露（假 DSL 不校验 schema），
     * 只在真进程每 15 秒刷新时抛 BadSqlGrammar——积聚合就永远停在第一次的快照上。
     */
    private static final Field<String> OUTBOX_STATUS = field(name("status"), String.class);
    private static final Field<LocalDateTime> OUTBOX_CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Table<?> INBOX = table(name("inbox_event"));
    private static final Table<?> DEAD_LETTER = table(name("dead_letter_event"));
    private static final Table<?> DURABLE_JOB = table(name("durable_job"));

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqEventBacklogProbe(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Map<String, Long> outboxPendingByEventType() {
        Result<Record2<String, Integer>> rows = dsl.select(
                        field(name("event_type"), String.class), count())
                .from(OUTBOX)
                .where(OUTBOX_STATUS.in("PENDING", "PUBLISHING"))
                .groupBy(field(name("event_type"), String.class))
                .fetch();
        Map<String, Long> result = new LinkedHashMap<>();
        for (Record2<String, Integer> row : rows) {
            result.put(row.value1(), row.value2() == null ? 0L : row.value2().longValue());
        }
        return result;
    }

    @Override
    public long outboxOldestPendingSeconds() {
        // MIN 聚合，而不是"select 派生表的第一行"：没有 MIN/ORDER BY 时取到的是任意一行，
        // 且 fetchOne() 在两条以上积压时直接抛 TooManyRowsException——正好是这条指标要服务的那种时刻。
        Result<Record1<Object>> rows = dsl.select(DSL.field("min({0})", Object.class, OUTBOX_CREATED_AT))
                .from(OUTBOX)
                .where(OUTBOX_STATUS.in("PENDING", "PUBLISHING"))
                .fetch();
        Instant oldest = instantOrNull(rows.isEmpty() ? null : rows.get(0).value1());
        if (oldest == null) {
            return 0;
        }
        Instant now = time.now();
        if (oldest.isAfter(now)) {
            return 0; // 时钟回拨等异常：不输出负年龄
        }
        return Duration.between(oldest, now).toSeconds();
    }

    /**
     * 时间列按<b>运行时类型</b>收，不声明成 {@code Field<LocalDateTime>} 让 jOOQ 去强转：
     * 派生表列没有列来源元数据，强转那一步会经 JVM 默认时区渲染一遍，UTC 墙钟被整体挪 +8h
     * （{@code serverTimezone=UTC} 的生产 URL 下实测：库里 23:53 的行读成次日 07:53，
     * 年龄 -26293 秒）。那样一次真实积压会撞上下面"不输出负年龄"的守卫、被静默吞成 0 秒
     * ——RPO 判据恰好朝"看着很健康"的方向撒谎。
     * 与 {@code OutboxRepositoryJooq#instant} 同一口径；两种类型都认，未知类型直接抛。
     */
    private static Instant instantOrNull(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof LocalDateTime local) {
            return local.toInstant(ZoneOffset.UTC);
        }
        throw new IllegalStateException("outbox 时间列类型不认识: " + value.getClass().getName());
    }

    @Override
    public long inboxUnprocessed() {
        Record1<Integer> row = dsl.selectCount()
                .from(INBOX)
                .where(field(name("state"), String.class).ne("PROCESSED"))
                .fetchOne();
        return row == null || row.value1() == null ? 0L : row.value1().longValue();
    }

    @Override
    public Map<String, Long> deadLetterOpenByEventType() {
        Result<Record2<String, Integer>> rows = dsl.select(
                        field(name("event_type"), String.class), count())
                .from(DEAD_LETTER)
                .where(field(name("state"), String.class).eq("OPEN"))
                .groupBy(field(name("event_type"), String.class))
                .fetch();
        Map<String, Long> result = new LinkedHashMap<>();
        for (Record2<String, Integer> row : rows) {
            result.put(row.value1(), row.value2() == null ? 0L : row.value2().longValue());
        }
        return result;
    }

    @Override
    public Map<String, Long> durableJobsByTypeAndState() {
        Result<org.jooq.Record3<String, String, Integer>> rows = dsl.select(
                        field(name("job_type"), String.class),
                        field(name("state"), String.class),
                        count())
                .from(DURABLE_JOB)
                .groupBy(field(name("job_type"), String.class), field(name("state"), String.class))
                .fetch();
        Map<String, Long> result = new HashMap<>();
        for (org.jooq.Record3<String, String, Integer> row : rows) {
            String jobType = row.value1() == null ? "unknown" : row.value1();
            String state = row.value2() == null ? "unknown" : row.value2();
            result.put(jobType + ":" + state, row.value3() == null ? 0L : row.value3().longValue());
        }
        return result;
    }
}
