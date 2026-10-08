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
import com.feige.v2.social.domain.UserBlock;
import com.feige.v2.social.port.UserBlockRepository;

import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code user_block}（V55）的 jOOQ 仓储。
 *
 * <p>幂等语义：{@code uk_user_block_pair (tenant_id, blocker_id, blocked_id)}——
 * 重复拉黑的 1062 显式分类为幂等空操作（与 notification 双唯一键同口径，
 * 不用 INSERT IGNORE 掩盖其他冲突）。
 */
public final class JooqUserBlockRepository implements UserBlockRepository {

    private static final org.jooq.Table<?> USER_BLOCK = DSL.table(name("user_block"));

    private static final Field<byte[]> ID = field(name("user_block", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("user_block", "tenant_id"), Long.class);
    private static final Field<byte[]> BLOCKER_ID = field(name("user_block", "blocker_id"), byte[].class);
    private static final Field<byte[]> BLOCKED_ID = field(name("user_block", "blocked_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("user_block", "created_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, BLOCKER_ID, BLOCKED_ID, CREATED_AT};

    private final DSLContext dsl;

    public JooqUserBlockRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insertIfNew(UserBlock block) {
        try {
            dsl.insertInto(USER_BLOCK)
                    .set(ID, UuidBytes.toBytes(block.id().uuid()))
                    .set(TENANT_ID, block.tenantId())
                    .set(BLOCKER_ID, UuidBytes.toBytes(block.blockerId().uuid()))
                    .set(BLOCKED_ID, UuidBytes.toBytes(block.blockedId().uuid()))
                    .set(CREATED_AT, LocalDateTime.ofInstant(block.createdAt(), java.time.ZoneOffset.UTC))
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
    public boolean existsDirection(long tenantId, PublicId blockerId, PublicId blockedId) {
        return findDirection(tenantId, blockerId, blockedId).isPresent();
    }

    @Override
    public Optional<UserBlock> findDirection(long tenantId, PublicId blockerId, PublicId blockedId) {
        return dsl.select(COLUMNS).from(USER_BLOCK)
                .where(TENANT_ID.eq(tenantId))
                .and(BLOCKER_ID.eq(UuidBytes.toBytes(blockerId.uuid())))
                .and(BLOCKED_ID.eq(UuidBytes.toBytes(blockedId.uuid())))
                .limit(1)
                .fetchOptional(this::toRecord);
    }

    @Override
    public boolean delete(long tenantId, PublicId blockerId, PublicId blockedId) {
        return dsl.deleteFrom(USER_BLOCK)
                .where(TENANT_ID.eq(tenantId))
                .and(BLOCKER_ID.eq(UuidBytes.toBytes(blockerId.uuid())))
                .and(BLOCKED_ID.eq(UuidBytes.toBytes(blockedId.uuid())))
                .execute() > 0;
    }

    @Override
    public CursorPage<UserBlock> listByBlocker(long tenantId, PublicId blockerId, String cursor, int limit) {
        org.jooq.Condition condition = TENANT_ID.eq(tenantId)
                .and(BLOCKER_ID.eq(UuidBytes.toBytes(blockerId.uuid())));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        List<UserBlock> fetched = dsl.select(COLUMNS).from(USER_BLOCK)
                .where(condition)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch(this::toRecord);
        return CursorPage.of(fetched.stream().limit(bounded).toList(),
                fetched.size() > bounded ? fetched.get(bounded).id().value() : null);
    }

    private UserBlock toRecord(Record row) {
        byte[] id = java.util.Objects.requireNonNull(row.get(ID), "user_block.id");
        return new UserBlock(PublicId.parse(UuidBytes.toString(id)),
                java.util.Objects.requireNonNull(row.get(TENANT_ID), "user_block.tenant_id"),
                PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(row.get(BLOCKER_ID),
                        "user_block.blocker_id"))),
                PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(row.get(BLOCKED_ID),
                        "user_block.blocked_id"))),
                row.get(CREATED_AT).toInstant(java.time.ZoneOffset.UTC));
    }
}
