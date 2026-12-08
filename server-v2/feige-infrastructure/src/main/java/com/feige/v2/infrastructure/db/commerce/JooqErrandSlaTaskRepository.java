package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_sla_task} 的 jOOQ 仓储（6.2 分层 SLA 救援任务）。
 *
 * <p>租户谓词进每一条查询；同单同类型的唯一裁决是 {@code uk_sla_task_dedupe}——insert 冲突
 * 按 1062 → false，幂等语义由服务层 find-existing 兜完；层级/状态推进全部带
 * {@code row_version} CAS。队列按 {@code due_at} 升序、NULL 最后（与 rescue-queue 同一排序事实），
 * 翻页用"（截止时刻, ID）"复合 keyset，游标由本页最后一条还原。
 */
public final class JooqErrandSlaTaskRepository implements ErrandSlaTaskRepository {

    private static final Table<?> TASKS = table(name("errand_sla_task"));

    private static final Field<byte[]> ID = field(name("errand_sla_task", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_sla_task", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_sla_task", "order_id"), byte[].class);
    private static final Field<String> KIND = field(name("errand_sla_task", "kind"), String.class);
    private static final Field<String> LAYER = field(name("errand_sla_task", "layer"), String.class);
    private static final Field<byte[]> OWNER = field(name("errand_sla_task", "owner"), byte[].class);
    private static final Field<LocalDateTime> DUE_AT = field(name("errand_sla_task", "due_at"),
            LocalDateTime.class);
    private static final Field<String> STATUS = field(name("errand_sla_task", "status"), String.class);
    private static final Field<String> RESULT = field(name("errand_sla_task", "result"), String.class);
    private static final Field<byte[]> CREATED_BY = field(name("errand_sla_task", "created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("errand_sla_task", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_sla_task", "updated_at"), LocalDateTime.class);
    private static final Field<Long> ROW_VERSION = field(name("errand_sla_task", "row_version"), Long.class);

