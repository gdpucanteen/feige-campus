package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.port.DurableJobPort;

/**
 * {@link JooqMoneyDurableJobRepository} 的关键断言：只读写 money 名字空间的 job_type、
 * schedule 撞 uk_job_business_key 返回 false、claimDue 用 SKIP LOCKED 领取并写租约（抢不到 0 行就不返回）、
 * markFinished/markFailed 都查影响行数且都放租约。
 */
class JooqMoneyDurableJobRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final List<String> MONEY_TYPES = List.of("CHANNEL_CREATE_PAYMENT", "CHANNEL_QUERY_PAYMENT",
            "CHANNEL_CREATE_REFUND", "CHANNEL_QUERY_REFUND", "CHANNEL_REFUND_LATE_PAYMENT",
            "CLOSE_EXPIRED_PAYMENT", "IMPORT_CHANNEL_STATEMENT", "RECONCILE_PAYMENT_ORDER");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqMoneyDurableJobRepository repository =
            new JooqMoneyDurableJobRepository(db.dsl(), TimeProvider.system());

    @Test
    @DisplayName("schedule：job_type 取 money 的 Kind 名字空间，subjectId 落 payload 列")
    void scheduleBindsMoneyJobType() {
        PublicId subjectId = PublicId.random();

        boolean queued = repository.schedule(new DurableJobPort.DurableJob(PublicId.random(),
                DurableJobPort.Kind.CHANNEL_CREATE_REFUND,
                DurableJobPort.Kind.CHANNEL_CREATE_REFUND + ":" + subjectId, TENANT, subjectId, T0, 0, "trace-j"));

        assertThat(queued).isTrue();
        assertThat(db.lastBindings()).contains("CHANNEL_CREATE_REFUND",
                DurableJobPort.Kind.CHANNEL_CREATE_REFUND + ":" + subjectId);
    }

    @Test
    @DisplayName("schedule 撞唯一键：返回 false（幂等入队），绝不覆盖既有任务")
    void scheduleDuplicateReturnsFalse() {
        db.enqueueDuplicateKey("uk_job_business_key");
        // 复活只对 FAILED 行生效，这里 0 行更新 = 既有任务仍在 READY/RUNNING/RETRY/SUCCEEDED。
        db.enqueueUpdateCount(0);

        assertThat(repository.schedule(newJob())).isFalse();
    }

    @Test
    @DisplayName("schedule 撞键但既有行已 FAILED：复活为 READY 并清零 attempts（死信不再永久占键）")
    void scheduleDuplicateRevivesFailedRow() {
        com.feige.v2.kernel.observability.V2Metrics metrics =
                org.mockito.Mockito.mock(com.feige.v2.kernel.observability.V2Metrics.class);
        JooqMoneyDurableJobRepository reviving =
                new JooqMoneyDurableJobRepository(db.dsl(), TimeProvider.system());
        reviving.setMetrics(metrics);
        db.enqueueDuplicateKey("uk_job_business_key");
        db.enqueueUpdateCount(1);

        assertThat(reviving.schedule(newJob())).as("同键重排应能复活死信任务").isTrue();

        RecordingDatabase.Executed update = db.executed().stream()
                .filter(statement -> statement.normalised().startsWith("update"))
                .findFirst().orElseThrow();
        assertThat(update.normalised()).contains("`state` = ?");
        assertThat(update.bindings()).contains("READY", "FAILED", 0);
        // 复活即重试预算归零重发：这一事实必须有计数器（O-02），且只记 job_type 不记业务键
        org.mockito.Mockito.verify(metrics).durableJobRevived("CHANNEL_QUERY_PAYMENT");
    }

    @Test
    @DisplayName("schedule 撞键且既有行不是 FAILED（0 行更新）：仍按幂等返回 false，不计复活")
    void scheduleDuplicateSucceededStaysIdempotent() {
        com.feige.v2.kernel.observability.V2Metrics metrics =
                org.mockito.Mockito.mock(com.feige.v2.kernel.observability.V2Metrics.class);
        JooqMoneyDurableJobRepository notReviving =
                new JooqMoneyDurableJobRepository(db.dsl(), TimeProvider.system());
        notReviving.setMetrics(metrics);
        db.enqueueDuplicateKey("uk_job_business_key");
        db.enqueueUpdateCount(0);

        assertThat(notReviving.schedule(newJob())).isFalse();
        org.mockito.Mockito.verify(metrics, org.mockito.Mockito.never())
                .durableJobRevived(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    @DisplayName("enqueueExists：WHERE 限定 money 的 job_type 集合，不碰 platform 的任务行")
    void existsScanNarrowedByJobType() {
        db.enqueueExists(true);
        assertThat(repository.enqueueExists("CHANNEL_QUERY_PAYMENT:abc")).isTrue();

        db.enqueueExists(false);
        assertThat(repository.enqueueExists("CHANNEL_QUERY_PAYMENT:abc")).isFalse();

        assertThat(db.lastSql()).containsIgnoringCase("exists");
        assertThat(db.lastSql()).containsIgnoringCase("`job_type` in");
        MONEY_TYPES.forEach(type -> assertThat(db.lastBindings()).contains(type));
    }

    @Test
    @DisplayName("markFinished：限定 OPEN 状态与 money 类型，0 行 = 其他 worker 已完成")
    void markFinishedAffectsOpenRowsOnly() {
        db.enqueueUpdateCount(1);
        assertThat(repository.markFinished(PublicId.random(), T0.plusSeconds(60))).isTrue();

        db.enqueueUpdateCount(0);
        assertThat(repository.markFinished(PublicId.random(), T0.plusSeconds(60))).isFalse();
        assertThat(db.wherePart()).contains("`state` in (?, ?, ?)");
    }

    @Test
    @DisplayName("markFailed：重试预算内转 RETRY 并推进 attempts；0 行返回 false")
    void markFailedSchedulesRetryWithinBudget() {
        Field<?>[] columns = {field(name("attempts"), Object.class), field(name("max_attempts"), Object.class)};
        db.enqueueRows(columns, new Object[] {1, 8});
        db.enqueueUpdateCount(1);

        boolean handled = repository.markFailed(PublicId.random(), "渠道超时", T0.plusSeconds(120));

        assertThat(handled).isTrue();
        RecordingDatabase.Executed update = db.executed().stream()
                .filter(statement -> statement.normalised().startsWith("update"))
                .findFirst().orElseThrow();
        assertThat(update.sql()).containsIgnoringCase("`state` = ?");
        assertThat(update.bindings()).as("RETRY 态 + attempts 递增 + 退避时刻").contains("RETRY", 2);
    }

    @Test
    @DisplayName("markFailed：attempts+1 达到 max_attempts 时置 FAILED（转人工/死信通道）")
    void markFailedExhaustedBudgetMarksTerminal() {
        Field<?>[] columns = {field(name("attempts"), Object.class), field(name("max_attempts"), Object.class)};
        db.enqueueRows(columns, new Object[] {7, 8});
        db.enqueueUpdateCount(1);

        repository.markFailed(PublicId.random(), "重试耗尽", T0.plusSeconds(120));

        RecordingDatabase.Executed update = db.executed().stream()
                .filter(statement -> statement.normalised().startsWith("update"))
                .findFirst().orElseThrow();
        assertThat(update.bindings()).contains("FAILED");
    }

    @Test
    @DisplayName("租户约束：任务必须归属具体租户，聚合构造已校验（0/负租户进不来）")
    void jobRequiresTenant() {
        var thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> new DurableJobPort.DurableJob(PublicId.random(),
                        DurableJobPort.Kind.CLOSE_EXPIRED_PAYMENT, "k", 0, PublicId.random(), T0, 0, null),
                IllegalArgumentException.class);
        assertThat(thrown).isNotNull();
    }

    @Test
    @DisplayName("claimDue：SELECT ... FOR UPDATE SKIP LOCKED 圈住到期的 money 任务，租约靠条件 UPDATE 抢")
    void claimSelectsSkipLockedAndWritesLease() {
        PublicId jobId = PublicId.random();
        PublicId subjectId = PublicId.random();
        Field<?>[] columns = {field(name("id"), byte[].class), field(name("job_type"), String.class),
                field(name("business_key"), String.class), field(name("tenant_id"), Long.class),
                field(name("payload_ciphertext"), byte[].class), field(name("params_json"), String.class),
                field(name("run_after"), Object.class),
                field(name("attempts"), Integer.class), field(name("trace_id"), String.class)};
        db.enqueueRows(columns, new Object[] {MoneyValues.bytes(jobId), "CHANNEL_CREATE_PAYMENT",
                "CHANNEL_CREATE_PAYMENT:" + subjectId, TENANT, MoneyValues.bytes(subjectId), null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), 0, "trace-c"});
        db.enqueueUpdateCount(1);

        List<DurableJobPort.DurableJob> claimed = repository.claimDue(DurableJobPort.Kind.CHANNEL_CREATE_PAYMENT,
                "worker-1", T0, 5, java.time.Duration.ofSeconds(60));

        assertThat(claimed).singleElement().satisfies(job -> {
            assertThat(job.jobId()).isEqualTo(jobId);
            assertThat(job.subjectId()).isEqualTo(subjectId);
            assertThat(job.tenantId()).isEqualTo(TENANT);
            assertThat(job.kind()).isEqualTo(DurableJobPort.Kind.CHANNEL_CREATE_PAYMENT);
            assertThat(job.runAfter()).isEqualTo(T0);
            assertThat(job.traceId()).isEqualTo("trace-c");
        });
        RecordingDatabase.Executed select = db.executed().get(0);
        assertThat(select.normalised())
                .as("并发 worker 各领一批：不排队等待，也不重复领同一行")
                .contains("for update").contains("skip locked")
                .contains("`job_type` = ?").contains("`run_after` <= ?");
        assertThat(select.bindings()).contains("CHANNEL_CREATE_PAYMENT");
        RecordingDatabase.Executed update = db.executed().get(1);
        assertThat(update.normalised()).contains("`lease_owner`").contains("`lease_until`");
        assertThat(update.bindings()).contains("RUNNING", "worker-1");
        assertThat(update.wherePart()).as("抢租约必须带可领取态谓词，不能只按 id 改")
                .contains("`state`").contains("`lease_until`");
    }

    @Test
    @DisplayName("claimDue：条件更新 0 行（被别人抢先）时不返回该任务")
    void claimYieldsToConcurrentWorker() {
        PublicId jobId = PublicId.random();
        Field<?>[] columns = {field(name("id"), byte[].class), field(name("job_type"), String.class),
                field(name("business_key"), String.class), field(name("tenant_id"), Long.class),
                field(name("payload_ciphertext"), byte[].class), field(name("params_json"), String.class),
                field(name("run_after"), Object.class),
                field(name("attempts"), Integer.class), field(name("trace_id"), String.class)};
        db.enqueueRows(columns, new Object[] {MoneyValues.bytes(jobId), "CHANNEL_QUERY_PAYMENT",
                "CHANNEL_QUERY_PAYMENT:" + PublicId.random(), TENANT, MoneyValues.bytes(PublicId.random()), null,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), 0, null});
        db.enqueueUpdateCount(0);

        assertThat(repository.claimDue(DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT, "worker-1", T0, 5,
                java.time.Duration.ofSeconds(60))).isEmpty();
    }

    @Test
    @DisplayName("claimDue 参数守卫：署名/批次/租约任一无效就直接拒绝，不带病去抢锁")
    void claimRejectsMeaninglessParameters() {
        assertThatThrownBy(() -> repository.claimDue(DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT, " ", T0, 5,
                java.time.Duration.ofSeconds(60))).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> repository.claimDue(DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT, "w", T0, 0,
                java.time.Duration.ofSeconds(60))).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> repository.claimDue(DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT, "w", T0, 5,
                java.time.Duration.ZERO)).isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("markFinished/markFailed 都放租约：终态与 RETRY 行不该还像在被执行")
    void terminalWritesReleaseTheLease() {
        db.enqueueUpdateCount(1);
        repository.markFinished(PublicId.random(), T0.plusSeconds(60));
        assertThat(db.lastSql()).contains("lease_until");

        Field<?>[] columns = {field(name("attempts"), Object.class), field(name("max_attempts"), Object.class)};
        db.enqueueRows(columns, new Object[] {1, 8});
        db.enqueueUpdateCount(1);
        repository.markFailed(PublicId.random(), "渠道超时", T0.plusSeconds(120));
        assertThat(db.lastSql()).contains("lease_until");
    }

    private DurableJobPort.DurableJob newJob() {
        return DurableJobPort.DurableJob.immediate(PublicId.random(), DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT,
                TENANT, PublicId.random(), T0, "trace-x");
    }
}
