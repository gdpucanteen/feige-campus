package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;

import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqSecondhandCreditRepositoryTest {

    private static final Field<byte[]> ID = DSL.field(DSL.name("id"), byte[].class);
    private static final Field<Long> TENANT = DSL.field(DSL.name("tenant_id"), Long.class);
    private static final Field<byte[]> USER = DSL.field(DSL.name("user_id"), byte[].class);
    private static final Field<Integer> DELTA = DSL.field(DSL.name("delta"), Integer.class);
    private static final Field<String> REASON = DSL.field(DSL.name("reason_code"), String.class);
    private static final Field<String> SOURCE_TYPE = DSL.field(DSL.name("source_type"), String.class);
    private static final Field<String> SOURCE_REF = DSL.field(DSL.name("source_ref"), String.class);
    private static final Field<String> DEDUPE = DSL.field(DSL.name("dedupe_key"), String.class);
    private static final Field<Integer> RULE_VERSION = DSL.field(DSL.name("rule_version"), Integer.class);
    private static final Field<LocalDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> APPLIED_AT = DSL.field(DSL.name("applied_at"), LocalDateTime.class);
    private static final Field<Integer> SCORE_VALUE = DSL.field(DSL.name("score"), Integer.class);
    private static final Field<Long> SCORE_VERSION = DSL.field(DSL.name("version"), Long.class);
    private static final Field<LocalDateTime> SCORE_UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);
    private static final Instant FIRST = Instant.parse("2026-09-30T08:00:00Z");
    private static final Instant SECOND = Instant.parse("2026-10-01T08:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandCreditRepository repository = new JooqSecondhandCreditRepository(db.dsl());

    @Test
    @DisplayName("信用事件列表同时按租户和用户过滤，并按发生时间稳定排序")
    void eventsAreTenantAndUserScoped() {
        PublicId userId = PublicId.random();
        PublicId firstId = PublicId.random();
        PublicId secondId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ID, TENANT, USER, DELTA, REASON, SOURCE_TYPE, SOURCE_REF, DEDUPE,
                        RULE_VERSION, CREATED_AT},
                new Object[] {UuidBytes.toBytes(firstId.uuid()), 71L, UuidBytes.toBytes(userId.uuid()), 2,
                        "TRADE_COMPLETED", "ORDER", "order-1", "trade:order-1:user-1", 1,
                        LocalDateTime.ofInstant(FIRST, java.time.ZoneOffset.UTC)},
                new Object[] {UuidBytes.toBytes(secondId.uuid()), 71L, UuidBytes.toBytes(userId.uuid()), -5,
                        "ARBITRATION_LOSS", "ORDER", "order-2", "arbitration:order-2:user-1", 1,
                        LocalDateTime.ofInstant(SECOND, java.time.ZoneOffset.UTC)});

        var events = repository.findEvents(71L, userId);

        assertThat(events).hasSize(2);
        assertThat(events.get(0).eventId()).isEqualTo(firstId);
        assertThat(events.get(0).userId()).isEqualTo(userId);
        assertThat(events.get(0).delta()).isEqualTo(2);
        assertThat(events.get(1).reasonCode()).isEqualTo("ARBITRATION_LOSS");
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).contains("from `secondhand_credit_event`")
                .contains("`tenant_id` = ?").contains("`user_id` = ?")
                .contains("order by");
        assertThat(db.lastBindings()[0]).isEqualTo(71L);
        assertThat(db.lastBindings()[1]).isEqualTo(UuidBytes.toBytes(userId.uuid()));
    }

    @Test
    @DisplayName("新事件以待应用状态登记；重复 pending 事件当前读库中事实，已完成重放跳过")
    void beginTracksPendingAndAppliedEvents() {
        PublicId userId = PublicId.random();
        var event = event(userId, "trade:1");
        db.enqueueUpdateCount(1);
        assertThat(repository.begin(event)).contains(event);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("insert into `secondhand_credit_event`")
                .doesNotContain("applied_at");

        db.enqueueDuplicateKey("uk_credit_event_dedupe");
        db.enqueueRows(eventFields(), pendingEventRow(event));
        assertThat(repository.begin(event)).contains(event);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("for update", "`dedupe_key` = ?");

        db.enqueueDuplicateKey("uk_credit_event_dedupe");
        db.enqueueRows(eventFields(), appliedEventRow(event));
        assertThat(repository.begin(event)).isEmpty();
    }

    @Test
    @DisplayName("完成事件只更新 applied_at IS NULL 的行，分值当前读显式 for update")
    void completionAndScoreReadUseTransactionalPredicates() {
        PublicId userId = PublicId.random();
        var event = event(userId, "trade:2");
        db.enqueueUpdateCount(1);
        assertThat(repository.markApplied(71L, event.dedupeKey(), SECOND)).isTrue();
        assertThat(db.setPart()).contains("`applied_at` = ?");
        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`dedupe_key` = ?", "`applied_at` is null");

        db.enqueueRows(new Field<?>[] {SCORE_VALUE, SCORE_VERSION, SCORE_UPDATED_AT},
                new Object[] {98, 4L, LocalDateTime.ofInstant(FIRST, java.time.ZoneOffset.UTC)});
        assertThat(repository.findForUpdate(71L, userId)).isPresent();
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("for update");
    }

    private static SecondhandCreditRepository.Event event(PublicId userId, String dedupe) {
        return new SecondhandCreditRepository.Event(PublicId.random(), 71L, userId, 2,
                "TRADE_COMPLETED", "ORDER", dedupe, dedupe, 1, FIRST);
    }

    private static Field<?>[] eventFields() {
        return new Field<?>[] {ID, TENANT, USER, DELTA, REASON, SOURCE_TYPE, SOURCE_REF, DEDUPE,
                RULE_VERSION, CREATED_AT, APPLIED_AT};
    }

    private static Object[] pendingEventRow(SecondhandCreditRepository.Event event) {
        Object[] row = eventRow(event);
        row[row.length - 1] = null;
        return row;
    }

    private static Object[] appliedEventRow(SecondhandCreditRepository.Event event) {
        return eventRow(event);
    }

    private static Object[] eventRow(SecondhandCreditRepository.Event event) {
        return new Object[] {UuidBytes.toBytes(event.eventId().uuid()), event.tenantId(),
                UuidBytes.toBytes(event.userId().uuid()), event.delta(), event.reasonCode(),
                event.sourceType(), event.sourceRef(), event.dedupeKey(), event.ruleVersion(),
                LocalDateTime.ofInstant(event.occurredAt(), java.time.ZoneOffset.UTC),
                LocalDateTime.ofInstant(SECOND, java.time.ZoneOffset.UTC)};
    }
}
