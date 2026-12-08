package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqConversationParticipantPrefRepositoryTest {

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqConversationParticipantPrefRepository repository =
            new JooqConversationParticipantPrefRepository(db.dsl());

    @Test
    void preferenceUpsertsBindRequiredUpdatedAtForNewRowsAndOnConflictUpdatesOnlyTargetColumn() {
        Instant pinnedAt = Instant.parse("2026-11-29T10:15:30Z");
        repository.setPinnedAt(PublicId.random(), PublicId.random(), 7641L, pinnedAt);

        String pinSql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(pinSql).contains("`updated_at`").contains("on duplicate key update");
        assertThat(db.lastBindings()).contains(LocalDateTime.ofInstant(pinnedAt, ZoneOffset.UTC));

        Instant mutedUntil = Instant.parse("2099-12-31T23:59:59Z");
        repository.setMutedUntil(PublicId.random(), PublicId.random(), 7641L, mutedUntil);

        String muteSql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(muteSql).contains("`updated_at`").contains("on duplicate key update");
        assertThat(db.lastBindings()).contains(LocalDateTime.ofInstant(mutedUntil, ZoneOffset.UTC));
    }
}
