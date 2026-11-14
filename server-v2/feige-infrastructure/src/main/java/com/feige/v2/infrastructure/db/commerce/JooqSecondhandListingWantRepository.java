package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import com.feige.v2.commerce.port.SecondhandListingWantRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@code secondhand_listing_want}（V65）的 jOOQ 仓储：想要事实的唯一落点。
 *
 * <p>幂等与计数：{@code uk_sh_want (tenant_id, listing_id, user_id)} 保证"每 (商品, 用户) 一行"，
 * 并发重复想要只有一条生效（1062 → {@code false}，应用层按"返回当前状态"收口）；
 * 取消想要删行，wantCount 恒由事实推导（{@code COUNT(*)}），不做读改写。
 * 行 ID 用 {@link PublicId#random()}（UUIDv7 即创建序），不参与任何对外语义。
 */
public final class JooqSecondhandListingWantRepository implements SecondhandListingWantRepository {

    private static final Table<?> WANTS = table(name("secondhand_listing_want"));

    private static final Field<byte[]> ID = field(name("secondhand_listing_want", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_listing_want", "tenant_id"), Long.class);
    private static final Field<byte[]> LISTING_ID =
            field(name("secondhand_listing_want", "listing_id"), byte[].class);
    private static final Field<byte[]> USER_ID = field(name("secondhand_listing_want", "user_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("secondhand_listing_want", "created_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandListingWantRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insertWant(long tenantId, PublicId listingId, PublicId userId, java.time.Instant at) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(userId, "userId");
        try {
            dsl.insertInto(WANTS)
                    .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(LISTING_ID, UuidBytes.toBytes(listingId.uuid()))
                    .set(USER_ID, UuidBytes.toBytes(userId.uuid()))
                    .set(CREATED_AT, utc(at))
                    .execute();
        } catch (RuntimeException ex) {
            // 正常 INSERT、错误照抛，只把唯一键冲突（已想要）当成 false：幂等重放不是错误。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean deleteWant(long tenantId, PublicId listingId, PublicId userId) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(userId, "userId");
        return dsl.deleteFrom(WANTS)
                .where(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(USER_ID.eq(UuidBytes.toBytes(userId.uuid())))
                .execute() > 0;
    }

    @Override
    public boolean existsWant(long tenantId, PublicId listingId, PublicId userId) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(userId, "userId");
        return dsl.fetchExists(dsl.selectOne().from(WANTS)
                .where(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(USER_ID.eq(UuidBytes.toBytes(userId.uuid()))));
    }

    @Override
    public long countWant(long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        Long count = dsl.selectCount().from(WANTS)
                .where(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    @Override
    public java.util.List<PublicId> wantUserIds(long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        return dsl.select(USER_ID).from(WANTS)
                .where(TENANT_ID.eq(tenantId))
                .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .orderBy(USER_ID.asc())
                .stream()
                .map(r -> PublicId.of(UuidBytes.fromBytes(r.get(USER_ID, byte[].class))))
                .toList();
    }
}
