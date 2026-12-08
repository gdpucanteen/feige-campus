package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandRiskAppealRepository;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_risk_appeal} 的 jOOQ 仓储（6.4 风险误判申诉）。
 *
 * <p>租户谓词进每一条查询；"一单一申诉"的最终裁决是 {@code uk_risk_appeal_order}——insert
 * 冲突按 1062 → false；裁决 PENDING→UPHELD/OVERTURNED 带 {@code row_version} CAS，
 * 并发裁决只有一个命中。
 */
public final class JooqErrandRiskAppealRepository implements ErrandRiskAppealRepository {

    private static final Table<?> APPEALS = table(name("errand_risk_appeal"));

    private static final Field<byte[]> ID = field(name("errand_risk_appeal", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_risk_appeal", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_risk_appeal", "order_id"), byte[].class);
    private static final Field<byte[]> APPEALED_BY =
            field(name("errand_risk_appeal", "appealed_by"), byte[].class);
    private static final Field<String> REASON = field(name("errand_risk_appeal", "reason"), String.class);
    private static final Field<String> STATUS = field(name("errand_risk_appeal", "status"), String.class);
    private static final Field<String> RESOLUTION =
            field(name("errand_risk_appeal", "resolution"), String.class);
    private static final Field<byte[]> RESOLVED_BY =
            field(name("errand_risk_appeal", "resolved_by"), byte[].class);
    private static final Field<java.time.LocalDateTime> RESOLVED_AT =
            field(name("errand_risk_appeal", "resolved_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("errand_risk_appeal", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("errand_risk_appeal", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<Long> ROW_VERSION =
            field(name("errand_risk_appeal", "row_version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_ID, APPEALED_BY, REASON, STATUS,
            RESOLUTION, RESOLVED_BY, RESOLVED_AT, CREATED_AT, UPDATED_AT, ROW_VERSION};

    private final DSLContext dsl;

    public JooqErrandRiskAppealRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(AppealRow row) {
        Objects.requireNonNull(row, "row");
        try {
            dsl.insertInto(APPEALS)
                    .set(ID, UuidBytes.toBytes(row.id().uuid()))
                    .set(TENANT_ID, row.tenantId())
                    .set(ORDER_ID, UuidBytes.toBytes(row.orderId().uuid()))
                    .set(APPEALED_BY, UuidBytes.toBytes(row.appealedBy().uuid()))
                    .set(REASON, truncate(row.reason(), 500))
                    .set(STATUS, row.status().name())
                    .set(RESOLUTION, truncate(row.resolution(), 500))
                    .set(RESOLVED_BY, row.resolvedBy() == null ? null : UuidBytes.toBytes(row.resolvedBy().uuid()))
                    .set(RESOLVED_AT, utc(row.resolvedAt()))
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
    public boolean compareAndSet(AppealRow next, long expectRowVersion) {
        Objects.requireNonNull(next, "next");
        // 谓词带 status='PENDING'：与 row_version 双保险，两个并发裁决只有一个命中。
        return dsl.update(APPEALS)
                .set(STATUS, next.status().name())
                .set(RESOLUTION, truncate(next.resolution(), 500))
                .set(RESOLVED_BY, next.resolvedBy() == null ? null : UuidBytes.toBytes(next.resolvedBy().uuid()))
                .set(RESOLVED_AT, utc(next.resolvedAt()))
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(ROW_VERSION, expectRowVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(next.id().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(STATUS.eq(AppealStatus.PENDING.name()))
                .and(ROW_VERSION.eq(expectRowVersion))
                .execute() > 0;
    }

    @Override
    public Optional<AppealRow> find(long tenantId, PublicId appealId) {
        return fetchOne(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(appealId.uuid()))));
    }

    @Override
    public Optional<AppealRow> findByOrder(long tenantId, PublicId orderId) {
        return fetchOne(TENANT_ID.eq(tenantId).and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid()))));
    }

    @Override
    public List<AppealRow> list(long tenantId, AppealStatus status) {
        return dsl.select(COLUMNS)
                .from(APPEALS)
                .where(listScope(tenantId, status))
                .orderBy(CREATED_AT.asc(), ID.asc())
                .limit(200)
                .fetch(this::map);
    }

    private static org.jooq.Condition listScope(long tenantId, AppealStatus status) {
        return status == null ? TENANT_ID.eq(tenantId) : TENANT_ID.eq(tenantId).and(STATUS.eq(status.name()));
    }

    @Override
    public List<AppealSummary> summaries(long tenantId, AppealStatus status) {
        return dsl.select(ID, ORDER_ID, APPEALED_BY, STATUS, RESOLVED_BY, RESOLVED_AT, CREATED_AT,
                        UPDATED_AT, ROW_VERSION).from(APPEALS)
                .where(listScope(tenantId, status)).orderBy(CREATED_AT.asc(), ID.asc()).limit(200)
                .fetch(row -> new AppealSummary(id(row.get(ID)), id(row.get(ORDER_ID)), id(row.get(APPEALED_BY)),
                        AppealStatus.valueOf(row.get(STATUS)), id(row.get(RESOLVED_BY)), instant(row.get(RESOLVED_AT)),
                        instant(row.get(CREATED_AT)), instant(row.get(UPDATED_AT)), row.get(ROW_VERSION)));
    }

    // ---------------------------------------------------------------- 内部

    private Optional<AppealRow> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS)
                .from(APPEALS)
                .where(condition)
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    private AppealRow map(Record row) {
        PublicId appealId = requireColumn(id(row.get(ID)), "id", "风险申诉", null);
        return new AppealRow(
                appealId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "风险申诉", appealId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "风险申诉", appealId),
                requireColumn(id(row.get(APPEALED_BY)), "appealed_by", "风险申诉", appealId),
                requireColumn(row.get(REASON), "reason", "风险申诉", appealId),
                AppealStatus.valueOf(requireColumn(row.get(STATUS), "status", "风险申诉", appealId)),
                row.get(RESOLUTION),
                id(row.get(RESOLVED_BY)),
                instant(row.get(RESOLVED_AT)),
                requireInstant(row.get(CREATED_AT), "created_at", "风险申诉", appealId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "风险申诉", appealId),
                requireColumn(row.get(ROW_VERSION), "row_version", "风险申诉", appealId));
    }
}
