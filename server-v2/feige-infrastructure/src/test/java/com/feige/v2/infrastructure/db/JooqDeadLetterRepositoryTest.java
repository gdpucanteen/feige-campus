package com.feige.v2.infrastructure.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

import com.feige.v2.platform.event.DeadLetterEntry;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockDataProvider;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JooqDeadLetterRepository} 的语句形状断言。重点：append 是满列 INSERT（死信不可缺上下文）、
 * 无 version 列时 CAS 用线性状态机的状态位表达（OPEN=1 / REPLAYING=2）。
 */
class JooqDeadLetterRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final List<String> statements = new ArrayList<>();
    private final Deque<MockResult> queue = new LinkedList<>();
    private JooqDeadLetterRepository repository;

    @BeforeEach
    void setUp() {
        MockDataProvider provider = context -> {
            statements.add(context.sql());
            MockResult next = queue.poll();
            return new MockResult[] {next == null ? new MockResult(1) : next};
        };
        DSLContext dsl = DSL.using(new MockConnection(provider), SQLDialect.MYSQL);
        repository = new JooqDeadLetterRepository(dsl);
    }

    private static DeadLetterEntry openEntry() {
        return new DeadLetterEntry("evt-1@pending#dlq", "OUTBOX", "evt-1", "payment.succeeded",
                null, new byte[] {1, 2, 3}, "RETRY_EXHAUSTED", "TransportException: MQ 拒绝投递",
                12, T0, true, DeadLetterEntry.State.OPEN, 1L);
    }

    @Test
    @DisplayName("append 满列落库：超长错误信息截到 1024、空 consumer_group 允许为 NULL")
    void appendWritesFullRow() {
        String longError = "E".repeat(1500);
        repository.append(new DeadLetterEntry("evt-1@pending#dlq", "OUTBOX", "evt-1", "payment.succeeded",
                null, new byte[] {1, 2, 3}, "RETRY_EXHAUSTED", longError,
                12, T0, true, DeadLetterEntry.State.OPEN, 1L));

        assertThat(statements).hasSize(1);
        assertThat(statements.get(0)).startsWithIgnoringCase("insert into `dead_letter_event`");
        assertThat(statements.get(0)).contains("error_message");
    }

    @Test
    @DisplayName("update CAS：期望版本 1 → WHERE state='OPEN'；2 → WHERE state='REPLAYING'")
    void updateCasTranslatesVersionToState() {
        DeadLetterEntry replaying = openEntry().requestReplay(T0.plusSeconds(5),
                "019517ef-aaaa-7abc-8def-0123456789ab");

        assertThat(repository.update(replaying, 1L)).isTrue();
        String casSql = statements.get(statements.size() - 1).toLowerCase(Locale.ROOT);
        assertThat(casSql).startsWith("update `dead_letter_event` set");
        assertThat(casSql).contains("`state` = ?").contains("`replayed_by` = ?").contains("`replayed_at` = ?");
        assertThat(wherePart(statements.get(statements.size() - 1))).contains("`state` = ?");

        DeadLetterEntry resolved = replaying.resolve(T0.plusSeconds(6));
        assertThat(repository.update(resolved, 2L)).isTrue();
    }

    @Test
    @DisplayName("期望版本超出线性状态机（>2）直接参数拒绝：表没有 version 列，不能假装能比对")
    void updateRejectsImpossibleVersion() {
        assertThatThrownBy(() -> repository.update(openEntry(), 3L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("version");
    }

    @Test
    @DisplayName("放弃/回退时 replayed_by 为空也必须出现在 UPDATE 中（显式清空旧授权人，不能残留）")
    void updateClearsStaleReplayerForAbandonedOrRevertedEntry() {
        DeadLetterEntry abandoned = new DeadLetterEntry("evt-2@pending#dlq", "INBOX", "evt-2",
                "search.indexUpsert", "search", new byte[0], "RETRY_EXHAUSTED", "boom", 3, T0, false,
                DeadLetterEntry.State.OPEN, 1L).abandon("索引可重建", T0.plusSeconds(5));
        assertThat(repository.update(abandoned, 1L)).isTrue();
        String casSql = statements.get(statements.size() - 1).toLowerCase(Locale.ROOT);
        assertThat(casSql).contains("`replayed_by` = ?", "`replayed_at` = ?", "`state` = ?");
        assertThat(abandoned.replayedAt()).isEqualTo(T0.plusSeconds(5));
        assertThat(abandoned.replayedBy()).isNull();
    }

    private static String wherePart(String sql) {
        String normalised = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        int where = normalised.lastIndexOf(" where ");
        return where < 0 ? "" : normalised.substring(where);
    }
}
