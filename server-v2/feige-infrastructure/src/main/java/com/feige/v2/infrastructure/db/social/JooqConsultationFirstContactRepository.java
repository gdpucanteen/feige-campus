package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ConsultationFirstContactRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

public final class JooqConsultationFirstContactRepository implements ConsultationFirstContactRepository {
    private static final Table<?> RATE = table(name("secondhand_dm_first_contact_rate"));
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> BUYER_ID = field(name("buyer_id"), byte[].class);
    private static final Field<LocalDate> BUCKET_DAY = field(name("bucket_day"), LocalDate.class);
    private static final Field<Integer> USED_COUNT = field(name("used_count"), Integer.class);
    private static final Field<Integer> EXISTING_USED_COUNT =
            field(name("secondhand_dm_first_contact_rate", "used_count"), Integer.class);

    private final DSLContext dsl;

    public JooqConsultationFirstContactRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl);
    }

    @Override
    public void lockBuyer(long tenantId, PublicId buyerId, LocalDate day) {
        dsl.insertInto(RATE).set(TENANT_ID, tenantId).set(BUYER_ID, bytes(buyerId))
                .set(BUCKET_DAY, day).set(USED_COUNT, 0)
                .onDuplicateKeyUpdate().set(USED_COUNT, EXISTING_USED_COUNT).execute();
    }

    @Override
    public Optional<LocalDate> reserve(long tenantId, PublicId buyerId, LocalDate day, int limit) {
        Condition scope = TENANT_ID.eq(tenantId).and(BUYER_ID.eq(bytes(buyerId)));
        var row = dsl.select(BUCKET_DAY, USED_COUNT).from(RATE).where(scope).forUpdate().fetchOptional()
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("商品咨询首联计数不存在"));
        LocalDate storedDay = row.value1();
        boolean newDay = day.isAfter(storedDay);
        int used = newDay ? 0 : row.value2();
        if (used >= limit) return Optional.of(storedDay);
        // A clock correction may move now backwards. Keep the newer bucket and its usage.
        dsl.update(RATE).set(BUCKET_DAY, newDay ? day : storedDay).set(USED_COUNT, used + 1).where(scope).execute();
        return Optional.empty();
    }
}
