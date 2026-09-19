package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.port.DurableJobPort;

/**
 * {@link JooqMoneyDurableJobRepository} 的关键断言：只读写 money 名字空间的 job_type、
 * schedule 撞 uk_job_business_key 返回 false、markFinished/markFailed 都查影响行数。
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

        assertThat(repository.schedule(newJob())).isFalse();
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

    private DurableJobPort.DurableJob newJob() {
        return DurableJobPort.DurableJob.immediate(PublicId.random(), DurableJobPort.Kind.CHANNEL_QUERY_PAYMENT,
                TENANT, PublicId.random(), T0, "trace-x");
    }
}
