package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.feige.v2.commerce.port.SellerFollowRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code seller_follow}（V117）的 jOOQ 仓储。
 *
 * <p>uk_seller_follow_tenant_pair (tenant_id, follower_id, seller_id) 兜底幂等：重复关注 INSERT 撞唯一键，
 * 应用层按"返回已关注"收口。取关硬删行。
 */
public final class JooqSellerFollowRepository implements SellerFollowRepository {

    private static final Table<?> TABLE = table(name("seller_follow"));
    private static final Field<byte[]> ID = field(name("seller_follow", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("seller_follow", "tenant_id"), Long.class);
    private static final Field<byte[]> FOLLOWER_ID = field(name("seller_follow", "follower_id"), byte[].class);
    private static final Field<byte[]> SELLER_ID = field(name("seller_follow", "seller_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("seller_follow", "created_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSellerFollowRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Record upsert(long tenantId, PublicId followerId, PublicId sellerId, java.time.Instant now) {
        PublicId rowId = PublicId.random();
        try {
            dsl.insertInto(TABLE)
                    .set(ID, bytes(rowId))
                    .set(TENANT_ID, tenantId)
                    .set(FOLLOWER_ID, bytes(followerId))
                    .set(SELLER_ID, bytes(sellerId))
                    .set(CREATED_AT, utc(now))
                    .execute();
            return new Record(rowId, tenantId, followerId, sellerId, now);
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 并发重复关注：取回已存在行
            return find(tenantId, followerId, sellerId)
                    .orElseThrow(() -> ex);
        }
    }

    @Override
    public boolean remove(long tenantId, PublicId followerId, PublicId sellerId) {
        return dsl.deleteFrom(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(FOLLOWER_ID.eq(bytes(followerId)))
                .and(SELLER_ID.eq(bytes(sellerId)))
                .execute() > 0;
    }

    @Override
    public Optional<Record> find(long tenantId, PublicId followerId, PublicId sellerId) {
        return dsl.select().from(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(FOLLOWER_ID.eq(bytes(followerId)))
                .and(SELLER_ID.eq(bytes(sellerId)))
                .limit(1)
                .fetchOptional()
                .map(this::map);
    }

    @Override
    public CursorPage<Record> pageByFollower(PublicId followerId, long tenantId, String cursor, int limit) {
        Condition predicate = TENANT_ID.eq(tenantId).and(FOLLOWER_ID.eq(bytes(followerId)));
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
    public Set<PublicId> followedAmong(PublicId followerId, List<PublicId> sellerIds, long tenantId) {
        if (sellerIds == null || sellerIds.isEmpty()) {
            return Set.of();
        }
        byte[][] sellerBytes = sellerIds.stream().map(id -> bytes(id)).toArray(byte[][]::new);
        return dsl.select(SELLER_ID).from(TABLE)
                .where(TENANT_ID.eq(tenantId))
                .and(FOLLOWER_ID.eq(bytes(followerId)))
                .and(SELLER_ID.in(sellerBytes))
                .fetch(SELLER_ID)
                .stream()
                .map(JooqSellerFollowRepository::toPublicId)
                .collect(Collectors.toSet());
    }

    private static PublicId toPublicId(byte[] raw) {
        return PublicId.of(UuidBytes.fromBytes(raw));
    }

    private Record map(org.jooq.Record row) {
        return new Record(
                id(row.get(ID)),
                row.get(TENANT_ID),
                id(row.get(FOLLOWER_ID)),
                id(row.get(SELLER_ID)),
                instant(row.get(CREATED_AT, Object.class)));
    }

    private static Instant instant(Object value) {
        if (value instanceof LocalDateTime localDateTime) {
            return CommerceValues.instant(localDateTime);
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return CommerceValues.instant(timestamp.toLocalDateTime());
        }
        throw new IllegalStateException("seller_follow.created_at returned unsupported JDBC type: "
                + (value == null ? "null" : value.getClass().getName()));
    }
}
