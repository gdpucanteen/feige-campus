package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import com.feige.v2.platform.event.InboxEvent;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqInboxRepository} 的语句形状断言：登记走显式 1062（INSERT IGNORE 会把真 bug
 * 伪装成"已处理"）、推进是带 {@code state <> 'PROCESSED'} 的 CAS、读用显式类型化投影。
 */
class JooqInboxRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> CONSUMER_GROUP = field(name("consumer_group"), String.class);
    private static final Field<String> EVENT_TYPE = field(name("event_type"), String.class);
    private static final Field<String> PAYLOAD_HASH = field(name("payload_hash"), String.class);
    private static final Field<String> AGGREGATE_TYPE = field(name("aggregate_type"), String.class);
    private static final Field<String> AGGREGATE_ID = field(name("aggregate_id"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<LocalDateTime> PROCESSED_AT = field(name("processed_at"), LocalDateTime.class);
    private static final Field<String> RESULT_SUMMARY = field(name("result_summary"), String.class);

    /** 仓储投影里的列顺序。 */
    private static final Field<?>[] ROW = {EVENT_ID, CONSUMER_GROUP, EVENT_TYPE, PAYLOAD_HASH, AGGREGATE_TYPE,
            AGGREGATE_ID, STATE, ATTEMPTS, PROCESSED_AT, RESULT_SUMMARY};

    private RecordingDatabase db;
    private JooqInboxRepository repository;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqInboxRepository(db.dsl(), Clock.fixed(T0, ZoneOffset.UTC));
    }

    private static InboxEvent received() {
        return InboxEvent.received("evt-1", "notify", "PAYMENT_CREATED", "hash-1".repeat(4), "payment", "order-1");
    }

    @Test
    @DisplayName("insertIfAbsent 满列登记：first_seen_at 用注入时钟，聚合三列以 '-' 占位（域无读取入口），1062 才返回 false")
    void insertAbsentThenDuplicate() {
        assertThat(repository.insertIfAbsent(received())).isTrue();
        assertThat(db.lastSql()).startsWithIgnoringCase("insert into `inbox_event`");
        assertThat(db.lastBindings()).as("聚合三列以 '-' 占位（域无读取入口）")
                .startsWith("evt-1", "notify", "PAYMENT_CREATED", "payment", "order-1");
        assertThat(db.lastBindings()).contains("hash-1hash-1hash-1hash-1", "RECEIVED");

        db.enqueueDuplicateKey("PRIMARY");
        assertThat(repository.insertIfAbsent(received()))
                .as("(event_id, consumer_group) 唯一键冲突 = 已被其他消费者抢先登记")
                .isFalse();

        db.enqueueFailure(new IllegalStateException("boom"));
        assertThatThrownBy(() -> repository.insertIfAbsent(received()))
                .as("非唯一键冲突必须照抛，绝不能当成重复消费吞掉")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("find 用显式类型化投影，PROCESSED 行回放 markProcessed 恢复 processed_at 与摘要")
    void findRestoresProcessedState() {
        db.enqueueRows(ROW, new Object[] {"evt-1", "notify", "PAYMENT_CREATED", "hash-1hash-1hash-1hash-1", "payment", "order-1",
                "PROCESSED", 2, UTC_T0.plusSeconds(5), "applied to order-1"});

        Optional<InboxEvent> loaded = repository.find("evt-1", "notify");

        assertThat(loaded).isPresent();
        assertThat(loaded.get().alreadyProcessed()).isTrue();
        assertThat(loaded.get().processedAt()).isEqualTo(T0.plusSeconds(5));
        assertThat(loaded.get().resultSummary()).isEqualTo("applied to order-1");
        assertThat(loaded.get().attempts()).isEqualTo(2);
        assertThat(db.lastSql()).doesNotContainIgnoringCase("select *");
        assertThat(db.lastBindings()).contains("evt-1", "notify");
    }

    @Test
    @DisplayName("FAILED 行按行内 attempts 恢复；无行返回 empty")
    void findFailedKeepsAttempts() {
        db.enqueueRows(ROW, new Object[] {"evt-1", "notify", "PAYMENT_CREATED", "hash-1hash-1hash-1hash-1", "payment", "order-1",
                "FAILED", 3, null, "IllegalStateException"});
        assertThat(repository.find("evt-1", "notify").orElseThrow().attempts()).isEqualTo(3);

        assertThat(repository.find("evt-404", "notify")).isEmpty();
    }

    @Test
    @DisplayName("update 是 CAS：谓词带 state <> 'PROCESSED' 与 attempts 同源锚，0 行返回 false")
    void updateCasPredicate() {
        InboxEvent event = received().markProcessed("ok", T0.plusSeconds(1));

        assertThat(repository.update(event, 0)).isTrue();
        assertThat(db.wherePart()).contains("`event_id` = ?").contains("`consumer_group` = ?");
        assertThat(db.wherePart()).contains("`state` <> ?");
        // 乐观锁锚是 attempts（与行上同源）：first_seen_at 出自仓储 clock、模板 now 更早，CAS 永假
        // ——EventDeliveryIT 实证 PROCESSED 因此永远写不进去，每次重投都重跑处理器。
        assertThat(db.wherePart()).contains("`attempts` = ?");
        assertThat(db.lastBindings()).contains("PROCESSED");
        assertThat(db.setPart()).contains("`state` = ?").contains("`processed_at` = ?");

        db.enqueueUpdateCount(0);
        assertThat(repository.update(event, 0))
                .as("行在本轮开始后才被登记/已是 PROCESSED：本轮不认，必须重读")
                .isFalse();
    }

    @Test
    @DisplayName("超长 result_summary 截断到 512 而不是让写入整体失败")
    void updateTruncatesSummary() {
        InboxEvent event = received().markProcessed("E".repeat(600), T0.plusSeconds(1));

        assertThat(repository.update(event, 0)).isTrue();
        Object[] bindings = db.lastBindings();
        assertThat(bindings).anyMatch(value -> value instanceof String text
                && text.length() == 512);
    }

    @Test
    @DisplayName("负载哈希不一致由领域拒绝（防重放篡改），仓储不掺和判定")
    void replayTamperDetectedByDomain() {
        InboxEvent event = received();
        assertThatThrownBy(() -> event.assertSamePayload("different".repeat(4)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .hasMessageContaining("负载哈希不一致");
        assertThat(new String(event.payloadHash().getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("hash-1hash-1hash-1hash-1");
    }

    @Test
    @DisplayName("resetForReplay（W5-4）：FAILED/RECEIVED 回 RECEIVED、attempts 归零、清 processed_at 与摘要；PROCESSED 行永不改写")
    void resetForReplayRewindsOnlyNonProcessed() {
        assertThat(repository.resetForReplay("evt-1", "notify")).isTrue();
        assertThat(db.setPart()).contains("`state` = ?", "`attempts` = ?")
                .contains("`processed_at` = ?", "`result_summary` = ?");
        assertThat(db.wherePart()).contains("`event_id` = ?", "`consumer_group` = ?")
                .contains("`state` <> ?");
        assertThat(db.lastBindings()).contains("RECEIVED", 0, "PROCESSED");

        db.enqueueUpdateCount(0);
        assertThat(repository.resetForReplay("evt-1", "notify"))
                .as("行不存在或已 PROCESSED：无行可重置")
                .isFalse();
    }
}
