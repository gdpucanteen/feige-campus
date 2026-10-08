package com.feige.v2.infrastructure.db.social;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.UserRestrict;
import com.feige.v2.social.port.UserRestrictRepository;

import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code user_restrict}（V68）的 jOOQ 仓储，与 {@code JooqUserBlockRepository}（V55）同构。
 *
 * <p>幂等语义：{@code uk_user_restrict_pair (tenant_id, restrictor_id, restricted_id)}——
 * 重复限制的 1062 显式分类为幂等空操作（不用 INSERT IGNORE 掩盖其他冲突）。
 */
public final class JooqUserRestrictRepository implements UserRestrictRepository {

    private static final org.jooq.Table<?> USER_RESTRICT = DSL.table(name("user_restrict"));

    private static final Field<byte[]> ID = field(name("user_restrict", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("user_restrict", "tenant_id"), Long.class);
    private static final Field<byte[]> RESTRICTOR_ID = field(name("user_restrict", "restrictor_id"), byte[].class);
    private static final Field<byte[]> RESTRICTED_ID = field(name("user_restrict", "restricted_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("user_restrict", "created_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, RESTRICTOR_ID, RESTRICTED_ID, CREATED_AT};

    private final DSLContext dsl;

    public JooqUserRestrictRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insertIfNew(UserRestrict restrict) {
        try {
            dsl.insertInto(USER_RESTRICT)
                    .set(ID, UuidBytes.toBytes(restrict.id().uuid()))
                    .set(TENANT_ID, restrict.tenantId())
                    .set(RESTRICTOR_ID, UuidBytes.toBytes(restrict.restrictorId().uuid()))
                    .set(RESTRICTED_ID, UuidBytes.toBytes(restrict.restrictedId().uuid()))
                    .set(CREATED_AT, LocalDateTime.ofInstant(restrict.createdAt(), java.time.ZoneOffset.UTC))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public boolean existsDirection(long tenantId, PublicId restrictorId, PublicId restrictedId) {
        return findDirection(tenantId, restrictorId, restrictedId).isPresent();
    }

    @Override
    public Optional<UserRestrict> findDirection(long tenantId, PublicId restrictorId, PublicId restrictedId) {
        return dsl.select(COLUMNS).from(USER_RESTRICT)
                .where(TENANT_ID.eq(tenantId))
                .and(RESTRICTOR_ID.eq(UuidBytes.toBytes(restrictorId.uuid())))
                .and(RESTRICTED_ID.eq(UuidBytes.toBytes(restrictedId.uuid())))
                .limit(1)
                .fetchOptional(this::toRecord);
    }

    @Override
    public boolean delete(long tenantId, PublicId restrictorId, PublicId restrictedId) {
        return dsl.deleteFrom(USER_RESTRICT)
                .where(TENANT_ID.eq(tenantId))
                .and(RESTRICTOR_ID.eq(UuidBytes.toBytes(restrictorId.uuid())))
                .and(RESTRICTED_ID.eq(UuidBytes.toBytes(restrictedId.uuid())))
                .execute() > 0;
    }

    @Override
    public java.util.Set<PublicId> restrictedIdsOf(long tenantId, PublicId restrictorId) {
        return dsl.select(RESTRICTED_ID).from(USER_RESTRICT)
                .where(TENANT_ID.eq(tenantId))
                .and(RESTRICTOR_ID.eq(UuidBytes.toBytes(restrictorId.uuid())))
                .fetch(RESTRICTED_ID)
                .stream()
                .map(SocialValues::id)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    @Override
    public CursorPage<UserRestrict> listByRestrictor(long tenantId, PublicId restrictorId, String cursor, int limit) {
        org.jooq.Condition condition = TENANT_ID.eq(tenantId)
                .and(RESTRICTOR_ID.eq(UuidBytes.toBytes(restrictorId.uuid())));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        List<UserRestrict> fetched = dsl.select(COLUMNS).from(USER_RESTRICT)
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch(this::toRecord);
        return CursorPage.of(fetched.stream().limit(bounded).toList(),
                fetched.size() > bounded ? fetched.get(bounded).id().value() : null);
    }

    private UserRestrict toRecord(Record row) {
        byte[] id = java.util.Objects.requireNonNull(row.get(ID), "user_restrict.id");
        return new UserRestrict(PublicId.parse(UuidBytes.toString(id)),
                java.util.Objects.requireNonNull(row.get(TENANT_ID), "user_restrict.tenant_id"),
                PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(row.get(RESTRICTOR_ID),
                        "user_restrict.restrictor_id"))),
                PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(row.get(RESTRICTED_ID),
                        "user_restrict.restricted_id"))),
                row.get(CREATED_AT).toInstant(java.time.ZoneOffset.UTC));
    }
}
