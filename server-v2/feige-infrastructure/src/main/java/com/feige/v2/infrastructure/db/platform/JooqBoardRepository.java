package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.conflictsOn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.Board;
import com.feige.v2.platform.port.BoardRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code board} 的 jOOQ 仓储（V7）。
 *
 * <p>表上仍没有 updated_at 列；{@code description} 自 V156 起是真实列（可空、≤200 字）。
 * 写入列集与 {@link Board} 的列对应一一对应；{@code uk_board_code (tenant_id, code)}
 * 的冲突在端口层翻译成 {@code insert=false}，由应用层决定给客户端的措辞。
 */
public final class JooqBoardRepository implements BoardRepository {

    /** 同校板块代码唯一（V7 建表）：撞它是"代码已占用"，撞 PRIMARY 是 id 被复用。 */
    private static final String UK_BOARD_CODE = "uk_board_code";

    private static final Table<?> BOARD = table(name("board"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> CODE = field(name("code"), String.class);
    private static final Field<String> NAME = field(name("name"), String.class);
    private static final Field<String> DESCRIPTION = field(name("description"), String.class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<Boolean> VERIFIED_ONLY = field(name("verified_only"), Boolean.class);
    private static final Field<Integer> SORT_ORDER = field(name("sort_order"), Integer.class);
    private static final Field<Boolean> ACTIVE = field(name("active"), Boolean.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, CODE, NAME, DESCRIPTION, KIND, VERIFIED_ONLY,
            SORT_ORDER, ACTIVE, VERSION};

    private final DSLContext dsl;

    public JooqBoardRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(Board board) {
        Objects.requireNonNull(board, "board");
        try {
            dsl.insertInto(BOARD)
                    .set(ID, bytes(board.id()))
                    .set(TENANT_ID, board.tenantId())
                    .set(CODE, board.code())
                    .set(NAME, board.name())
                    .set(DESCRIPTION, board.description())
                    .set(KIND, board.kind())
                    .set(VERIFIED_ONLY, board.verifiedOnly())
                    .set(SORT_ORDER, board.sortOrder())
                    .set(ACTIVE, board.active())
                    .set(VERSION, board.version())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // uk_board_code 冲突 = 应用层的 insert=false 语义；主键冲突才是真异常
            if (conflictsOn(ex, UK_BOARD_CODE)) {
                return false;
            }
            throw ErrorCode.CONFLICT.of("板块 id 冲突: " + conflictKey(ex));
        }
        return true;
    }

    @Override
    public boolean update(Board board, long expectedVersion) {
        Objects.requireNonNull(board, "board");
        int updated = dsl.update(BOARD)
                .set(NAME, board.name())
                .set(DESCRIPTION, board.description())
                .set(VERIFIED_ONLY, board.verifiedOnly())
                .set(SORT_ORDER, board.sortOrder())
                .set(ACTIVE, board.active())
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(bytes(board.id())).and(VERSION.eq(expectedVersion)))
                .execute();
        return updated == 1;
    }

    @Override
    public Optional<Board> findById(PublicId id) {
        return fetch(ID.eq(bytes(id)));
    }

    @Override
    public Optional<Board> findByCode(long tenantId, String code) {
        return fetch(TENANT_ID.eq(tenantId).and(CODE.eq(code)));
    }

    @Override
    public CursorPage<Board> listActive(long tenantId, PublicId cursor, int limit) {
        Condition condition = keyset(cursor).and(TENANT_ID.eq(tenantId)).and(ACTIVE.eq(true));
        List<Board> fetched = dsl.select(COLUMNS)
                .from(BOARD)
                .where(condition)
                .orderBy(ID)
                .limit(limit + 1)
                .fetch(this::map);
        return pageOf(fetched, limit, board -> board.id().value());
    }

    private Condition keyset(PublicId cursor) {
        return cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor));
    }

    private Optional<Board> fetch(Condition condition) {
        return dsl.select(COLUMNS)
                .from(BOARD)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private Board map(Record row) {
        PublicId boardId = requireColumn(id(row.get(ID)), "id", "Board", null);
        return new Board(boardId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "Board", boardId),
                requireColumn(row.get(CODE), "code", "Board", boardId),
                requireColumn(row.get(NAME), "name", "Board", boardId),
                requireColumn(row.get(KIND), "kind", "Board", boardId),
                Boolean.TRUE.equals(row.get(VERIFIED_ONLY)),
                row.get(DESCRIPTION),
                requireColumn(row.get(SORT_ORDER), "sort_order", "Board", boardId),
                Boolean.TRUE.equals(row.get(ACTIVE)),
                requireColumn(row.get(VERSION), "version", "Board", boardId));
    }
}
