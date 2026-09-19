package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.truncate;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.port.DurableJobPort;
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
    private static final Field<String> STATE = field(name("durable_job", "state"), String.class);
    private static final Field<java.time.LocalDateTime> RUN_AFTER =
            field(name("durable_job", "run_after"), java.time.LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS = field(name("durable_job", "attempts"), Integer.class);
    private static final Field<Integer> MAX_ATTEMPTS = field(name("durable_job", "max_attempts"), Integer.class);
    private static final Field<String> LAST_ERROR = field(name("durable_job", "last_error"), String.class);
    private static final Field<String> TRACE_ID = field(name("durable_job", "trace_id"), String.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("durable_job", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("durable_job", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> FINISHED_AT =
            field(name("durable_job", "finished_at"), java.time.LocalDateTime.class);

    /** 可被资金 worker 回填的状态：排队中/执行中/待重试。 */
    private static final List<String> OPEN_STATES = List.of("READY", "RUNNING", "RETRY");

    /** money 名字空间内的全部任务类型（{@link Kind} 的全部枚举名）。 */
    private static final List<String> MONEY_JOB_TYPES =
            Arrays.stream(Kind.values()).map(Enum::name).collect(Collectors.toList());

    private final DSLContext dsl;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public JooqMoneyDurableJobRepository(DSLContext dsl, com.feige.v2.kernel.time.TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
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
                    .set(PAYLOAD, bytes(job.subjectId()))
                    .set(STATE, "READY")
                    .set(RUN_AFTER, utc(job.runAfter()))
                    .set(ATTEMPTS, job.attempt())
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
            return false;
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
                .where(ID.eq(UuidBytes.toBytes(jobId.uuid())))
                .and(JOB_TYPE.in(MONEY_JOB_TYPES))
                .and(STATE.in(OPEN_STATES))
                .and(ATTEMPTS.eq(attempts))
                .execute();
        return affected == 1;
    }

    /** 租户约束之外的第二条入队前提：去重键缺失会让"同一外部调用只排队一次"失效。 */
    private static String requireDedupeKey(DurableJob job) {
        if (job.dedupeKey() == null || job.dedupeKey().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("任务 " + job.jobId() + " 必须携带去重键");
        }
        return job.dedupeKey();
    }
}
