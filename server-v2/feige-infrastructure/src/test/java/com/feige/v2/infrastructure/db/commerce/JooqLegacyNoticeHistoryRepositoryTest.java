package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.commerce.port.LegacyNoticeHistoryRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqLegacyNoticeHistoryRepositoryTest {

    private static final Field<?>[] ROW = {
            field(name("notification", "tenant_id"), Long.class),
            field(name("notification", "recipient_id"), byte[].class),
            field(name("notification", "kind"), String.class),
            field(name("notification", "target_type"), String.class),
            field(name("notification", "target_id"), byte[].class),
            field(name("notification", "created_at"), LocalDateTime.class),
            field(name("notification", "dedupe_key"), String.class)};

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);

    @Test
    void readsOnlyBoundedHistoryForRequestedTenantRecipientAndTargetTuples() {
        var recipient = PublicId.random();
        var targetId = PublicId.random();
        var target = new LegacyNoticeHistoryRepository.NoticeTarget(101, recipient,
                NotificationPort.TARGET_LEGACY_LISTING, "secondhand.legacy.listing", targetId);
        var first = LocalDateTime.of(2026, 12, 1, 0, 0);
        db.enqueueRows(ROW,
                new Object[] {101L, UuidBytes.toBytes(recipient.uuid()), "secondhand.legacy.listing",
                        "legacy_listing", UuidBytes.toBytes(targetId.uuid()), first, "ordinary:1"},
                new Object[] {101L, UuidBytes.toBytes(recipient.uuid()), "secondhand.legacy.listing",
                        "legacy_listing", UuidBytes.toBytes(targetId.uuid()), first.plusHours(168), "ordinary:2"});

        var history = new JooqLegacyNoticeHistoryRepository(db.dsl()).findHistory(java.util.List.of(target));

        assertThat(history.get(target).sentCount()).isEqualTo(2);
        assertThat(history.get(target).firstSentAt()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(history.get(target).lastSentAt()).isEqualTo(Instant.parse("2026-12-08T00:00:00Z"));
        assertThat(db.lastSql().toLowerCase()).contains("from `notification`")
                .contains("`notification`.`tenant_id` = ?").contains("`notification`.`recipient_id` = ?")
                .contains("`notification`.`target_type` = ?").contains("`notification`.`kind` = ?")
                .contains("`notification`.`target_id` = ?");
    }
}
