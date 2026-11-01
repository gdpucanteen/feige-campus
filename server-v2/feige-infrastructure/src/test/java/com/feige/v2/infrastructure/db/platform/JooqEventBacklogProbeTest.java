package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.platform.event.OutboxState;
import com.feige.v2.platform.jobs.DurableJob;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqEventBacklogProbe} 的语句形状断言（W5-5）：四组积压聚合的
 * 表名/状态谓词/分组键。状态值在绑定参数里（jOOQ 参数化渲染），时间统一 UTC Instant。
 */
class JooqEventBacklogProbeTest {

    private static final Instant T0 = Instant.parse("2026-09-20T02:00:00Z");

    private static final Field<String> EVENT_TYPE = field(name("event_type"), String.class);
    private static final Field<Integer> CNT = field(name("cnt"), Integer.class);

    private RecordingDatabase db;
    private JooqEventBacklogProbe probe;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        probe = new JooqEventBacklogProbe(db.dsl(), () -> T0, new NoJobs());
    }

    /** 停滞口径委托 {@code countStalled}，本类不测它的 SQL（语句形状由 JooqDurableJobRepositoryTest 钉）。 */
    private static final class NoJobs implements com.feige.v2.platform.port.DurableJobRepository {
        @Override public boolean appendIfAbsent(DurableJob job) { return false; }
        @Override public java.util.List<DurableJob> claimDue(String jobType, String workerId,
                Instant now, int limit, java.time.Duration lease) { return List.of(); }
        @Override public boolean update(DurableJob job, long expectedVersion) { return false; }
        @Override public java.util.Optional<DurableJob> findByBusinessKey(String jobType, String businessKey) {
            return java.util.Optional.empty();
        }
        @Override public long countStalled(Instant now) { return 0L; }
    }

    @Test
    @DisplayName("outbox 积压 = 全部未投递状态，含可被重新抢占的 FAILED（绑定值）")
    void outboxPendingGroupsByEventType() {
        db.enqueueRows(new Field<?>[] {EVENT_TYPE, CNT},
                new Object[] {"payment.succeeded", 12});

        Map<String, Long> result = probe.outboxPendingByEventType();

        assertThat(result).containsEntry("payment.succeeded", 12L);
        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `outbox_event`");
        // 列名也进断言：outbox 的状态列是 status（inbox/死信/durable_job 才是 state），
        // 写错不会让假 DSL 报错，只会让真进程每 15 秒抛一次 BadSqlGrammar。
        assertThat(sql).contains("where `status` in " + placeholders(undeliveredOutboxStates().size()));
        assertThat(sql).contains("group by `event_type`");
        assertThat(db.lastBindings()).contains("PENDING", "PUBLISHING", "FAILED");
    }

    @Test
    @DisplayName("最老未投递年龄：min(created_at) 单行聚合，Timestamp 按瞬时值换算，空表返回 0")
    void oldestPendingSeconds() {
        // 真驱动给 DATETIME(6) 的是 java.sql.Timestamp；替身必须照此形状喂，
        // 否则测的是"jOOQ 恰好愿意怎么转"而不是真库回来的那个值。
        db.enqueueRows(new Field<?>[] {field(name("min(`created_at`)"), Object.class)},
                new Object[] {java.sql.Timestamp.from(T0.minusSeconds(90))});

        assertThat(probe.outboxOldestPendingSeconds()).isEqualTo(90);

        String oldestSql = db.lastSql().toLowerCase();
        assertThat(oldestSql).contains("from `outbox_event`");
        assertThat(oldestSql).contains("min(`created_at`)");
        assertThat(oldestSql).contains("where `status` in " + placeholders(undeliveredOutboxStates().size()));
        assertThat(oldestSql).doesNotContain("`create_time`");

        db.enqueueRows(new Field<?>[] {field(name("min(`created_at`)"), Object.class)});
        assertThat(probe.outboxOldestPendingSeconds()).isZero();
    }

    /**
     * 口径向枚举本身要，不手抄字面量：给 {@code OutboxState} 加一个非终态状态，
     * 探针的绑定值集合必须自动跟着变——否则新状态一上线就从两条 RPO 指标上隐形，
     * 而这正是本轮那条 FAILED 的画法（claim 查询会重新抢占它，探针却不数它）。
     */
    @Test
    @DisplayName("outbox 状态谓词的取值集合 == OutboxState 的全部非终态（新增状态不会漏）")
    void outboxStatePredicateCoversEveryNonTerminalState() {
        db.enqueueRows(new Field<?>[] {EVENT_TYPE, CNT});
        probe.outboxPendingByEventType();

        assertThat(List.of(db.lastBindings())).containsExactlyInAnyOrderElementsOf(undeliveredOutboxStates());
        // 终态不得进谓词：PUBLISHED 是已投递、DEAD 走死信台账，两者都不是积压
        assertThat(java.util.Arrays.stream(OutboxState.values())
                .filter(OutboxState::terminal).map(Enum::name).toList())
                .containsExactlyInAnyOrder("PUBLISHED", "DEAD");
    }

    @Test
    @DisplayName("inbox 未收敛计数排除 PROCESSED")
    void inboxCountsNonProcessed() {
        db.enqueueRows(new Field<?>[] {field(name("cnt"), Long.class)}, new Object[] {4L});

        assertThat(probe.inboxUnprocessed()).isEqualTo(4L);
        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `inbox_event`");
        assertThat(sql).contains("<>");
        assertThat(db.lastBindings()).contains("PROCESSED");
    }

    @Test
    @DisplayName("死信只统计 OPEN，按事件类型分组")
    void deadLetterCountsOpenOnly() {
        db.enqueueRows(new Field<?>[] {EVENT_TYPE, CNT},
                new Object[] {"secondhand.shipped", 2});

        Map<String, Long> result = probe.deadLetterOpenByEventType();

        assertThat(result).containsEntry("secondhand.shipped", 2L);
        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `dead_letter_event`");
        assertThat(db.lastBindings()).contains("OPEN");
    }

    @Test
    @DisplayName("durable_job 按 job_type × state 双键分组，且只数未收敛状态")
    void durableJobsGroupedByTypeAndState() {
        db.enqueueRows(new Field<?>[] {field(name("job_type"), String.class),
                        field(name("state"), String.class), CNT},
                new Object[] {"CHANNEL_REFUND", "RETRY", 5});

        Map<String, Long> result = probe.durableJobsByTypeAndState();

        assertThat(result).containsEntry("CHANNEL_REFUND:RETRY", 5L);
        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `durable_job`");
        assertThat(sql).contains("group by");
        // 没有状态谓词时，这条聚合读的是"累计开过多少任务"而不是"现在有多少待办"：
        // SUCCEEDED 行按 V5 的保留口径要留 400 天，15 秒一次的整表 GROUP BY 只会越来越慢。
        assertThat(sql).contains("where `state` in " + placeholders(openJobStates().size()));
    }

    @Test
    @DisplayName("durable_job 状态谓词 == 全部状态减去 SUCCEEDED（FAILED/BLOCKED 仍要可见）")
    void durableJobStatePredicateExcludesOnlySucceeded() {
        probe.durableJobsByTypeAndState();

        assertThat(List.of(db.lastBindings())).containsExactlyInAnyOrderElementsOf(openJobStates());
    }


/** 谓词形状里不能写死占位符个数：那等于把"今天的枚举有几档"钉进测试，
 * 新增状态时先红的是尺子而不是代码。 */
private static String placeholders(int n) {
    return "(" + "?, ".repeat(n - 1) + "?)";
}

private static List<String> undeliveredOutboxStates() {
    return java.util.Arrays.stream(OutboxState.values())
            .filter(state -> !state.terminal())
            .map(Enum::name)
            .toList();
}

private static List<String> openJobStates() {
    return java.util.Arrays.stream(DurableJob.State.values())
            .filter(state -> state != DurableJob.State.SUCCEEDED)
            .map(Enum::name)
            .toList();
}
}
