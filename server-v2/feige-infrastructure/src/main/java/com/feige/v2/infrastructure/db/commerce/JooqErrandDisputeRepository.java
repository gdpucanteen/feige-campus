package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.truncate;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandDisputeStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandDisputeRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_dispute} 的 jOOQ 仓储：争议/售后明细（描述、结论、处理人）唯一的落库通道。
 *
 * <p>订单行只镜像最小事实（状态/发起者/时刻），本表保留完整文本；同一订单同一类别只有一行
 * （{@code uk_errand_dispute_order_kind}），insert 冲突按 1062 → false（重放与并发兜底），
 * 其余错误原样上抛。行主键由本适配器生成 UUIDv7（端口不关心行的物理标识）。
 */
public final class JooqErrandDisputeRepository implements ErrandDisputeRepository {

    private static final Table<?> DISPUTE = table(name("errand_dispute"));

    private static final Field<byte[]> ID = field(name("errand_dispute", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_dispute", "tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_dispute", "order_id"), byte[].class);
    private static final Field<String> KIND = field(name("errand_dispute", "kind"), String.class);
    private static final Field<String> CATEGORY = field(name("errand_dispute", "category"), String.class);
    private static final Field<String> DESCRIPTION = field(name("errand_dispute", "description"), String.class);
    private static final Field<byte[]> OPENED_BY = field(name("errand_dispute", "opened_by"), byte[].class);
    private static final Field<LocalDateTime> OPENED_AT =
            field(name("errand_dispute", "opened_at"), LocalDateTime.class);
    private static final Field<String> STATUS = field(name("errand_dispute", "status"), String.class);
    private static final Field<String> RESOLUTION = field(name("errand_dispute", "resolution"), String.class);
    private static final Field<LocalDateTime> RESOLVED_AT =
            field(name("errand_dispute", "resolved_at"), LocalDateTime.class);
    private static final Field<byte[]> RESOLVED_BY = field(name("errand_dispute", "resolved_by"), byte[].class);
    private static final Field<Long> VERSION = field(name("errand_dispute", "version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("errand_dispute", "updated_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ORDER_ID, KIND, CATEGORY, DESCRIPTION,
            OPENED_BY, OPENED_AT, STATUS, RESOLUTION, RESOLVED_AT, RESOLVED_BY, VERSION, UPDATED_AT};

    private final DSLContext dsl;

    public JooqErrandDisputeRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean insert(ErrandOrder.Dispute dispute, PublicId orderId, long tenantId, String kind) {
        Objects.requireNonNull(dispute, "dispute");
        Objects.requireNonNull(orderId, "orderId");
        if (dispute.status() == ErrandDisputeStatus.NONE) {
            // 没有争议就没有明细行：NONE 是"无事实"，落行反而制造出一条假争议。
            throw ErrorCode.VALIDATION_FAILED.of("争议明细不能以 NONE 状态落库");
        }
        try {
            dsl.insertInto(DISPUTE)
                    .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(ORDER_ID, UuidBytes.toBytes(orderId.uuid()))
                    .set(KIND, kind)
                    .set(CATEGORY, requireColumn(dispute.category(), "category", "跑腿争议", orderId))
                    .set(DESCRIPTION, truncate(dispute.description(), 500))
                    .set(OPENED_BY, UuidBytes.toBytes(dispute.openedBy().uuid()))
                    .set(OPENED_AT, utc(dispute.openedAt()))
                    .set(STATUS, dispute.status().name())
                    .set(RESOLUTION, truncate(dispute.resolution(), 500))
                    .set(RESOLVED_AT, utc(dispute.resolvedAt()))
                    .set(VERSION, 1L)
                    .set(UPDATED_AT, utc(dispute.openedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    /** 裁决更新：结论文本与处理人只进本表；谓词 status='OPEN' 保证两次并发裁决只有一个命中。 */
    @Override
    public boolean update(ErrandOrder.Dispute dispute, PublicId orderId, long tenantId, String kind,
                          PublicId resolvedBy) {
        Objects.requireNonNull(dispute, "dispute");
        Objects.requireNonNull(orderId, "orderId");
        int affected = dsl.update(DISPUTE)
                .set(STATUS, dispute.status().name())
                .set(RESOLUTION, truncate(dispute.resolution(), 500))
                .set(RESOLVED_AT, utc(dispute.resolvedAt()))
                .set(RESOLVED_BY, resolvedBy == null ? null : UuidBytes.toBytes(resolvedBy.uuid()))
                .set(UPDATED_AT, utc(dispute.resolvedAt()))
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(KIND.eq(kind))
                .and(STATUS.eq(ErrandDisputeStatus.OPEN.name()))
                .execute();
        return affected > 0;
    }

    @Override
    public Optional<ErrandOrder.Dispute> find(long tenantId, PublicId orderId, String kind) {
        return fetchDetail(tenantId, orderId, kind).map(DetailRow::dispute);
    }

    /** 详情投影（含描述与结论文本）：聚合镜像不带文本，后台详情从这里读。 */
    @Override
    public Optional<DisputeDetail> findDetail(long tenantId, PublicId orderId, String kind) {
        return fetchDetail(tenantId, orderId, kind)
                .map(row -> new DisputeDetail(row.dispute(), row.kind(), row.resolvedBy()));
    }

    /** 用户档案投影（E09）：租户 + opened_by 两个条件同时进 WHERE 的一次 count。 */
    @Override
    public int countOpenedBy(long tenantId, PublicId openedBy) {
        Objects.requireNonNull(openedBy, "openedBy");
        Integer counted = dsl.selectCount()
                .from(DISPUTE)
                .where(TENANT_ID.eq(tenantId))
                .and(OPENED_BY.eq(UuidBytes.toBytes(openedBy.uuid())))
                .fetchOne(0, Integer.class);
        if (counted == null) {
            throw ErrorCode.INTERNAL_ERROR.of("用户争议发起数统计未返回结果");
        }
        return counted;
    }

    // ---------------------------------------------------------------- 内部

    private Optional<DetailRow> fetchDetail(long tenantId, PublicId orderId, String kind) {
        Objects.requireNonNull(orderId, "orderId");
        return dsl.select(COLUMNS)
                .from(DISPUTE)
                .where(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(KIND.eq(kind))
                .limit(1)
                .fetch(this::mapRow)
                .stream()
                .findFirst();
    }

    private DetailRow mapRow(Record row) {
        ErrandDisputeStatus status = ErrandDisputeStatus.valueOf(
                requireColumn(row.get(STATUS), "status", "跑腿争议", null));
        ErrandOrder.Dispute dispute = new ErrandOrder.Dispute(
                status,
                row.get(CATEGORY),
                row.get(DESCRIPTION),
                id(row.get(OPENED_BY)),
                instant(row.get(OPENED_AT)),
                instant(row.get(RESOLVED_AT)),
                row.get(RESOLUTION));
        return new DetailRow(dispute, requireColumn(row.get(KIND), "kind", "跑腿争议", null),
                id(row.get(RESOLVED_BY)));
    }

    private record DetailRow(ErrandOrder.Dispute dispute, String kind, PublicId resolvedBy) {
    }
}
