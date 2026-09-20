package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
        probe = new JooqEventBacklogProbe(db.dsl(), () -> T0);
    }

    @Test
    @DisplayName("outbox 积压按事件类型分组，只统计 PENDING/PUBLISHING（绑定值）")
    void outboxPendingGroupsByEventType() {
        db.enqueueRows(new Field<?>[] {EVENT_TYPE, CNT},
                new Object[] {"payment.succeeded", 12});

        Map<String, Long> result = probe.outboxPendingByEventType();

        assertThat(result).containsEntry("payment.succeeded", 12L);
        String sql = db.lastSql().toLowerCase();
        assertThat(sql).contains("from `outbox_event`");
        assertThat(sql).contains(" in (?, ?)");
        assertThat(sql).contains("group by `event_type`");
        assertThat(db.lastBindings()).contains("PENDING", "PUBLISHING");
    }

    @Test
    @DisplayName("最老未投递年龄：UTC 列换算为 Instant 差值，空行返回 0")
    void oldestPendingSeconds() {
        db.enqueueRows(new Field<?>[] {field(name("create_time"), java.time.LocalDateTime.class)},
                new Object[] {java.time.LocalDateTime.ofInstant(T0.minusSeconds(90), java.time.ZoneOffset.UTC)});

        assertThat(probe.outboxOldestPendingSeconds()).isEqualTo(90);

        db.enqueueRows(new Field<?>[] {field(name("create_time"), java.time.LocalDateTime.class)});
        assertThat(probe.outboxOldestPendingSeconds()).isZero();
        assertThat(db.lastSql().toLowerCase()).contains("from `outbox_event`");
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
    @DisplayName("durable_job 按 job_type × state 双键分组")
    void durableJobsGroupedByTypeAndState() {
        db.enqueueRows(new Field<?>[] {field(name("job_type"), String.class),
                        field(name("state"), String.class), CNT},
                new Object[] {"CHANNEL_REFUND", "RETRY", 5});

        Map<String, Long> result = probe.durableJobsByTypeAndState();

        assertThat(result).containsEntry("CHANNEL_REFUND:RETRY", 5L);
        assertThat(db.lastSql().toLowerCase()).contains("from `durable_job`");
        assertThat(db.lastSql().toLowerCase()).contains("group by");
    }
}
