package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.instant;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.truncate;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.port.DurableJobPort;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code durable_job} 的资金域视图（与 platform 共表）。
 *
 * <p>本类<b>只按 money 的 job_type 名字空间读写</b>：所有查询都以
 * {@code job_type IN (CHANNEL_*, CLOSE_*, IMPORT_*, RECONCILE_*)} 收窄——platform 的
 * GATEWAY_CHARGE/ES_REBUILD 等行永远不会被资金 worker 摸到，反过来资金任务也不会被
 * platform 的租约逻辑误领。幂等去重键 {@code uk_job_business_key (job_type, business_key)}
 * 承担 {@link #schedule} 的"同一外部调用只排队一次"。
 *
 * <p><b>领取与租约</b>（{@link #claimDue}）：{@code SELECT ... FOR UPDATE SKIP LOCKED} 让并发
 * worker 各领一批而不互相排队，随后逐行用带可领取态谓词的条件 UPDATE 写 {@code lease_owner}/
 * {@code lease_until}。租约是崩溃恢复的唯一依据：worker 领到任务后进程死了，行会停在 RUNNING，
 * 只有租约到期才可被接管。没有这道闸，一次渠道调用可能被两个 worker 各发一次——那就是重复扣款。
 *
 * <p>退避重试与死信迁移：{@link #markFailed} 在行内以 {@code attempts + 1 >= max_attempts}
 * 判定终态——重试预算内转 RETRY 并推迟 {@code run_after}；预算耗尽置 FAILED，
 * 后续由死信/补偿通道（人工授权）接管，本类不自动重置。
 */
public final class JooqMoneyDurableJobRepository implements DurableJobPort {

    private static final Table<?> JOB = table(name("durable_job"));

    private static final Field<byte[]> ID = field(name("durable_job", "id"), byte[].class);
    private static final Field<String> JOB_TYPE = field(name("durable_job", "job_type"), String.class);
    private static final Field<String> BUSINESS_KEY = field(name("durable_job", "business_key"), String.class);
    private static final Field<Long> TENANT = field(name("durable_job", "tenant_id"), Long.class);
    private static final Field<byte[]> PAYLOAD = field(name("durable_job", "payload_ciphertext"), byte[].class);
    private static final Field<String> PARAMS = field(name("durable_job", "params_json"), String.class);
    private static final Field<String> STATE = field(name("durable_job", "state"), String.class);
    private static final Field<java.time.LocalDateTime> RUN_AFTER =
            field(name("durable_job", "run_after"), java.time.LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS = field(name("durable_job", "attempts"), Integer.class);
    private static final Field<Integer> MAX_ATTEMPTS = field(name("durable_job", "max_attempts"), Integer.class);
    private static final Field<String> LEASE_OWNER = field(name("durable_job", "lease_owner"), String.class);
    private static final Field<java.time.LocalDateTime> LEASE_UNTIL =
            field(name("durable_job", "lease_until"), java.time.LocalDateTime.class);
    private static final Field<String> LAST_ERROR = field(name("durable_job", "last_error"), String.class);
    private static final Field<String> TRACE_ID = field(name("durable_job", "trace_id"), String.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("durable_job", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("durable_job", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> FINISHED_AT =
            field(name("durable_job", "finished_at"), java.time.LocalDateTime.class);

    /** 领取后要还原 {@link DurableJob} 所需的列；与执行无关的列（时间戳）不读。 */
    private static final Field<?>[] CLAIM_COLUMNS = {ID, JOB_TYPE, BUSINESS_KEY, TENANT, PAYLOAD, PARAMS,
            RUN_AFTER, ATTEMPTS, TRACE_ID};

    /** 可被资金 worker 回填的状态：排队中/执行中/待重试。 */
    private static final List<String> OPEN_STATES = List.of("READY", "RUNNING", "RETRY");

    /** 无人持有、可直接领取的状态；RUNNING 只在租约到期后才回到可领取集合。 */
    private static final List<String> QUEUED_STATES = List.of("READY", "RETRY");

    /** money 名字空间内的全部任务类型（{@link Kind} 的全部枚举名）。 */
    private static final List<String> MONEY_JOB_TYPES =
            Arrays.stream(Kind.values()).map(Enum::name).collect(Collectors.toList());

    private final DSLContext dsl;
    private final com.feige.v2.kernel.time.TimeProvider time;
    /** 观测面（O-02）：FAILED 复活即重试预算归零重发，这一事实必须有计数器，不能只落库。 */
    private com.feige.v2.kernel.observability.V2Metrics metrics = com.feige.v2.kernel.observability.V2Metrics.noop();

    public JooqMoneyDurableJobRepository(DSLContext dsl, com.feige.v2.kernel.time.TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 观测端口注入；缺省 {@link com.feige.v2.kernel.observability.V2Metrics#noop()}，业务行为不受影响。 */
    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public boolean schedule(DurableJob job) {
        Objects.requireNonNull(job, "job");
        try {
            dsl.insertInto(JOB)
                    .set(ID, UuidBytes.toBytes(job.jobId().uuid()))
                    .set(JOB_TYPE, job.kind().name())
                    .set(BUSINESS_KEY, requireDedupeKey(job))
                    .set(TENANT, job.tenantId())
                    // 非聚合任务（IMPORT_*）没有主体订单：payload 两列按"subjectId 为空则 params 必有"互补落库。
                    .set(PAYLOAD, job.subjectId() == null ? null : bytes(job.subjectId()))
                    .set(PARAMS, job.params())
                    .set(STATE, "READY")
                    .set(RUN_AFTER, utc(job.runAfter()))
                    .set(ATTEMPTS, job.attempt())
                    // 租约两列显式写 NULL：可领取谓词按 lease_until 判"执行中的行是否已失效"，
                    // 把这件事交给数据库默认值等于给领取逻辑留一个看不见的第三种取值。
                    .set(LEASE_OWNER, (String) null)
                    .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                    .set(LAST_ERROR, (String) null)
                    .set(TRACE_ID, job.traceId())
                    .set(CREATED_AT, utc(job.runAfter()))
                    .set(UPDATED_AT, utc(job.runAfter()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 同一 (job_type, business_key) 已排队：幂等入队语义返回 false，调用方不再重复触发副作用。
            // 例外：既有行已 FAILED（预算耗尽/死信）——固定业务键的查询/关单任务若不复活，
            // 这笔退款/订单就再也没有收敛入口（旧行永久占着唯一键，重排一律撞键返回 false）。
            // 只复活 FAILED；READY/RUNNING/RETRY/SUCCEEDED 仍按幂等语义拒绝重复入队。
            int revived = dsl.update(JOB)
                    .set(STATE, "READY")
                    .set(ATTEMPTS, 0)
                    .set(RUN_AFTER, utc(job.runAfter()))
                    .set(LEASE_OWNER, (String) null)
                    .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                    .set(LAST_ERROR, (String) null)
                    .set(TRACE_ID, job.traceId())
                    .set(UPDATED_AT, utc(time.now()))
                    .where(JOB_TYPE.eq(job.kind().name()))
                    .and(BUSINESS_KEY.eq(requireDedupeKey(job)))
                    .and(STATE.eq("FAILED"))
                    .execute();
            if (revived == 1) {
                // 真复活（更新到行）才计数：0 行 = 并发下已被别人处理，预算没有重置。
                metrics.durableJobRevived(job.kind().name());
            }
            return revived == 1;
        }
    }

    @Override
    public boolean enqueueExists(String dedupeKey) {
        if (dedupeKey == null || dedupeKey.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("任务去重键不得为空");
        }
        return dsl.fetchExists(dsl.selectOne().from(JOB)
                .where(JOB_TYPE.in(MONEY_JOB_TYPES)).and(BUSINESS_KEY.eq(dedupeKey)));
    }

    @Override
    public boolean markFinished(PublicId jobId, Instant finishedAt) {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(finishedAt, "finishedAt");
        int affected = dsl.update(JOB)
                .set(STATE, "SUCCEEDED")
                .set(FINISHED_AT, utc(finishedAt))
                .set(UPDATED_AT, utc(finishedAt))
                // 结单即放租约：终态行继续占着租约，"还有哪些任务正在执行"就永远读不准。
                .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                .where(ID.eq(UuidBytes.toBytes(jobId.uuid())))
                .and(JOB_TYPE.in(MONEY_JOB_TYPES))
                .and(STATE.in(OPEN_STATES))
                .execute();
        // 0 行 = 已被其他 worker 完成/失败：调用方把 false 当作"这次执行是重复劳动"处理。
        return affected == 1;
    }

    @Override
    public boolean markFailed(PublicId jobId, String reason, Instant nextRunAt) {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(nextRunAt, "nextRunAt");
        Record job = dsl.select(ATTEMPTS, MAX_ATTEMPTS).from(JOB)
                .where(ID.eq(UuidBytes.toBytes(jobId.uuid())))
                .and(JOB_TYPE.in(MONEY_JOB_TYPES))
                .limit(1)
                .fetchOne();
        if (job == null) {
            return false;
        }
        int attempts = requireColumn(job.get(ATTEMPTS), "attempts", "资金任务", jobId);
        Integer maxAttempts = job.get(MAX_ATTEMPTS);
        boolean budgetExhausted = maxAttempts != null && attempts + 1 >= maxAttempts;
        int affected = dsl.update(JOB)
                .set(STATE, budgetExhausted ? "FAILED" : "RETRY")
                .set(ATTEMPTS, attempts + 1)
                .set(LAST_ERROR, truncate(reason, 1024))
                // 终态行的 run_after 无意义（FAILED 不再被领取），统一写 nextRunAt 保持列非空。
                .set(RUN_AFTER, utc(nextRunAt))
                .set(UPDATED_AT, utc(time.now()))
                .set(LEASE_UNTIL, (java.time.LocalDateTime) null)
                .where(ID.eq(UuidBytes.toBytes(jobId.uuid())))
                .and(JOB_TYPE.in(MONEY_JOB_TYPES))
                .and(STATE.in(OPEN_STATES))
                .and(ATTEMPTS.eq(attempts))
                .execute();
        return affected == 1;
    }

    @Override
    public List<DurableJob> claimDue(Kind kind, String workerId, Instant now, int limit, Duration lease) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(lease, "lease");
        if (workerId == null || workerId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("资金任务 worker 署名不能为空：租约互斥依赖它");
        }
        if (limit < 1 || lease.isNegative() || lease.isZero()) {
            throw ErrorCode.VALIDATION_FAILED.of("资金任务批次上限必须 >= 1 且租约必须为正时长");
        }
        // SKIP LOCKED 让并发 worker 各领一批，不排队等待；租约到期行可被后来者接管（崩溃恢复）。
        List<Record> rows = dsl.select(CLAIM_COLUMNS)
                .from(JOB)
                .where(JOB_TYPE.eq(kind.name()))
                .and(RUN_AFTER.le(utc(now)))
                .and(claimableState(now))
                .orderBy(RUN_AFTER.asc(), ID.asc())
                .limit(limit)
                .forUpdate()
                .skipLocked()
                .fetch();
        List<DurableJob> claimed = new ArrayList<>(rows.size());
        for (Record row : rows) {
            // 条件更新而非"读改写"：谓词带可领取态，锁语义之外再兜一层，
            // 连接被池复用或隔离级别变化时也不会双领。
            int affected = dsl.update(JOB)
                    .set(STATE, "RUNNING")
                    .set(LEASE_OWNER, workerId)
                    .set(LEASE_UNTIL, utc(now.plus(lease)))
                    .set(UPDATED_AT, utc(now))
                    .where(ID.eq(row.get(ID)))
                    .and(claimableState(now))
                    .execute();
            if (affected == 1) {
                claimed.add(mapClaimed(row));
            }
        }
        return List.copyOf(claimed);
    }

    /** 可领取态：排队中/待重试，或执行中但租约已到期（持锁 worker 崩溃后由后来者接管）。 */
    private Condition claimableState(Instant now) {
        return STATE.in(QUEUED_STATES)
                .or(STATE.eq("RUNNING").and(LEASE_UNTIL.isNotNull().and(LEASE_UNTIL.le(utc(now)))));
    }

    private DurableJob mapClaimed(Record row) {
        PublicId jobId = id(requireColumn(row.get(ID), "id", "资金任务", row.get(BUSINESS_KEY)));
        byte[] payload = row.get(PAYLOAD);
        return new DurableJob(jobId, Kind.valueOf(row.get(JOB_TYPE)), row.get(BUSINESS_KEY),
                requireColumn(row.get(TENANT), "tenant_id", "资金任务", jobId),
                payload == null ? null : id(payload),
                instant(requireColumn(row.get(RUN_AFTER), "run_after", "资金任务", jobId)),
                requireColumn(row.get(ATTEMPTS), "attempts", "资金任务", jobId), row.get(TRACE_ID),
                row.get(PARAMS));
    }

    /** 租户约束之外的第二条入队前提：去重键缺失会让"同一外部调用只排队一次"失效。 */
    private static String requireDedupeKey(DurableJob job) {
        if (job.dedupeKey() == null || job.dedupeKey().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("任务 " + job.jobId() + " 必须携带去重键");
        }
        return job.dedupeKey();
    }
}
