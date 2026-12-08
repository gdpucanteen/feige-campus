package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandHandoffRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

public final class JooqSecondhandHandoffRepository implements SecondhandHandoffRepository {
    private static final Table<?> HANDOFFS = table(name("secondhand_handoff"));
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("order_id"), byte[].class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Long> ORDER_VERSION = field(name("order_version"), Long.class);
    private static final Field<Long> POLICY_REVISION = field(name("policy_revision"), Long.class);
    private static final Field<byte[]> CODE = field(name("code_ciphertext"), byte[].class);
    private static final Field<Byte> ATTEMPTS = field(name("attempts"), Byte.class);
    private static final Field<LocalDateTime> ISSUED = field(name("issued_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> EXPIRES = field(name("expires_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> VERIFIED = field(name("verified_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandHandoffRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<Entry> find(long tenantId, PublicId orderId) {
        return dsl.select(VERSION, ORDER_VERSION, POLICY_REVISION, CODE, ATTEMPTS, ISSUED, EXPIRES, REVOKED, VERIFIED)
                .from(HANDOFFS)
                .where(TENANT_ID.eq(tenantId).and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid()))))
                .fetchOptional(row -> new Entry(row.value1(), row.value2(), row.value3(), row.value4(), row.value5(),
                        instant(row.value6()), instant(row.value7()), instant(row.value8()), instant(row.value9())));
    }

    @Override
    public void save(long tenantId, PublicId orderId, Entry entry, long expectedVersion) {
        byte[] order = UuidBytes.toBytes(orderId.uuid());
        if (expectedVersion == 0) {
            dsl.insertInto(HANDOFFS, TENANT_ID, ORDER_ID, VERSION, ORDER_VERSION, POLICY_REVISION, CODE, ATTEMPTS, ISSUED,
                            EXPIRES, REVOKED, VERIFIED)
                    .values(tenantId, order, entry.version(), entry.orderVersion(), entry.policyRevision(), entry.codeCiphertext(),
                            (byte) entry.attempts(), utc(entry.issuedAt()), utc(entry.expiresAt()),
                            utc(entry.revokedAt()), utc(entry.verifiedAt()))
                    .execute();
            return;
        }
        int changed = dsl.update(HANDOFFS)
                .set(VERSION, entry.version())
                .set(ORDER_VERSION, entry.orderVersion())
                .set(POLICY_REVISION, entry.policyRevision())
                .set(CODE, entry.codeCiphertext())
                .set(ATTEMPTS, (byte) entry.attempts())
                .set(ISSUED, utc(entry.issuedAt()))
                .set(EXPIRES, utc(entry.expiresAt()))
                .set(REVOKED, utc(entry.revokedAt()))
                .set(VERIFIED, utc(entry.verifiedAt()))
                .where(TENANT_ID.eq(tenantId).and(ORDER_ID.eq(order)).and(VERSION.eq(expectedVersion))
                        .and(VERIFIED.isNull()))
                .execute();
        if (changed != 1) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("交接码状态已变化，请刷新后重试");
    }
}
