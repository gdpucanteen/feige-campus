package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.jobs.DurableJob;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqDurableJobRepository} 的语句形状断言：抢占 = FOR UPDATE SKIP LOCKED 的候选 SELECT +
 * 每行条件 UPDATE 查影响行数；CAS 绑定的是持有版本；business_key 唯一键冲突翻译成重复提交。
 */
class JooqDurableJobRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final String JOB_ID = "019517ef-cccc-7abc-8def-0123456789ab";

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> JOB_TYPE = field(name("job_type"), String.class);
    private static final Field<String> BUSINESS_KEY = field(name("business_key"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> RUN_AFTER = field(name("run_after"), LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<Integer> MAX_ATTEMPTS = field(name("max_attempts"), Integer.class);
    private static final Field<String> CURSOR_VALUE = field(name("cursor_value"), String.class);
    private static final Field<String> LEASE_OWNER = field(name("lease_owner"), String.class);
    private static final Field<LocalDateTime> LEASE_UNTIL = field(name("lease_until"), LocalDateTime.class);
    private static final Field<Integer> TIMEOUT_SECONDS = field(name("timeout_seconds"), Integer.class);
    private static final Field<String> LAST_ERROR = field(name("last_error"), String.class);
    private static final Field<LocalDateTime> FINISHED_AT = field(name("finished_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] ROW = {ID, JOB_TYPE, BUSINESS_KEY, STATE, RUN_AFTER, ATTEMPTS,
            MAX_ATTEMPTS, CURSOR_VALUE, LEASE_OWNER, LEASE_UNTIL, TIMEOUT_SECONDS, LAST_ERROR,
            FINISHED_AT, CREATED_AT, UPDATED_AT, VERSION};

    private RecordingDatabase db;
    private JooqDurableJobRepository repository;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqDurableJobRepository(db.dsl(), Clock.fixed(T0, ZoneOffset.UTC));
    }

    private static DurableJob readyJob() {
        return new DurableJob(JOB_ID, "ES_REBUILD", "content-index", DurableJob.State.READY,
                T0.minusSeconds(10), 0, 8, null, 60, 1L);
    }

    private static Object[] readyRow(long version) {
        byte[] jobId = UuidBytesOf(JOB_ID);
        return new Object[] {jobId, "ES_REBUILD", "content-index", "READY", UTC_T0.minusSeconds(10),
                0, 8, null, null, null, 60, null, null, UTC_T0.minusSeconds(60), UTC_T0.minusSeconds(60),
                version};
    }

    private static byte[] UuidBytesOf(String uuid) {
        java.util.UUID parsed = java.util.UUID.fromString(uuid);
        return java.nio.ByteBuffer.allocate(16).putLong(parsed.getMostSignificantBits())
                .putLong(parsed.getLeastSignificantBits()).array();
    }

    @Test
    @DisplayName("appendIfAbsent：1062 后按既有行状态分派——非 FAILED 幂等拒收、FAILED 复活，其余错误照抛")
    void appendDuplicateOnlyOnBusinessKey() {
        assertThat(repository.appendIfAbsent(readyJob())).isTrue();
        assertThat(db.lastSql()).startsWithIgnoringCase("insert into `durable_job`");
        assertThat(db.lastBindings()).contains("ES_REBUILD", "content-index", "READY");

        // 撞键 + 既有行不在 FAILED（如 READY/RUNNING/RETRY/BLOCKED/SUCCEEDED）：复活 UPDATE 0 行
        // ⇒ 幂等拒收（重投已在队列 / BLOCKED 需人工 / 已结单），O-03 语义的一半。
        db.enqueueDuplicateKey("uk_job_business_key");
        db.enqueueUpdateCount(0);
        assertThat(repository.appendIfAbsent(readyJob())).isFalse();

        // 撞键 + 既有行 FAILED：复活为 READY（预算归零）⇒ 排期成功（O-03 终态行不再永久占键）。
        db.enqueueDuplicateKey("uk_job_business_key");
        db.enqueueUpdateCount(1);
        assertThat(repository.appendIfAbsent(readyJob())).isTrue();

        db.enqueueFailure(new IllegalStateException("boom"));
        assertThatThrownBy(() -> repository.appendIfAbsent(readyJob()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("claimDue：候选 SELECT 带 SKIP LOCKED 与可抢占态谓词；抢租约 UPDATE 查影响行数")
    void claimDueUsesConditionalUpdate() {
        db.enqueueRows(ROW, readyRow(3L));

        List<DurableJob> claimed = repository.claimDue("ES_REBUILD", "worker-1", T0, 10,
                Duration.ofSeconds(30));

        assertThat(db.executed()).hasSize(2);
        assertThat(db.at(0).sql().toLowerCase(java.util.Locale.ROOT))
                .contains("for update").contains("skip locked")
                .contains("`state` in (?, ?)").contains("`lease_until` <= ?");
        assertThat(db.at(0).wherePart()).contains("`run_after` <= ?");

        assertThat(claimed).hasSize(1);
        DurableJob job = claimed.get(0);
        assertThat(job.state()).isEqualTo(DurableJob.State.RUNNING);
        assertThat(job.leaseOwner()).isEqualTo("worker-1");
        assertThat(job.leaseUntil()).isEqualTo(T0.plusSeconds(30));

        String updateSql = db.at(1).sql().toLowerCase(java.util.Locale.ROOT);
        assertThat(updateSql).startsWith("update `durable_job` set");
        assertThat(db.at(1).wherePart()).contains("`id` = ?").contains("`version` = ?");
        assertThat(db.at(1).bindings()).contains("RUNNING", "worker-1", 4L, 3L);
    }

    @Test
    @DisplayName("claimDue：条件 UPDATE 影响行数为 0（被别的 worker 抢走）时不得返回该任务")
    void claimDueDropsLostLease() {
        db.enqueueRows(ROW, readyRow(3L));
        db.enqueueUpdateCount(0);

        assertThat(repository.claimDue("ES_REBUILD", "worker-1", T0, 10, Duration.ofSeconds(30))).isEmpty();
    }

    @Test
    @DisplayName("租约已过期的 RUNNING 行参与抢占：SELECT 谓词覆盖，UPDATE 仍要求行还是过期 RUNNING")
    void expiredRunningRowIsClaimable() {
        db.enqueueRows(ROW, new Object[] {UuidBytesOf(JOB_ID), "ES_REBUILD", "content-index", "RUNNING",
                UTC_T0.minusSeconds(120), 1, 8, "cursor-1", "worker-dead", UTC_T0.minusSeconds(60), 60,
                null, null, UTC_T0.minusSeconds(200), UTC_T0.minusSeconds(120), 5L});

        List<DurableJob> claimed = repository.claimDue("ES_REBUILD", "worker-2", T0, 10,
                Duration.ofSeconds(30));

        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).cursor()).isEqualTo("cursor-1");
        assertThat(claimed.get(0).leaseOwner()).isEqualTo("worker-2");
        assertThat(db.at(0).wherePart()).contains("`state` = ?");
        assertThat(db.at(0).bindings()).contains("RUNNING", UTC_T0);
    }

    @Test
    @DisplayName("update：CAS 绑定持有版本，结单写 SUCCEEDED + finished_at；版本不连续在适配器就拒绝")
    void updateCas() {
        DurableJob job = readyJob();
        job.claim("worker-1", T0, Duration.ofSeconds(30));
        job.succeed(T0.plusSeconds(1));

        // claim 把版本推进到 2，结单推进到 3：期望版本 2，写入 3
        assertThat(repository.update(job, 2L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`finished_at` = ?");
        assertThat(db.lastBindings()).contains("SUCCEEDED", 3L);
        assertThat(db.wherePart()).contains("`version` = ?");

        DurableJob stale = readyJob();
        stale.claim("worker-1", T0, Duration.ofSeconds(30));
        assertThatThrownBy(() -> repository.update(stale, 5L))
                .as("next.version 必须是 expectedVersion+1，否则 CAS 谓词写错版本")
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("乐观锁版本不连续");
    }

    @Test
    @DisplayName("countStalled：FAILED/BLOCKED + 到期未续的 RUNNING 都算停滞")
    void countStalledPredicate() {
        db.enqueueRows(new Field<?>[] {field(name("count"), Long.class)}, new Object[] {1L});
        assertThat(repository.countStalled(T0)).isEqualTo(1L);
        String where = db.wherePart();
        assertThat(where).contains("`state` in (?, ?)");
        assertThat(where).contains("`lease_until` <= ?");
        assertThat(db.lastBindings()).contains("FAILED", "BLOCKED", "RUNNING", UTC_T0);
    }

    @Test
    @DisplayName("findByBusinessKey：按 (job_type, business_key) 定位，恢复游标与 max_attempts")
    void findByBusinessKey() {
        db.enqueueRows(ROW, readyRow(1L));

        DurableJob job = repository.findByBusinessKey("ES_REBUILD", "content-index").orElseThrow();

        assertThat(db.wherePart()).contains("`job_type` = ?").contains("`business_key` = ?");
        assertThat(job.id()).isEqualTo(JOB_ID);
        assertThat(job.runAfter()).isEqualTo(T0.minusSeconds(10));
    }

    @Test
    @DisplayName("失败退避链路在适配器语义下闭环：attempts/last_error 随 CAS 写回")
    void failPathWritesBackoff() {
        DurableJob job = readyJob();
        job.claim("worker-1", T0, Duration.ofSeconds(30));
        job.fail(T0.plusSeconds(1), new IllegalStateException("渠道 502"), Duration.ofSeconds(10));

        assertThat(repository.update(job, 2L)).isTrue();
        assertThat(job.state()).isEqualTo(DurableJob.State.RETRY);
        assertThat(db.lastBindings()).contains(1, "IllegalStateException: 渠道 502",
                LocalDateTime.ofInstant(T0.plusSeconds(11), ZoneOffset.UTC), 3L);
    }
}
