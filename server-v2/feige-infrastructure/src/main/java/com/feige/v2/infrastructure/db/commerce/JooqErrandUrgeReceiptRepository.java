package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.ErrandUrgeReceiptRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** MySQL 持久化原始催单成功回执。 */
public final class JooqErrandUrgeReceiptRepository implements ErrandUrgeReceiptRepository {

    private static final Table<?> RECEIPTS = table(name("errand_urge_receipt"));
    private static final Field<Long> TENANT_ID = field(name("errand_urge_receipt", "tenant_id"), Long.class);
    private static final Field<byte[]> ACTOR_ID = field(name("errand_urge_receipt", "actor_id"), byte[].class);
    private static final Field<String> KEY_HASH = field(name("errand_urge_receipt", "key_hash"), String.class);
    private static final Field<byte[]> ORDER_ID = field(name("errand_urge_receipt", "order_id"), byte[].class);
    private static final Field<String> REQUEST_FINGERPRINT =
            field(name("errand_urge_receipt", "request_fingerprint"), String.class);
    private static final Field<Integer> URGE_COUNT = field(name("errand_urge_receipt", "urge_count"), Integer.class);
    private static final Field<LocalDateTime> URGED_AT =
            field(name("errand_urge_receipt", "urged_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> COOLDOWN_UNTIL =
            field(name("errand_urge_receipt", "cooldown_until"), LocalDateTime.class);
    private static final Field<?>[] COLUMNS = {
            TENANT_ID, ACTOR_ID, KEY_HASH, ORDER_ID, REQUEST_FINGERPRINT, URGE_COUNT, URGED_AT, COOLDOWN_UNTIL
    };

    private final DSLContext dsl;

    public JooqErrandUrgeReceiptRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Receipt> find(long tenantId, PublicId actorId, String keyHash) {
        return read(tenantId, actorId, keyHash, false);
    }

    @Override
    public Optional<Receipt> findCurrent(long tenantId, PublicId actorId, String keyHash) {
        return read(tenantId, actorId, keyHash, true);
    }

    private Optional<Receipt> read(long tenantId, PublicId actorId, String keyHash, boolean current) {
        var query = dsl.select(COLUMNS).from(RECEIPTS)
                .where(TENANT_ID.eq(tenantId))
                .and(ACTOR_ID.eq(UuidBytes.toBytes(actorId.uuid())))
                .and(KEY_HASH.eq(keyHash));
        Record row = (current ? query.forUpdate() : query).fetchOne();
        if (row == null) return Optional.empty();
        return Optional.of(new Receipt(
                requireColumn(row.get(TENANT_ID), "tenant_id", "催单回执", actorId),
                requireColumn(id(row.get(ACTOR_ID)), "actor_id", "催单回执", actorId),
                requireColumn(row.get(KEY_HASH), "key_hash", "催单回执", actorId),
                requireColumn(id(row.get(ORDER_ID)), "order_id", "催单回执", actorId),
                requireColumn(row.get(REQUEST_FINGERPRINT), "request_fingerprint", "催单回执", actorId),
                requireColumn(row.get(URGE_COUNT), "urge_count", "催单回执", actorId),
                requireInstant(row.get(URGED_AT), "urged_at", "催单回执", actorId),
                requireInstant(row.get(COOLDOWN_UNTIL), "cooldown_until", "催单回执", actorId)));
    }

    @Override
    public boolean insert(Receipt receipt) {
        try {
            dsl.insertInto(RECEIPTS)
                    .set(TENANT_ID, receipt.tenantId())
                    .set(ACTOR_ID, UuidBytes.toBytes(receipt.actorId().uuid()))
                    .set(KEY_HASH, receipt.keyHash())
                    .set(ORDER_ID, UuidBytes.toBytes(receipt.orderId().uuid()))
                    .set(REQUEST_FINGERPRINT, receipt.requestFingerprint())
                    .set(URGE_COUNT, receipt.urgeCount())
                    .set(URGED_AT, utc(receipt.urgedAt()))
                    .set(COOLDOWN_UNTIL, utc(receipt.cooldownUntil()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (isDuplicateKey(ex)) return false;
            throw ex;
        }
    }
}
