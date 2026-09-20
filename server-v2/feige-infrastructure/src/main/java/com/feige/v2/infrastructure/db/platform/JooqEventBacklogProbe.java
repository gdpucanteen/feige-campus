package com.feige.v2.infrastructure.db.platform;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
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
 * <p>动态列统一 {@code Field<LocalDateTime>/Field<Object>} + {@code now()}（Handoff §2.5 的
 * 时间列强转教训）；所有聚合不加租户谓词——积压监控是平台全局视角，与
 * {@code StatsCounterGateway#scan} 的 GLOBAL 口径一致。
 */
public final class JooqEventBacklogProbe implements EventBacklogProbe {

    private static final Table<?> OUTBOX = table(name("outbox_event"));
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
                .where(field(name("state"), String.class).in("PENDING", "PUBLISHING"))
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
        Field<LocalDateTime> oldest = field(name("min_created"), LocalDateTime.class);
        Record1<LocalDateTime> row = dsl.select(oldest)
                .from(DSL.select(field(name("create_time"), LocalDateTime.class).as("min_created"))
                        .from(OUTBOX)
                        .where(field(name("state"), String.class).in("PENDING", "PUBLISHING"))
                        .asTable("pending"))
                .fetchOne();
        if (row == null || row.value1() == null) {
            return 0;
        }
        Instant now = time.now();
        Instant oldestInstant = row.value1().toInstant(java.time.ZoneOffset.UTC);
        if (oldestInstant.isAfter(now)) {
            return 0; // 时钟回拨等异常：不输出负年龄
        }
        return Duration.between(oldestInstant, now).toSeconds();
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
