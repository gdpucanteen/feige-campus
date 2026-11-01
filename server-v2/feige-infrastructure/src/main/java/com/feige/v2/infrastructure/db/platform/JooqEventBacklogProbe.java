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
import com.feige.v2.platform.event.OutboxState;
import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.EventBacklogProbe;

import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * {@link EventBacklogProbe} 的 jOOQ 实现：六条整表聚合 SQL（Gauge 轮询频率 15s 级）；
 * 除 outbox/inbox/死信/durable_job 外，还回答"未关闭补偿工单"与"未决回调"两笔人工队列长度。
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
    private static final Table<?> COMPENSATION_CASE = table(name("compensation_case"));
    private static final Table<?> CALLBACK_INBOX = table(name("payment_callback_inbox"));

    /**
     * "未投递"的取值集合向 {@link OutboxState#terminal()} 要，不手抄字面量。
     *
     * <p>手抄的那份漏了 {@code FAILED}：它不是终态，而且 {@code OutboxRepositoryJooq#claimDue}
     * 的谓词是 {@code status in (PENDING, FAILED)}——也就是说这条事件<strong>还要再投</strong>，
     * 只是已经失败过一次。恰好是"最可能卡住"的那一类行不在读数里时，
     * {@code feige_v2_outbox_pending_count} 少算、{@code oldest_pending_seconds} 偏小，
     * {@code V2OutboxOldestAgeExceedsRPO}（&gt;300s）在真实积压上不会响。
     * 新增状态时枚举自己会把它带进谓词，不需要有人记得来改这里。
     */
    private static final String[] UNDELIVERED_OUTBOX_STATES = java.util.Arrays.stream(OutboxState.values())
            .filter(state -> !state.terminal())
            .map(Enum::name)
            .toArray(String[]::new);

    /**
     * durable_job 只有 {@code SUCCEEDED} 是"已经讲完的历史"（V5 的保留口径是 400 天），其余状态
     * 都要留在读数里：{@code FAILED}/{@code BLOCKED} 不会被 runner 自动恢复（{@link DurableJob#due}
     * 对这两种直接返回 false），等人处理期间它们就是待办。不带这个谓词时，这条聚合回答的是
     * "累计开过多少任务"而不是"现在有多少待办"，而且每 15 秒对全量历史做一次 GROUP BY。
     */
    private static final String[] OPEN_JOB_STATES = java.util.Arrays.stream(DurableJob.State.values())
            .filter(state -> state != DurableJob.State.SUCCEEDED)
            .map(Enum::name)
            .toArray(String[]::new);

    private final DSLContext dsl;
    private final TimeProvider time;
    /** 停滞口径的单一真源（O-02）：委托 {@link DurableJobRepository#countStalled}，不在此复制谓词。 */
    private final DurableJobRepository durableJobs;

    public JooqEventBacklogProbe(DSLContext dsl, TimeProvider time, DurableJobRepository durableJobs) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
        this.durableJobs = Objects.requireNonNull(durableJobs, "durableJobs");
    }

    @Override
    public Map<String, Long> outboxPendingByEventType() {
        Result<Record2<String, Integer>> rows = dsl.select(
                        field(name("event_type"), String.class), count())
                .from(OUTBOX)
                .where(OUTBOX_STATUS.in(UNDELIVERED_OUTBOX_STATES))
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
                .where(OUTBOX_STATUS.in(UNDELIVERED_OUTBOX_STATES))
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
        Field<String> typeColumn = field(name("job_type"), String.class);
        Field<String> stateColumn = field(name("state"), String.class);
        Result<org.jooq.Record3<String, String, Integer>> rows = dsl.select(typeColumn, stateColumn, count())
                .from(DURABLE_JOB)
                .where(stateColumn.in(OPEN_JOB_STATES))
                .groupBy(typeColumn, stateColumn)
                .fetch();
        Map<String, Long> result = new HashMap<>();
        for (org.jooq.Record3<String, String, Integer> row : rows) {
            String jobType = row.value1() == null ? "unknown" : row.value1();
            String state = row.value2() == null ? "unknown" : row.value2();
            result.put(jobType + ":" + state, row.value3() == null ? 0L : row.value3().longValue());
        }
        return result;
    }

    /** 委托 {@link DurableJobRepository#countStalled}；该口径此前在生产零调用（台账 O-02），由本探针接线。 */
    @Override
    public long durableJobsStalled() {
        return durableJobs.countStalled(time.now());
    }

    @Override
    public Map<String, Long> compensationCasesOpenByKind() {
        // 未关闭口径与 JooqCompensationCaseRepository#findOpenByTenant 一字不差：
        // 两处若漂移，"人工队列长度"与"能查到的待办"就会给出两个数。
        Field<String> kindColumn = field(name("kind"), String.class);
        Result<Record2<String, Integer>> rows = dsl.select(kindColumn, count())
                .from(COMPENSATION_CASE)
                .where(field(name("state"), String.class).in("OPEN", "IN_REVIEW"))
                .groupBy(kindColumn)
                .fetch();
        Map<String, Long> result = new LinkedHashMap<>();
        for (Record2<String, Integer> row : rows) {
            result.put(row.value1() == null ? "unknown" : row.value1(),
                    row.value2() == null ? 0L : row.value2().longValue());
        }
        return result;
    }

    @Override
    public Map<String, Long> paymentCallbacksUnresolvedByChannel() {
        // PENDING 落库就是字符串 RECEIVED（JooqCallbackInboxRepository#processState 的映射），
        // 写成 PENDING 会让这条 Gauge 永远为 0 且没有任何报错。
        Field<String> channelColumn = field(name("channel"), String.class);
        Result<Record2<String, Integer>> rows = dsl.select(channelColumn, count())
                .from(CALLBACK_INBOX)
                .where(field(name("process_state"), String.class).eq("RECEIVED"))
                .groupBy(channelColumn)
                .fetch();
        Map<String, Long> result = new LinkedHashMap<>();
        for (Record2<String, Integer> row : rows) {
            result.put(row.value1() == null ? "unknown" : row.value1(),
                    row.value2() == null ? 0L : row.value2().longValue());
        }
        return result;
    }
}
