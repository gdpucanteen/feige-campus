package com.feige.v2.infrastructure.db.commerce;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import com.feige.v2.commerce.port.ListingViewPort;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code secondhand_listing_view_user}（V149，2026-11-06）的 jOOQ 适配器：
 * 二手商品 UV/新用户维度的唯一事实，与内容域 {@code JooqContentViewAdapter} 同构对称。
 */
public final class JooqListingViewAdapter implements ListingViewPort {

    private final DSLContext dsl;

    public JooqListingViewAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean record(long tenantId, PublicId listingId, PublicId accountId, Instant now) {
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(accountId, "accountId");
        try {
            dsl.insertInto(DSL.table(name("secondhand_listing_view_user")))
                    .set(field(name("listing_id"), byte[].class), UuidBytes.toBytes(listingId.uuid()))
                    .set(field(name("tenant_id"), Long.class), tenantId)
                    .set(field(name("account_id"), byte[].class), UuidBytes.toBytes(accountId.uuid()))
                    .set(field(name("first_view_at"), LocalDateTime.class), utc(now))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (DuplicateKeys.isDuplicateKey(ex)) {
                return false;
            }
            throw ex;
        }
    }

    @Override
    public long countViewers(PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        Long total = dsl.selectCount()
                .from(DSL.table(name("secondhand_listing_view_user")))
                .where(field(name("listing_id")).eq(UuidBytes.toBytes(listingId.uuid())))
                .fetchOne(r -> r.get(0, Long.class));
        return total == null ? 0L : total;
    }

    @Override
    public long countNewViewersSince(PublicId listingId, Instant since) {
        Objects.requireNonNull(listingId, "listingId");
        Long total = dsl.selectCount()
                .from(DSL.table(name("secondhand_listing_view_user")))
                .where(field(name("listing_id")).eq(UuidBytes.toBytes(listingId.uuid())))
                .and(field(name("first_view_at")).ge(utc(since)))
                .fetchOne(r -> r.get(0, Long.class));
        return total == null ? 0L : total;
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null
                : LocalDateTime.ofInstant(instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC);
    }
}
