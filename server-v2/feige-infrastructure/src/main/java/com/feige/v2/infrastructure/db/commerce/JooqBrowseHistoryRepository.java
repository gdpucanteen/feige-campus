package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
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
                : predicate.and(cursorCondition(cursor));
        List<Record> fetched = dsl.select().from(TABLE)
                .where(condition)
                .orderBy(LAST_AT.desc(), ID.desc())
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, r -> java.time.temporal.ChronoUnit.MICROS.between(
                java.time.Instant.EPOCH, r.lastAt()) + "|" + r.id().value());
    }

    /** 倒序复合键集：同一次访问时间可能有多行，ID 是唯一的第二排序键。 */
    private static Condition cursorCondition(String cursor) {
        String[] parts = cursor.split("\\|", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("非法足迹游标");
        }
        try {
            long epochMicros = Long.parseLong(parts[0]);
            long seconds = Math.floorDiv(epochMicros, 1_000_000L);
            int nanos = (int) Math.floorMod(epochMicros, 1_000_000L) * 1_000;
            LocalDateTime lastAt = utc(java.time.Instant.ofEpochSecond(seconds, nanos));
            byte[] id = UuidBytes.toBytes(PublicId.parse(parts[1]).uuid());
            return LAST_AT.lt(lastAt).or(LAST_AT.eq(lastAt).and(ID.lt(id)));
        } catch (IllegalArgumentException | java.time.DateTimeException ex) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("非法足迹游标");
        }
    }

    @Override
    public int clearAll(PublicId userId, long tenantId) {
        return dsl.deleteFrom(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(USER_ID.eq(bytes(userId)))
                .execute();
    }

    @Override
    public boolean remove(long tenantId, PublicId userId, PublicId listingId) {
        return dsl.deleteFrom(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(USER_ID.eq(bytes(userId)))
                .and(LISTING_ID.eq(bytes(listingId)))
                .execute() > 0;
    }

    /**
     * MySQL DATETIME 走 JDBC 读回来可能是 {@link java.sql.Timestamp}，也可能是 LocalDateTime，
     * map 里的列是按名字取值、没有列类型可依，所以两种都要接，否则真实库分页直接 CCE 500。
     */
    private static java.time.Instant readInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime local) {
            return local.toInstant(java.time.ZoneOffset.UTC);
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            // 库内时间列按 UTC 声明（见 CommerceValues.utc）：JDBC 给的 Timestamp 只当作 UTC 墙钟，
            // 不能走 Timestamp.toInstant()，那会再叠一层 JVM 时区偏移
            return timestamp.toLocalDateTime().toInstant(java.time.ZoneOffset.UTC);
        }
        if (value instanceof java.time.Instant instant) {
            return instant;
        }
        throw com.feige.v2.kernel.error.ErrorCode.INTERNAL_ERROR.of(
                "无法解析 browse_history 时间列: " + value.getClass().getName());
    }

    private Record map(org.jooq.Record row) {
        return new Record(
                id(row.get(ID)),
                id(row.get(LISTING_ID)),
                readInstant(row.get(FIRST_AT)),
                readInstant(row.get(LAST_AT)));
    }
}
