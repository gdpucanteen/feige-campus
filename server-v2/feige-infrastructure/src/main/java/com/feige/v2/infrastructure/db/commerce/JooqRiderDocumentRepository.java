package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code errand_rider_document} 的 jOOQ 仓储（V18 新表）。
 *
 * <p>同一类材料的"只允许一条当前记录"由主键 {@code (account_id, doc_type)} 承担：
 * 撤回态仍占用同一个槽位（换材料是把这一行改掉，不是再插一行），所以不需要 V16 那种
 * "仅 OPEN 行参与唯一约束"的生成列。
 *
 * <p>本表只存媒体对象 ID，不存图片本身，因此没有密文列、也没有加密开销：
 * 材料的访问控制是媒体上下文的签名 URL 职责，在交易域再抄一份密文只会造出第二个 ACL 出口。
 */
public final class JooqRiderDocumentRepository implements RiderDocumentRepository {

    private static final Table<?> DOCUMENTS = table(name("errand_rider_document"));

    private static final Field<byte[]> ACCOUNT_ID =
            field(name("errand_rider_document", "account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("errand_rider_document", "tenant_id"), Long.class);
    private static final Field<String> DOC_TYPE = field(name("errand_rider_document", "doc_type"), String.class);
    private static final Field<byte[]> MEDIA_ID = field(name("errand_rider_document", "media_id"), byte[].class);
    private static final Field<String> STATE = field(name("errand_rider_document", "state"), String.class);
    private static final Field<java.time.LocalDateTime> SUBMITTED_AT =
            field(name("errand_rider_document", "submitted_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> WITHDRAWN_AT =
            field(name("errand_rider_document", "withdrawn_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("errand_rider_document", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("errand_rider_document", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ACCOUNT_ID, TENANT_ID, DOC_TYPE, MEDIA_ID, STATE, SUBMITTED_AT,
            WITHDRAWN_AT, UPDATED_AT, VERSION};

    private final DSLContext dsl;

    public JooqRiderDocumentRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<RiderDocument> findByRider(long tenantId, PublicId riderId) {
        Objects.requireNonNull(riderId, "riderId");
        return dsl.select(COLUMNS)
                .from(DOCUMENTS)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid())).and(TENANT_ID.eq(tenantId)))
                .orderBy(DOC_TYPE)
                .fetch(this::map);
    }

    @Override
    public Optional<RiderDocument> find(long tenantId, PublicId riderId, RiderDocument.Type type) {
        Objects.requireNonNull(riderId, "riderId");
        Objects.requireNonNull(type, "type");
        return dsl.select(COLUMNS)
                .from(DOCUMENTS)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(riderId.uuid()))
                        .and(TENANT_ID.eq(tenantId))
                        .and(DOC_TYPE.eq(type.name())))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insert(RiderDocument document) {
        Objects.requireNonNull(document, "document");
        requireFreshVersion(document.version(), "骑手材料", document.riderId() + "/" + document.type());
        try {
            dsl.insertInto(DOCUMENTS)
                    .set(ACCOUNT_ID, UuidBytes.toBytes(document.riderId().uuid()))
                    .set(TENANT_ID, document.tenantId())
                    .set(DOC_TYPE, document.type().name())
                    .set(MEDIA_ID, UuidBytes.toBytes(document.mediaId().uuid()))
                    .set(STATE, document.state().name())
                    .set(SUBMITTED_AT, utc(document.submittedAt()))
                    .set(WITHDRAWN_AT, utc(document.withdrawnAt()))
                    .set(UPDATED_AT, utc(document.updatedAt()))
                    .set(VERSION, document.version())
                    .execute();
        } catch (RuntimeException ex) {
            // 只有 1062 才是"同类型已有材料"；其它失败是真 bug，不能被降级成幂等重放。
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
        return true;
    }

    @Override
    public boolean compareAndSet(RiderDocument next, long expectVersion) {
        Objects.requireNonNull(next, "next");
        requireNextVersion(next.version(), expectVersion + 1, "骑手材料", next.riderId() + "/" + next.type());
        int affected = dsl.update(DOCUMENTS)
                .set(MEDIA_ID, UuidBytes.toBytes(next.mediaId().uuid()))
                .set(STATE, next.state().name())
                .set(SUBMITTED_AT, utc(next.submittedAt()))
                .set(WITHDRAWN_AT, utc(next.withdrawnAt()))
                .set(UPDATED_AT, utc(next.updatedAt()))
                .set(VERSION, expectVersion + 1)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(next.riderId().uuid())))
                .and(TENANT_ID.eq(next.tenantId()))
                .and(DOC_TYPE.eq(next.type().name()))
                .and(VERSION.eq(expectVersion))
                .execute();
        return affected > 0;
    }

    // ------------------------------------------------------------------ 内部

    private RiderDocument map(Record row) {
        PublicId riderId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "骑手材料", null);
        RiderDocument.Type type = enumOf(requireColumn(row.get(DOC_TYPE), "doc_type", "骑手材料", riderId),
                RiderDocument.Type.class, "doc_type", riderId);
        return new RiderDocument(riderId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "骑手材料", riderId),
                type,
                requireColumn(id(row.get(MEDIA_ID)), "media_id", "骑手材料", riderId),
                enumOf(requireColumn(row.get(STATE), "state", "骑手材料", riderId),
                        RiderDocument.State.class, "state", riderId),
                requireInstant(row.get(SUBMITTED_AT), "submitted_at", "骑手材料", riderId),
                row.get(WITHDRAWN_AT) == null ? null : CommerceValues.instant(row.get(WITHDRAWN_AT)),
                requireInstant(row.get(UPDATED_AT), "updated_at", "骑手材料", riderId),
                requireColumn(row.get(VERSION), "version", "骑手材料", riderId));
    }

    private static <E extends Enum<E>> E enumOf(String raw, Class<E> type, String column, PublicId riderId) {
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.INTERNAL_ERROR.of("骑手材料 " + riderId + " 的 " + column + " 取值 "
                    + raw.replace('\n', ' ') + " 不在 " + type.getSimpleName() + " 之内", unknown);
        }
    }
}
