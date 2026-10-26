package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.BrowseHistoryRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code browse_history}（V117）的 jOOQ 仓储。
 *
 * <p>upsert 用 INSERT ... ON DUPLICATE KEY UPDATE：首次 first_at=last_at=now；
 * 再次访问只推进 last_at。(user_id, listing_id) 唯一约束兜底。
 */
public final class JooqBrowseHistoryRepository implements BrowseHistoryRepository {

    private static final Table<?> TABLE = table(name("browse_history"));
    private static final Field<byte[]> ID = field(name("browse_history", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("browse_history", "tenant_id"), Long.class);
    private static final Field<byte[]> USER_ID = field(name("browse_history", "user_id"), byte[].class);
    private static final Field<byte[]> LISTING_ID = field(name("browse_history", "listing_id"), byte[].class);
    private static final Field<LocalDateTime> FIRST_AT = field(name("browse_history", "first_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> LAST_AT = field(name("browse_history", "last_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqBrowseHistoryRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void record(long tenantId, PublicId userId, PublicId listingId, java.time.Instant now) {
        LocalDateTime utc = utc(now);
        dsl.insertInto(TABLE)
                .set(ID, bytes(PublicId.random()))
                .set(TENANT_ID, tenantId)
                .set(USER_ID, bytes(userId))
                .set(LISTING_ID, bytes(listingId))
                .set(FIRST_AT, utc)
                .set(LAST_AT, utc)
                .onDuplicateKeyUpdate()
                .set(LAST_AT, utc)
                .execute();
    }

    @Override
    public CursorPage<Record> pageByUser(PublicId userId, long tenantId, String cursor, int limit) {
        Condition predicate = TENANT_ID.eq(tenantId).and(USER_ID.eq(bytes(userId)));
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<Record> fetched = dsl.select().from(TABLE)
                .where(condition)
                .orderBy(ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, r -> r.id().value());
    }

    @Override
    public int clearAll(PublicId userId, long tenantId) {
        return dsl.deleteFrom(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(USER_ID.eq(bytes(userId)))
                .execute();
    }

    private Record map(org.jooq.Record row) {
        return new Record(
                id(row.get(ID)),
                id(row.get(LISTING_ID)),
                instant(row.get(FIRST_AT)),
                instant(row.get(LAST_AT)));
    }
}
