package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandHandoffRepository;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus;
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
 * {@code errand_handoff} 的 jOOQ 仓储（6.1 骑手中转交接）。
 *
 * <p>租户谓词进每一条查询；"同单同发起骑手只一条 OPEN"的最终裁决是
 * {@code uk_handoff_open (order_id, from_rider, open_token)}——{@code open_token} 是生成列
 * （OFFERED→'OPEN'，终态→NULL，见 V87），把终态行排除出唯一键，使"撤回→再发起→再撤回"
 * 这类**第二条终态行**不再撞键；insert 冲突按 1062 → false，幂等语义由服务层 find-existing
 * 兜完。OFFERED→CONFIRMED/CANCELLED 带 {@code row_version} CAS 并加 {@code status='OFFERED'}
 * 谓词双保险，并发单胜；该 UPDATE 也判重复键（返 false → 服务层翻 CONFLICT），防止未来
 * schema 回归再次把 500 抛给调用方（P1-11 的第二层防线）。
 */
public final class JooqErrandHandoffRepository implements ErrandHandoffRepository {

    private static final Table<?> HANDOFFS = table(name("errand_handoff"));

    private static final Field<byte[]> ID = field(name("errand_handoff", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_handoff", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_handoff", "order_id"), byte[].class);
    private static final Field<byte[]> FROM_RIDER = field(name("errand_handoff", "from_rider"), byte[].class);
    private static final Field<byte[]> TO_RIDER = field(name("errand_handoff", "to_rider"), byte[].class);
    private static final Field<String> STAGE = field(name("errand_handoff", "stage"), String.class);
    private static final Field<byte[]> EVIDENCE_MEDIA_ID =
            field(name("errand_handoff", "evidence_media_id"), byte[].class);
    private static final Field<LocalDateTime> FROM_CONFIRMED_AT =
            field(name("errand_handoff", "from_confirmed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> TO_CONFIRMED_AT =
            field(name("errand_handoff", "to_confirmed_at"), LocalDateTime.class);
    private static final Field<String> STATUS = field(name("errand_handoff", "status"), String.class);
    private static final Field<byte[]> CREATED_BY = field(name("errand_handoff", "created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("errand_handoff", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_handoff", "updated_at"), LocalDateTime.class);
    private static final Field<Long> ROW_VERSION = field(name("errand_handoff", "row_version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_ID, FROM_RIDER, TO_RIDER, STAGE,
            EVIDENCE_MEDIA_ID, FROM_CONFIRMED_AT, TO_CONFIRMED_AT, STATUS, CREATED_BY, CREATED_AT,
            UPDATED_AT, ROW_VERSION};

    private final DSLContext dsl;

    public JooqErrandHandoffRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(HandoffRow row) {
        Objects.requireNonNull(row, "row");
        try {
            dsl.insertInto(HANDOFFS)
                    .set(ID, UuidBytes.toBytes(row.id().uuid()))
                    .set(TENANT_ID, row.tenantId())
                    .set(ORDER_ID, UuidBytes.toBytes(row.orderId().uuid()))
                    .set(FROM_RIDER, UuidBytes.toBytes(row.fromRider().uuid()))
                    .set(TO_RIDER, UuidBytes.toBytes(row.toRider().uuid()))
                    .set(STAGE, row.stage())
                    .set(EVIDENCE_MEDIA_ID, row.evidenceMediaId() == null
                            ? null : UuidBytes.toBytes(row.evidenceMediaId().uuid()))
                    .set(FROM_CONFIRMED_AT, utc(row.fromConfirmedAt()))
                    .set(TO_CONFIRMED_AT, utc(row.toConfirmedAt()))
                    .set(STATUS, row.status().name())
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
    public boolean compareAndSet(HandoffRow next, long expectRowVersion) {
        Objects.requireNonNull(next, "next");
        // 谓词带 status='OFFERED'：与 row_version 双保险，承接确认与发起撤回并发时只有一个命中。
        try {
            return dsl.update(HANDOFFS)
                    .set(TO_CONFIRMED_AT, utc(next.toConfirmedAt()))
                    .set(STATUS, next.status().name())
                    .set(UPDATED_AT, utc(next.updatedAt()))
                    .set(ROW_VERSION, expectRowVersion + 1)
                    .where(ID.eq(UuidBytes.toBytes(next.id().uuid())))
                    .and(TENANT_ID.eq(next.tenantId()))
                    .and(STATUS.eq(HandoffStatus.OFFERED.name()))
                    .and(ROW_VERSION.eq(expectRowVersion))
                    .execute() > 0;
        } catch (RuntimeException ex) {
            // P1-11：把行推进到终态的是本 UPDATE，V40 旧索引 (order_id, status, from_rider) 下
            // "第二条终态行"会在此撞 ER_DUP_ENTRY。V87 已让终态行不占键位，正常不再触发；
            // 此处保留判重是把"未来的 schema 回归"兜成 409（返 false → 服务层 CONFLICT），
            // 而不是把裸 1062 抛成 500。非重复键错误原样上抛（不吞真故障）。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public Optional<HandoffRow> find(long tenantId, PublicId id) {
        return fetchOne(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))));
    }

    @Override
    public Optional<HandoffRow> findOpenByOrder(long tenantId, PublicId orderId) {
        // 多行并存（异常数据）时取发起最早的一条，保证本方法确定性（见端口注释）。
        return dsl.select(COLUMNS)
                .from(HANDOFFS)
                .where(TENANT_ID.eq(tenantId)
                        .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                        .and(STATUS.eq(HandoffStatus.OFFERED.name())))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<HandoffRow> findOpenByOrderAndRider(long tenantId, PublicId orderId, PublicId fromRider) {
        return fetchOne(TENANT_ID.eq(tenantId)
                .and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(FROM_RIDER.eq(UuidBytes.toBytes(fromRider.uuid())))
                .and(STATUS.eq(HandoffStatus.OFFERED.name())));
    }

    @Override
    public java.util.List<HandoffRow> findIncoming(long tenantId, PublicId toRider) {
        return dsl.select(COLUMNS)
                .from(HANDOFFS)
                .where(TENANT_ID.eq(tenantId)
                        .and(TO_RIDER.eq(UuidBytes.toBytes(toRider.uuid())))
                        .and(STATUS.eq(HandoffStatus.OFFERED.name())))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .fetch(this::map);
    }

    @Override
    public CursorPage<HandoffRow> page(long tenantId, HandoffStatus status, String cursor, int limit) {
        Condition predicate = TENANT_ID.eq(tenantId);
        if (status != null) {
            predicate = predicate.and(STATUS.eq(status.name()));
        }
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(afterCursor(cursor));
        // limit+1 探测式翻页：排序在库里完成，截断与 hasMore 判定交给 pageOf。
        return pageOf(dsl.select(COLUMNS)
                .from(HANDOFFS)
                .where(condition)
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(limit + 1)
                .fetch(this::map), limit, JooqErrandHandoffRepository::cursorOf);
    }

    // ---------------------------------------------------------------- 内部

    /** 复合 keyset"下一页"条件：先比发起时刻，同刻再比 ID。 */
    private Condition afterCursor(String cursor) {
        int separator = cursor.indexOf('|');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的交接流水游标");
        }
        LocalDateTime cursorCreated;
        try {
            cursorCreated = utc(Instant.ofEpochMilli(Long.parseLong(cursor.substring(0, separator))));
        } catch (NumberFormatException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的交接流水游标");
        }
        PublicId cursorId;
        try {
            cursorId = PublicId.parse(cursor.substring(separator + 1));
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的交接流水游标");
        }
        byte[] cursorBytes = UuidBytes.toBytes(cursorId.uuid());
        return CREATED_AT.gt(cursorCreated).or(CREATED_AT.eq(cursorCreated).and(ID.gt(cursorBytes)));
    }

    private static String cursorOf(HandoffRow row) {
        return row.createdAt().toEpochMilli() + "|" + row.id().value();
    }

    private Optional<HandoffRow> fetchOne(Condition condition) {
        return dsl.select(COLUMNS)
                .from(HANDOFFS)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private HandoffRow map(Record row) {
        PublicId handoffId = requireColumn(id(row.get(ID)), "id", "中转交接", null);
        return new HandoffRow(
                handoffId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "中转交接", handoffId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "中转交接", handoffId),
                requireColumn(id(row.get(FROM_RIDER)), "from_rider", "中转交接", handoffId),
                requireColumn(id(row.get(TO_RIDER)), "to_rider", "中转交接", handoffId),
                requireColumn(row.get(STAGE), "stage", "中转交接", handoffId),
                id(row.get(EVIDENCE_MEDIA_ID)),
                requireInstant(row.get(FROM_CONFIRMED_AT), "from_confirmed_at", "中转交接", handoffId),
                instant(row.get(TO_CONFIRMED_AT)),
                HandoffStatus.valueOf(requireColumn(row.get(STATUS), "status", "中转交接", handoffId)),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "中转交接", handoffId),
                requireInstant(row.get(CREATED_AT), "created_at", "中转交接", handoffId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "中转交接", handoffId),
                requireColumn(row.get(ROW_VERSION), "row_version", "中转交接", handoffId));
    }
}
