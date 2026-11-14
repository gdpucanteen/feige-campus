package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_listing_errand_bearer} 的 jOOQ 仓储（V166）。
 *
 * <p>写是"覆盖同一条"（更新命中就更新，否则插入）：发布重放、编辑保存都不应该长出第二行。
 * 读不到行就是"卖家没选过"，返回空由调用方回落后台默认承担方，而不是在这里替卖家选。
 */
public final class JooqSecondhandListingErrandBearerRepository implements SecondhandListingErrandBearerRepository {

    private static final Table<?> TERMS = table(name("secondhand_listing_errand_bearer"));

    private static final Field<byte[]> T_LISTING = field(name("secondhand_listing_errand_bearer", "listing_id"),
            byte[].class);
    private static final Field<Long> T_TENANT = field(name("secondhand_listing_errand_bearer", "tenant_id"),
            Long.class);
    private static final Field<String> T_BEARER = field(name("secondhand_listing_errand_bearer", "fee_bearer"),
            String.class);
    private static final Field<LocalDateTime> T_CREATED = field(name("secondhand_listing_errand_bearer", "created_at"),
            LocalDateTime.class);
    private static final Field<LocalDateTime> T_UPDATED = field(name("secondhand_listing_errand_bearer", "updated_at"),
            LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandListingErrandBearerRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<FeeBearer> find(long tenantId, PublicId listingId) {
        if (tenantId <= 0 || listingId == null) {
            return Optional.empty();
        }
        Optional<? extends Record> row = dsl.select(T_BEARER)
                .from(TERMS)
                .where(T_LISTING.eq(UuidBytes.toBytes(listingId.uuid())).and(T_TENANT.eq(tenantId)))
                .fetchOptional();
        // 库里出现非法值（手工改库）按"没选过"处理：这里不替卖家猜一个承担方，交给后台默认。
        return row.map(record -> record.get(T_BEARER)).flatMap(JooqSecondhandListingErrandBearerRepository::parse);
    }

    private static Optional<FeeBearer> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim();
        for (FeeBearer bearer : FeeBearer.values()) {
            if (bearer.name().equals(normalized)) {
                return Optional.of(bearer);
            }
        }
        return Optional.empty();
    }

    @Override
    public void save(long tenantId, PublicId listingId, FeeBearer bearer, Instant at) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(bearer, "bearer");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("商品跑腿承担方缺少租户归属");
        }
        LocalDateTime now = utc(at == null ? Instant.now() : at);
        byte[] id = UuidBytes.toBytes(listingId.uuid());
        int updated = dsl.update(TERMS)
                .set(T_BEARER, bearer.name())
                .set(T_UPDATED, now)
                .where(T_LISTING.eq(id).and(T_TENANT.eq(tenantId)))
                .execute();
        if (updated == 0) {
            dsl.insertInto(TERMS)
                    .set(T_LISTING, id)
                    .set(T_TENANT, tenantId)
                    .set(T_BEARER, bearer.name())
                    .set(T_CREATED, now)
                    .set(T_UPDATED, now)
                    .execute();
        }
    }
}
