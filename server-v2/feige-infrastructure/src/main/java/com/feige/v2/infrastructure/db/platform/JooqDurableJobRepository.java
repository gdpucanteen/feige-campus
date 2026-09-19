package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.idBytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.idText;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.truncate;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.port.DurableJobRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code durable_job} 的 jOOQ 仓储：所有外部调用与批处理的任务化入口（V5）。
 *
 * <p>租约语义的落地方式：
 * <ul>
 *   <li><b>抢占 = 一次条件 SELECT + 每行一次条件 UPDATE</b>。SELECT 带
 *       {@code FOR UPDATE SKIP LOCKED}（多副本 worker 互不阻塞、互不双抢），
 *       UPDATE 仍带完整谓词（{@code WHERE id=? AND version=? AND 可抢占态}）并查影响行数——
 *       锁只是减小竞争面，正确性由 CAS 的受影响行数兜底，两者缺一不可。</li>
 *   <li><b>可抢占态</b>：{@code READY/RETRY} 到点即抢；{@code RUNNING} 且租约已到期可被接管
 *       （worker 持锁崩溃后任务不会卡死）。其余状态（SUCCEEDED/FAILED/BLOCKED）永不抢占。</li>
 *   <li><b>租约过期的 RUNNING 行在读出时按 READY 参与抢占</b>：{@link DurableJob} 没有恢复
 *       租约字段的入口，构造器造不出"RUNNING 且租约已过期"的领域对象；这里以 READY 参与本轮
 *       抢占，真实状态由 CAS UPDATE 的谓词保证（行仍是过期 RUNNING 才会写成功）。</li>
 *   <li><b>登记走显式 1062</b>：{@code uk_job_business_key (job_type, business_key)} 冲突返回
 *       {@code false}（同一业务动作的重复提交），其余错误照抛，绝不用 INSERT IGNORE 掩盖。</li>
 * </ul>
 *
 * <p>形状差：{@code DurableJob} 不携带 tenant/payload/trace/created 时刻，对应列写 NULL/默认值，
 * {@code created_at/updated_at} 由注入的 {@link Clock} 供时；{@code RUNNING} 行的租约明细
 * （lease_owner/lease_until）在 {@link #findByBusinessKey} 返回的聚合上不可表达（无恢复钩子），
 * 租约事实以库行为准。
 */
public final class JooqDurableJobRepository implements DurableJobRepository {

    private static final Table<?> DURABLE_JOB = table(name("durable_job"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> JOB_TYPE = field(name("job_type"), String.class);
    private static final Field<String> BUSINESS_KEY = field(name("business_key"), String.class);
    /** 无领域对应：租户/负载/链路在任务调度侧未建模，固定 NULL 落库。 */
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> PAYLOAD = field(name("payload_ciphertext"), byte[].class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> RUN_AFTER = field(name("run_after"), LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<Integer> MAX_ATTEMPTS = field(name("max_attempts"), Integer.class);
    private static final Field<String> CURSOR_VALUE = field(name("cursor_value"), String.class);
    private static final Field<Integer> BATCH_SIZE = field(name("batch_size"), Integer.class);
    private static final Field<String> LEASE_OWNER = field(name("lease_owner"), String.class);
    private static final Field<LocalDateTime> LEASE_UNTIL = field(name("lease_until"), LocalDateTime.class);
    private static final Field<Integer> TIMEOUT_SECONDS = field(name("timeout_seconds"), Integer.class);
    private static final Field<String> LAST_ERROR = field(name("last_error"), String.class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> FINISHED_AT = field(name("finished_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, JOB_TYPE, BUSINESS_KEY, STATE, RUN_AFTER, ATTEMPTS,
            MAX_ATTEMPTS, CURSOR_VALUE, LEASE_OWNER, LEASE_UNTIL, TIMEOUT_SECONDS, LAST_ERROR,
            FINISHED_AT, CREATED_AT, UPDATED_AT, VERSION};

    private static final int ERROR_MAX = 1024;
    /**
     * {@code max_attempts} 无领域读取入口（{@link DurableJob} 只在构造时收敛到默认值，
     * 不暴露 getter），写入按领域默认 8 落库；读取仍以行内实际值为准，历史行不受影响。
     */
    private static final int DEFAULT_MAX_ATTEMPTS = 8;

    private final DSLContext dsl;
    private final Clock clock;

    public JooqDurableJobRepository(DSLContext dsl, Clock clock) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean appendIfAbsent(DurableJob job) {
        Objects.requireNonNull(job, "job");
        Instant now = clock.instant();
        try {
            dsl.insertInto(DURABLE_JOB)
                    .set(ID, idBytes(job.id()))
                    .set(JOB_TYPE, job.jobType())
                    .set(BUSINESS_KEY, job.businessKey())
                    .set(TENANT_ID, (Long) null)
                    .set(PAYLOAD, (byte[]) null)
                    .set(STATE, job.state().name())
                    .set(RUN_AFTER, utc(job.runAfter()))
                    .set(ATTEMPTS, job.attempts())
                    .set(MAX_ATTEMPTS, DEFAULT_MAX_ATTEMPTS)
                    .set(CURSOR_VALUE, job.cursor())
                    .set(BATCH_SIZE, 200)
                    .set(LEASE_OWNER, job.leaseOwner())
                    .set(LEASE_UNTIL, utc(job.leaseUntil()))
                    .set(TIMEOUT_SECONDS, job.timeoutSeconds())
                    .set(LAST_ERROR, truncate(job.lastError(), ERROR_MAX))
                    .set(TRACE_ID, (String) null)
                    .set(CREATED_AT, utc(now))
                    .set(UPDATED_AT, utc(now))
                    .set(FINISHED_AT, utc(job.finishedAt()))
                    .set(VERSION, job.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public List<DurableJob> claimDue(String jobType, String workerId, Instant now, int limit, Duration lease) {
        Objects.requireNonNull(jobType, "jobType");
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(lease, "lease");
        List<Record> rows = dsl.select(COLUMNS)
                .from(DURABLE_JOB)
                .where(JOB_TYPE.eq(jobType))
                .and(RUN_AFTER.le(utc(now)))
                .and(claimableState(now))
                .orderBy(RUN_AFTER.asc(), ID.asc())
                .limit(limit)
                .forUpdate()
                .skipLocked()
                .fetch();
        List<DurableJob> claimed = new ArrayList<>(rows.size());
        for (Record row : rows) {
            DurableJob job = mapForClaim(row);
            long heldVersion = job.version();
            job.claim(workerId, now, lease);
            // 条件 UPDATE 抢租约：谓词含完整可抢占态，锁失效（如非事务连接）时也不会双写。
            if (writeRow(job, heldVersion, ID.eq(row.get(ID)).and(VERSION.eq(heldVersion))
                    .and(claimableState(now))) == 1) {
                claimed.add(job);
            }
        }
        return claimed;
    }

    @Override
    public boolean update(DurableJob job, long expectedVersion) {
        Objects.requireNonNull(job, "job");
        requireNextVersion(job.version(), expectedVersion + 1, "DurableJob", job.businessKey());
        return writeRow(job, expectedVersion, ID.eq(idBytes(job.id())).and(VERSION.eq(expectedVersion))) == 1;
    }

    @Override
    public Optional<DurableJob> findByBusinessKey(String jobType, String businessKey) {
        return dsl.select(COLUMNS)
                .from(DURABLE_JOB)
                .where(JOB_TYPE.eq(jobType).and(BUSINESS_KEY.eq(businessKey)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public long countStalled(Instant now) {
        Objects.requireNonNull(now, "now");
        // 停滞 = 需要人工介入的 FAILED/BLOCKED（不会自愈）+ 持锁 worker 已死的到期 RUNNING
        // （只能等下一个 worker 抢走）。与 DurableJobRunner.BatchResult.healthy() 的口径互补。
        Long counted = dsl.selectCount()
                .from(DURABLE_JOB)
                .where(STATE.in(DurableJob.State.FAILED.name(), DurableJob.State.BLOCKED.name()))
                .or(STATE.eq(DurableJob.State.RUNNING.name()).and(LEASE_UNTIL.isNotNull())
                        .and(LEASE_UNTIL.le(utc(now))))
                .fetchOne(0, Long.class);
        return counted == null ? 0L : counted;
    }

    private Condition claimableState(Instant now) {
        return STATE.in(DurableJob.State.READY.name(), DurableJob.State.RETRY.name())
                .or(STATE.eq(DurableJob.State.RUNNING.name())
                        .and(LEASE_UNTIL.isNotNull().and(LEASE_UNTIL.le(utc(now)))));
    }

    /** 可变列的完整写回；WHERE 由调用方给（认领路径带可抢占态谓词，更新路径只带版本）。
     *  {@code max_attempts} 是创建期属性，认领/推进不得改写（否则重试上限会被重置）。 */
    private int writeRow(DurableJob job, long expectedVersion, Condition where) {
        return dsl.update(DURABLE_JOB)
                .set(STATE, job.state().name())
                .set(RUN_AFTER, utc(job.runAfter()))
                .set(ATTEMPTS, job.attempts())
                .set(CURSOR_VALUE, job.cursor())
                .set(LEASE_OWNER, job.leaseOwner())
                .set(LEASE_UNTIL, utc(job.leaseUntil()))
                .set(TIMEOUT_SECONDS, job.timeoutSeconds())
                .set(LAST_ERROR, truncate(job.lastError(), ERROR_MAX))
                .set(FINISHED_AT, utc(job.finishedAt()))
                .set(UPDATED_AT, utc(clock.instant()))
                .set(VERSION, expectedVersion + 1)
                .where(where)
                .execute();
    }

    private DurableJob map(Record row) {
        return baseJob(row, requireColumn(row.get(STATE), "state", "DurableJob", null));
    }

    /** 认领路径：租约已到期的 RUNNING 行没有合法的领域构造入口，按 READY 参与抢占（见类注释）。 */
    private DurableJob mapForClaim(Record row) {
        String state = requireColumn(row.get(STATE), "state", "DurableJob", null);
        return baseJob(row, DurableJob.State.RUNNING.name().equals(state)
                ? DurableJob.State.READY.name()
                : state);
    }

    private DurableJob baseJob(Record row, String state) {
        byte[] rowId = requireColumn(row.get(ID), "id", "DurableJob", null);
        String jobType = requireColumn(row.get(JOB_TYPE), "job_type", "DurableJob", idText(rowId));
        return new DurableJob(idText(rowId), jobType,
                requireColumn(row.get(BUSINESS_KEY), "business_key", "DurableJob", idText(rowId)),
                DurableJob.State.valueOf(state),
                requireInstant(row.get(RUN_AFTER), "run_after", "DurableJob", idText(rowId)),
                row.get(ATTEMPTS) == null ? 0 : row.get(ATTEMPTS),
                row.get(MAX_ATTEMPTS) == null ? 8 : row.get(MAX_ATTEMPTS),
                row.get(CURSOR_VALUE),
                row.get(TIMEOUT_SECONDS) == null ? 60 : row.get(TIMEOUT_SECONDS),
                requireColumn(row.get(VERSION), "version", "DurableJob", idText(rowId)));
    }
}