    private static final Field<LocalDateTime> FIRST_RESPONSE = field(name("errand_sla_task", "first_responded_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> FOLLOW_UP = field(name("errand_sla_task", "next_follow_up_at"), LocalDateTime.class);

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Field<String> OWNER_NAME = field(name("account", "display_name"), String.class);
    private static final Table<?> TASKS_WITH_OWNER = TASKS.leftJoin(ACCOUNT)
            .on(OWNER.eq(field(name("account", "id"), byte[].class)))
            .and(TENANT_ID.eq(field(name("account", "home_school_id"), Long.class)));
    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_ID, KIND, LAYER, OWNER, DUE_AT, STATUS,
            RESULT, CREATED_BY, CREATED_AT, UPDATED_AT, ROW_VERSION, FIRST_RESPONSE, FOLLOW_UP, OWNER_NAME};

    private final DSLContext dsl;

    private static final Field<?>[] SUMMARY_COLUMNS = java.util.Arrays.stream(COLUMNS)
            .map(field -> field == RESULT ? org.jooq.impl.DSL.inline((String) null).as(RESULT.getName()) : field)
            .toArray(Field<?>[]::new);

    public JooqErrandSlaTaskRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(SlaTaskRow row) {
        Objects.requireNonNull(row, "row");
        try {
            dsl.insertInto(TASKS)
                    .set(ID, UuidBytes.toBytes(row.id().uuid()))
                    .set(TENANT_ID, row.tenantId())
                    .set(ORDER_ID, UuidBytes.toBytes(row.orderId().uuid()))
                    .set(KIND, row.kind().name())
                    .set(LAYER, row.layer().name())
                    .set(OWNER, row.owner() == null ? null : UuidBytes.toBytes(row.owner().uuid()))
                    .set(DUE_AT, utc(row.dueAt()))
                    .set(STATUS, row.status().name())
                    .set(RESULT, truncate(row.result(), 500))
                    .set(CREATED_BY, UuidBytes.toBytes(row.createdBy().uuid()))
                    .set(CREATED_AT, utc(row.createdAt()))
                    .set(UPDATED_AT, utc(row.updatedAt()))
                    .set(ROW_VERSION, row.rowVersion())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(SlaTaskRow next, long expectRowVersion) {
        Objects.requireNonNull(next, "next");
        return dsl.update(TASKS)
                .set(LAYER, next.layer().name())
                .set(OWNER, next.owner() == null ? null : UuidBytes.toBytes(next.owner().uuid()))
                .set(DUE_AT, utc(next.dueAt()))
                .set(STATUS, next.status().name())
                .set(RESULT, truncate(next.result(), 500))
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(FIRST_RESPONSE, utc(next.firstRespondedAt()))
                .set(FOLLOW_UP, utc(next.nextFollowUpAt()))
                .set(ROW_VERSION, expectRowVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.id().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(ROW_VERSION.eq(expectRowVersion))
                .execute() > 0;
    }

    @Override
    public Optional<SlaTaskRow> find(long tenantId, PublicId id) {
        return fetchOne(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))));
    }

    @Override
    public Optional<SlaTaskRow> findSummary(long tenantId, PublicId id) {
        return dsl.select(SUMMARY_COLUMNS).from(TASKS_WITH_OWNER)
                .where(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid())))).fetchOptional(this::map);
    }

    @Override
    public Optional<SlaTaskRow> findByDedupe(long tenantId, PublicId orderId, ErrandSlaTaskKind kind) {
        Objects.requireNonNull(kind, "kind");
        return dsl.select(COLUMNS).from(TASKS_WITH_OWNER).where(TENANT_ID.eq(tenantId)
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(KIND.eq(kind.name())))
                .orderBy(STATUS.eq(SlaTaskStatus.OPEN.name()).desc(), CREATED_AT.desc(), ID.desc())
                .limit(1).fetchOptional(this::map);
    }

    @Override
    public CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit) {
        return history(anchor, before, limit, true);
    }

    @Override
    public CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit, boolean includeResult) {
        var scope = TENANT_ID.eq(anchor.tenantId()).and(ORDER_ID.eq(UuidBytes.toBytes(anchor.orderId().uuid())))
                .and(KIND.eq(anchor.kind().name()));
        if (before != null) scope = scope.and(ID.lt(UuidBytes.toBytes(before.uuid())));
        return pageOf(dsl.select(includeResult ? COLUMNS : SUMMARY_COLUMNS).from(TASKS_WITH_OWNER).where(scope).orderBy(ID.desc())
                .limit(limit + 1).fetch(this::map), limit, row -> row.id().value());
    }

    @Override
    public CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                       ErrandSlaTaskKind kind, String cursor, int limit) {
        return page(tenantId, status, layer, kind, cursor, limit, true);
    }

    @Override
    public CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                       ErrandSlaTaskKind kind, String cursor, int limit, boolean includeResult) {
        Condition predicate = TENANT_ID.eq(tenantId);
        if (status != null) {
            predicate = predicate.and(STATUS.eq(status.name()));
        }
        if (layer != null) {
            predicate = predicate.and(LAYER.eq(layer.name()));
        }
        if (kind != null) {
            predicate = predicate.and(KIND.eq(kind.name()));
        }
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(afterCursor(cursor));
        // limit+1 探测式翻页：排序在库里完成，截断与 hasMore 判定交给 pageOf。
        return pageOf(dsl.select(includeResult ? COLUMNS : SUMMARY_COLUMNS)
                .from(TASKS_WITH_OWNER)
                .where(condition)
                .orderBy(DUE_AT.asc().nullsLast(), ID.asc())
                .limit(limit + 1)
                .fetch(this::map), limit, JooqErrandSlaTaskRepository::cursorOf);
    }

    @Override
    public java.util.List<SlaTaskRow> openForOrders(long tenantId, java.util.List<PublicId> orderIds) {
        if (orderIds.isEmpty()) return java.util.List.of();
        var ids = orderIds.stream().map(order -> UuidBytes.toBytes(order.uuid())).toList();
        return dsl.select(SUMMARY_COLUMNS).from(TASKS_WITH_OWNER).where(TENANT_ID.eq(tenantId)).and(STATUS.eq("OPEN"))
                .and(ORDER_ID.in(ids)).orderBy(DUE_AT.asc().nullsLast(), ID.asc()).fetch(this::map);
    }

    // ---------------------------------------------------------------- 内部

    /** 复合 keyset"下一页"条件：先比截止时刻，同刻再比 ID；无截止的按 NULLS LAST 落在队尾。 */
    private Condition afterCursor(String cursor) {
        int separator = cursor.indexOf('|');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        String duePart = cursor.substring(0, separator);
        PublicId cursorId;
        try {
            cursorId = PublicId.parse(cursor.substring(separator + 1));
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        byte[] cursorBytes = UuidBytes.toBytes(cursorId.uuid());
        if ("n".equals(duePart)) {
            return DUE_AT.isNull().and(ID.gt(cursorBytes));
        }
        LocalDateTime cursorDue;
        try {
            cursorDue = utc(Instant.parse(duePart));
        } catch (java.time.DateTimeException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的 SLA 队列游标");
        }
        return DUE_AT.isNotNull().and(DUE_AT.gt(cursorDue))
                .or(DUE_AT.eq(cursorDue).and(ID.gt(cursorBytes)))
                .or(DUE_AT.isNull());
    }

    private static String cursorOf(SlaTaskRow row) {
        return (row.dueAt() == null ? "n" : row.dueAt().toString())
                + "|" + row.id().value();
    }

    private Optional<SlaTaskRow> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(TASKS_WITH_OWNER)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private SlaTaskRow map(Record row) {
        PublicId taskId = requireColumn(id(row.get(ID)), "id", "SLA 任务", null);
        return new SlaTaskRow(
                taskId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "SLA 任务", taskId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "SLA 任务", taskId),
                ErrandSlaTaskKind.valueOf(requireColumn(row.get(KIND), "kind", "SLA 任务", taskId)),
                ErrandSlaLayer.valueOf(requireColumn(row.get(LAYER), "layer", "SLA 任务", taskId)),
                id(row.get(OWNER)),
                instant(row.get(DUE_AT)),
                SlaTaskStatus.valueOf(requireColumn(row.get(STATUS), "status", "SLA 任务", taskId)),
                row.get(RESULT),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "SLA 任务", taskId),
                requireInstant(row.get(CREATED_AT), "created_at", "SLA 任务", taskId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "SLA 任务", taskId),
                requireColumn(row.get(ROW_VERSION), "row_version", "SLA 任务", taskId),
                instant(row.get(FIRST_RESPONSE)), instant(row.get(FOLLOW_UP)), row.get(OWNER_NAME));
    }
}
