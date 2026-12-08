package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandListingReviewRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;

/**
 * {@code secondhand_listing_review}（V43）的 jOOQ 仓储：append-only，只提供插入。
 * 决策的恰好一次在商品状态 CAS 上，本表失败的唯一方式是 IO 错误——直接上抛。
 */
public final class JooqSecondhandListingReviewRepository implements SecondhandListingReviewRepository {

    private static final Field<byte[]> ID =
            field(name("secondhand_listing_review", "id"), byte[].class);
    private static final Field<Long> TENANT_ID =
            field(name("secondhand_listing_review", "tenant_id"), Long.class);
    private static final Field<byte[]> LISTING_ID =
            field(name("secondhand_listing_review", "listing_id"), byte[].class);
    private static final Field<byte[]> REVIEWER_ID =
            field(name("secondhand_listing_review", "reviewer_id"), byte[].class);
    private static final Field<String> DECISION =
            field(name("secondhand_listing_review", "decision"), String.class);
    private static final Field<String> REASON =
            field(name("secondhand_listing_review", "reason"), String.class);
    private static final Field<LocalDateTime> DECISION_AT =
            field(name("secondhand_listing_review", "decision_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandListingReviewRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public java.util.Optional<ReviewRecord> findLatestForListing(long tenantId, PublicId listingId) {
        return dsl.select(ID, TENANT_ID, LISTING_ID, REVIEWER_ID, DECISION, REASON, DECISION_AT)
                .from(table(name("secondhand_listing_review")))
                .where(TENANT_ID.eq(tenantId).and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid()))))
                .orderBy(DECISION_AT.desc(), ID.desc())
                .limit(1)
                .fetchOptional(row -> new ReviewRecord(new PublicId(UuidBytes.fromBytes(row.get(ID))),
                        row.get(TENANT_ID), new PublicId(UuidBytes.fromBytes(row.get(LISTING_ID))),
                        new PublicId(UuidBytes.fromBytes(row.get(REVIEWER_ID))),
                        ReviewRecord.Decision.valueOf(row.get(DECISION)), row.get(REASON),
                        row.get(DECISION_AT).toInstant(java.time.ZoneOffset.UTC)));
    }

    @Override
    public java.util.Optional<ReviewRecord> findDecisionForUpdate(long tenantId, PublicId listingId,
                                                                   PublicId reviewDecisionId) {
        return dsl.select(ID, TENANT_ID, LISTING_ID, REVIEWER_ID, DECISION, REASON, DECISION_AT)
                .from(table(name("secondhand_listing_review")))
                .where(TENANT_ID.eq(tenantId)
                        .and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid())))
                        .and(ID.eq(UuidBytes.toBytes(reviewDecisionId.uuid()))))
                .forUpdate()
                .fetchOptional(row -> new ReviewRecord(new PublicId(UuidBytes.fromBytes(row.get(ID))),
                        row.get(TENANT_ID), new PublicId(UuidBytes.fromBytes(row.get(LISTING_ID))),
                        new PublicId(UuidBytes.fromBytes(row.get(REVIEWER_ID))),
                        ReviewRecord.Decision.valueOf(row.get(DECISION)), row.get(REASON),
                        row.get(DECISION_AT).toInstant(java.time.ZoneOffset.UTC)));
    }

    @Override
    public void insert(ReviewRecord record) {
        Objects.requireNonNull(record, "record");
        dsl.insertInto(table(name("secondhand_listing_review")))
                .set(ID, UuidBytes.toBytes(record.recordId().uuid()))
                .set(TENANT_ID, record.tenantId())
                .set(LISTING_ID, UuidBytes.toBytes(record.listingId().uuid()))
                .set(REVIEWER_ID, UuidBytes.toBytes(record.reviewerId().uuid()))
                .set(DECISION, record.decision().name())
                .set(REASON, record.reason())
                .set(DECISION_AT, LocalDateTime.ofInstant(record.decisionAt(), java.time.ZoneOffset.UTC))
                .execute();
    }
}
