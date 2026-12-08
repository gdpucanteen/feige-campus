package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.commerce.port.BrowseHistoryRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqBrowseHistoryRepositoryTest {

    private static final Field<byte[]> ID = DSL.field(DSL.name("browse_history", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = DSL.field(DSL.name("browse_history", "tenant_id"), Long.class);
    private static final Field<byte[]> USER_ID = DSL.field(DSL.name("browse_history", "user_id"), byte[].class);
    private static final Field<byte[]> LISTING_ID = DSL.field(DSL.name("browse_history", "listing_id"), byte[].class);
    private static final Field<LocalDateTime> FIRST_AT = DSL.field(DSL.name("browse_history", "first_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_AT = DSL.field(DSL.name("browse_history", "last_at"), LocalDateTime.class);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqBrowseHistoryRepository repository = new JooqBrowseHistoryRepository(db.dsl());

    @Test
    @DisplayName("足迹按 (last_at,id) 倒序，游标同时携带时间水位与 ID")
    void pageOrdersByLastVisitAndEmitsCompositeCursor() {
        long tenant = 71L;
        PublicId user = PublicId.random();
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId third = PublicId.random();
        Instant latest = Instant.parse("2026-11-20T10:00:00.123456Z");
        Instant middle = Instant.parse("2026-11-20T09:00:00.123456Z");
        Instant oldest = Instant.parse("2026-11-19T09:00:00.123456Z");
        db.enqueueRows(new Field<?>[] {ID, LISTING_ID, FIRST_AT, LAST_AT},
                row(first, oldest, oldest),
                row(second, middle, middle),
                row(third, latest, latest));

        var page = repository.pageByUser(user, tenant, null, 2);

        assertThat(page.items()).extracting(BrowseHistoryRepository.Record::id).containsExactly(first, second);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isNotEqualTo(second.value()).contains("|");
        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).contains("order by `browse_history`.`last_at` desc", "`browse_history`.`id` desc");
        assertThat(sql).contains("limit ?");
        assertThat(db.lastBindings()[0]).isEqualTo(tenant);
        assertThat(db.lastBindings()[1]).isEqualTo(UuidBytes.toBytes(user.uuid()));
    }

    @Test
    @DisplayName("第二页用 last_at 水位与同时间 ID 双谓词，非法游标直接拒绝")
    void secondPageUsesBothCursorKeysAndRejectsMalformedCursor() {
        long tenant = 71L;
        PublicId user = PublicId.random();
        PublicId first = orderedId(1);
        PublicId second = orderedId(2);
        Instant sameTime = Instant.parse("2026-11-20T09:00:00.123456Z");
        db.enqueueRows(new Field<?>[] {ID, LISTING_ID, FIRST_AT, LAST_AT},
                row(first, sameTime, sameTime),
                row(second, sameTime, sameTime));
        var firstPage = repository.pageByUser(user, tenant, null, 1);
        assertThat(firstPage.items()).extracting(BrowseHistoryRepository.Record::id).containsExactly(first);

        // RecordingDatabase 不执行 WHERE，第二页返回的就是这里排的行；要验的是游标谓词与绑定值，
        // 所以排进去的必须是"第一页之后那一行"，不能是另一行无关 id。
        db.enqueueRows(new Field<?>[] {ID, LISTING_ID, FIRST_AT, LAST_AT}, row(second, sameTime, sameTime));
        var secondPage = repository.pageByUser(user, tenant, firstPage.nextCursor(), 1);

        assertThat(secondPage.items()).extracting(BrowseHistoryRepository.Record::id).containsExactly(second);
        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).contains("`last_at` < ?", "`last_at` = ?", "`id` < ?");
        assertThat(db.lastBindings()).contains(LocalDateTime.ofInstant(sameTime, ZoneOffset.UTC),
                UuidBytes.toBytes(first.uuid()));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> repository.pageByUser(user, tenant, "not-a-cursor", 1))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }

    private static PublicId orderedId(long sequence) {
        return new PublicId(new java.util.UUID((1_700_000_000_000L << 16) | 0x7000L,
                0x8000_0000_0000_0000L | sequence));
    }

    private static Object[] row(PublicId id, Instant firstAt, Instant lastAt) {
        return new Object[] {UuidBytes.toBytes(id.uuid()), UuidBytes.toBytes(PublicId.random().uuid()),
                LocalDateTime.ofInstant(firstAt, ZoneOffset.UTC), LocalDateTime.ofInstant(lastAt, ZoneOffset.UTC)};
    }
}
