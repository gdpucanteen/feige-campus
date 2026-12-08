package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort;
import com.feige.v2.commerce.port.SecondhandLegacyRepublishPort.ConsentRecord;
import org.jooq.DSLContext;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/** 历史匿名商品实名重发的 append-only 同意与来源映射。 */
public final class JooqSecondhandLegacyRepublishRepository implements SecondhandLegacyRepublishPort {

    private static final Table<?> TABLE = table(name("secondhand_legacy_republish_consent"));
    private static final Field<Long> TENANT = field(name("secondhand_legacy_republish_consent", "tenant_id"),
            Long.class);
    private static final Field<byte[]> SOURCE = field(name("secondhand_legacy_republish_consent", "source_listing_id"),
            byte[].class);
    private static final Field<byte[]> TARGET = field(name("secondhand_legacy_republish_consent", "republished_listing_id"),
            byte[].class);
    private static final Field<byte[]> SELLER = field(name("secondhand_legacy_republish_consent", "seller_id"),
            byte[].class);
    private static final Field<Long> SOURCE_VERSION = field(name("secondhand_legacy_republish_consent", "source_version"),
            Long.class);
    private static final Field<String> CONSENT_VERSION = field(name("secondhand_legacy_republish_consent", "consent_version"),
            String.class);
    private static final Field<LocalDateTime> CONSENTED_AT = field(name("secondhand_legacy_republish_consent", "consented_at"),
            LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandLegacyRepublishRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ConsentRecord> findBySource(long tenantId, com.feige.v2.kernel.id.PublicId sourceListingId) {
        Record row = dsl.select(TENANT, SOURCE, TARGET, SELLER, SOURCE_VERSION, CONSENT_VERSION, CONSENTED_AT)
                .from(TABLE)
                .where(TENANT.eq(tenantId))
                .and(SOURCE.eq(bytes(sourceListingId)))
                .fetchOne();
        if (row == null) return Optional.empty();
        return Optional.of(map(row));
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<ConsentRecord> page(
            long tenantId, com.feige.v2.kernel.id.PublicId sellerId,
            com.feige.v2.kernel.id.PublicId cursor, int limit) {
        if (tenantId <= 0 || limit < 1 || limit > 100) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("实名重发审计分页参数无效");
        }
        Condition scope = TENANT.eq(tenantId);
        if (sellerId != null) scope = scope.and(SELLER.eq(bytes(sellerId)));
        if (cursor != null) scope = scope.and(TARGET.lt(bytes(cursor)));
        List<? extends Record> rows = dsl.select(TENANT, SOURCE, TARGET, SELLER, SOURCE_VERSION, CONSENT_VERSION, CONSENTED_AT)
                .from(TABLE)
                .where(scope)
                .orderBy(TARGET.desc())
                .limit(limit + 1)
                .fetch();
        boolean hasMore = rows.size() > limit;
        List<ConsentRecord> items = new ArrayList<>(Math.min(rows.size(), limit));
        for (int i = 0; i < Math.min(rows.size(), limit); i++) items.add(map(rows.get(i)));
        String next = hasMore && !items.isEmpty() ? items.get(items.size() - 1).republishedListingId().value() : null;
        return new com.feige.v2.kernel.pagination.CursorPage<>(items, next, hasMore);
    }

    private ConsentRecord map(Record row) {
        var sourceListingId = id(row.get(SOURCE));
        return new ConsentRecord(
                requireColumn(row.get(TENANT), "tenant_id", "实名重发同意", sourceListingId),
                requireColumn(id(row.get(SOURCE)), "source_listing_id", "实名重发同意", sourceListingId),
                requireColumn(id(row.get(TARGET)), "republished_listing_id", "实名重发同意", sourceListingId),
                requireColumn(id(row.get(SELLER)), "seller_id", "实名重发同意", sourceListingId),
                requireColumn(row.get(SOURCE_VERSION), "source_version", "实名重发同意", sourceListingId),
                requireColumn(row.get(CONSENT_VERSION), "consent_version", "实名重发同意", sourceListingId),
                requireInstant(row.get(CONSENTED_AT), "consented_at", "实名重发同意", sourceListingId.value()));
    }

    @Override
    public boolean insert(ConsentRecord record) {
        Objects.requireNonNull(record, "record");
        try {
            dsl.insertInto(TABLE)
                    .set(TENANT, record.tenantId())
                    .set(SOURCE, bytes(record.sourceListingId()))
                    .set(TARGET, bytes(record.republishedListingId()))
                    .set(SELLER, bytes(record.sellerId()))
                    .set(SOURCE_VERSION, record.sourceVersion())
                    .set(CONSENT_VERSION, record.consentVersion())
                    .set(CONSENTED_AT, utc(record.consentedAt()))
                    .execute();
            return true;
        } catch (RuntimeException failure) {
            if (isDuplicateKey(failure)) return false;
            throw failure;
        }
    }
}
