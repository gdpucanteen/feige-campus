package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import com.feige.v2.commerce.port.ErrandActionReceiptRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSON;
import org.jooq.Table;

public final class JooqErrandActionReceiptRepository implements ErrandActionReceiptRepository {
    private static final Table<?> RECEIPTS = table(name("errand_action_receipt"));
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACTOR = field(name("actor_id"), byte[].class);
    private static final Field<String> KEY = field(name("key_hash"), String.class);
    private static final Field<byte[]> ORDER = field(name("order_id"), byte[].class);
    private static final Field<String> DIGEST = field(name("request_fingerprint"), String.class);
    private static final Field<JSON> BODY = field(name("receipt_json"), JSON.class);
    private static final Field<java.time.LocalDateTime> AT = field(name("occurred_at"), java.time.LocalDateTime.class);
    private final DSLContext dsl;

    public JooqErrandActionReceiptRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl);
    }

    @Override
    public Optional<Receipt> find(long tenantId, PublicId actorId, String keyHash) {
        // 必须当前读：等待同一订单锁后能看到刚提交的回执，不受 RR 快照影响。
        var row = dsl.select(ORDER, DIGEST, BODY, AT).from(RECEIPTS)
                .where(TENANT.eq(tenantId)).and(ACTOR.eq(bytes(actorId))).and(KEY.eq(keyHash))
                .forUpdate().fetchOne();
        if (row == null) return approvedLegacy(tenantId, actorId, keyHash);
        return Optional.of(new Receipt(tenantId, actorId, keyHash,
                CommerceValues.id(row.get(ORDER)), row.get(DIGEST), row.get(BODY).data(),
                row.get(AT).toInstant(java.time.ZoneOffset.UTC)));
    }

    /** 升级前只有审批承诺回执；按原身份读取，保持旧 key 的占有，不重算或回填响应。 */
    private Optional<Receipt> approvedLegacy(long tenantId, PublicId actorId, String keyHash) {
        var order = field(name("c", "order_id"), byte[].class);
        var digest = field(name("c", "execution_digest"), String.class);
        var receipt = field(name("c", "execution_receipt"), JSON.class);
        var executedAt = field(name("a", "executed_at"), java.time.LocalDateTime.class);
        var row = dsl.select(order, digest, receipt, executedAt)
                .from(table(name("errand_approval_commitment")).as("c"))
                .join(table(name("operation_approval")).as("a"))
                .on(field(name("a", "id"), byte[].class).eq(field(name("c", "approval_id"), byte[].class)))
                .and(field(name("a", "tenant_id"), Long.class).eq(field(name("c", "tenant_id"), Long.class)))
                .where(field(name("c", "tenant_id"), Long.class).eq(tenantId))
                .and(field(name("c", "execution_actor"), byte[].class).eq(bytes(actorId)))
                .and(field(name("c", "execution_key_hash"), String.class).eq(keyHash))
                .and(receipt.isNotNull()).forUpdate().fetchOne();
        return Optional.ofNullable(row).map(value -> new Receipt(tenantId, actorId, keyHash,
                CommerceValues.id(value.get(order)), value.get(digest), value.get(receipt).data(),
                value.get(executedAt).toInstant(java.time.ZoneOffset.UTC)));
    }

    @Override
    public void insert(Receipt receipt) {
        try {
            dsl.insertInto(RECEIPTS).set(TENANT, receipt.tenantId()).set(ACTOR, bytes(receipt.actorId()))
                    .set(KEY, receipt.keyHash()).set(ORDER, bytes(receipt.orderId()))
                    .set(DIGEST, receipt.fingerprint()).set(BODY, JSON.valueOf(receipt.json()))
                    .set(AT, utc(receipt.occurredAt())).execute();
        } catch (RuntimeException failure) {
            if (isDuplicateKey(failure)) {
                throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("原请求键已用于另一项跑腿处置");
            }
            throw failure;
        }
    }
}
