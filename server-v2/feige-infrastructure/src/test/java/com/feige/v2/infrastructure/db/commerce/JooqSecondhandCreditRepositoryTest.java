package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;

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
}
