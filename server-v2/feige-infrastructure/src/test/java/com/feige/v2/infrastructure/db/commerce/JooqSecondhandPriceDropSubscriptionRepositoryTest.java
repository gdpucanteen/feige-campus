package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqSecondhandPriceDropSubscriptionRepositoryTest {
    private static final Instant NOW = Instant.parse("2026-12-05T03:44:30.123456Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSecondhandPriceDropSubscriptionRepository repository =
            new JooqSecondhandPriceDropSubscriptionRepository(db.dsl());

    @Test
    void dueUsesUtcDatetimeLiteralAndStableDueOrdering() {
        repository.due(NOW, 100);

        String sql = db.lastSql().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        assertThat(sql).contains("`next_check_at` <= cast(? as datetime(6))")
                .contains("order by `next_check_at`, `id`")
                .contains("limit ?");
        assertThat(db.lastBindings()).containsExactly("2026-12-05 03:44:30.123456", 100L);
    }
}
