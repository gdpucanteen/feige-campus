package com.feige.v2.infrastructure.db.platform;

import java.util.Objects;

import com.feige.v2.content.port.BoardAccessPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

/**
 * {@link BoardAccessPort} 的 jOOQ 实现（论坛审查 P2-12）：发布/转发侧 boardId 的
 * 存在性 + 租户 + active 一体校验，幽灵板块/外校板块 ID 在发布口收口。
 */
public final class JooqBoardAccessAdapter implements BoardAccessPort {

    private static final org.jooq.Table<?> BOARD = DSL.table(DSL.name("board"));
    private static final Field<byte[]> BOARD_ID = DSL.field(DSL.name("board", "id"), byte[].class);
    private static final Field<Long> BOARD_TENANT_ID = DSL.field(DSL.name("board", "tenant_id"), Long.class);
    private static final Field<Boolean> BOARD_ACTIVE = DSL.field(DSL.name("board", "active"), Boolean.class);

    private final DSLContext dsl;

    public JooqBoardAccessAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean activeBoardExists(long tenantId, PublicId boardId) {
        Objects.requireNonNull(boardId, "boardId");
        Record row = dsl.select(BOARD_ID)
                .from(BOARD)
                .where(BOARD_TENANT_ID.eq(tenantId))
                .and(BOARD_ID.eq(UuidBytes.toBytes(boardId.uuid())))
                .and(BOARD_ACTIVE.eq(true))
                .limit(1)
                .fetchOne();
        return row != null;
    }
}
