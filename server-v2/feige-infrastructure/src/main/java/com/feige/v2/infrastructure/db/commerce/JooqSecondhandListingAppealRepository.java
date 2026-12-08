package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandListingAppealRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** 二手商品申诉、裁决和附件引用的 append-only jOOQ 仓储。 */
public final class JooqSecondhandListingAppealRepository implements SecondhandListingAppealRepository {

    private static final Table<?> APPEAL = table(name("secondhand_listing_appeal"));
    private static final Table<?> DECISION = table(name("secondhand_listing_appeal_decision"));
    private static final Table<?> MEDIA = table(name("secondhand_listing_appeal_media"));
    private static final Field<byte[]> ID = field(name("secondhand_listing_appeal", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_listing_appeal", "tenant_id"), Long.class);
    private static final Field<byte[]> LISTING_ID = field(name("secondhand_listing_appeal", "listing_id"), byte[].class);
    private static final Field<byte[]> REVIEW_ID = field(name("secondhand_listing_appeal", "source_review_id"), byte[].class);
    private static final Field<byte[]> SELLER_ID = field(name("secondhand_listing_appeal", "seller_id"), byte[].class);
    private static final Field<String> SUBMISSION = field(name("secondhand_listing_appeal", "submission_text"), String.class);
    private static final Field<LocalDateTime> SUBMITTED_AT = field(name("secondhand_listing_appeal", "submitted_at"), LocalDateTime.class);
    private static final Field<byte[]> DECISION_ID = field(name("secondhand_listing_appeal_decision", "id"), byte[].class);
    private static final Field<byte[]> DECISION_APPEAL_ID = field(name("secondhand_listing_appeal_decision", "appeal_id"), byte[].class);
    private static final Field<Long> DECISION_TENANT_ID = field(name("secondhand_listing_appeal_decision", "tenant_id"), Long.class);
    private static final Field<byte[]> REVIEWER_ID = field(name("secondhand_listing_appeal_decision", "reviewer_id"), byte[].class);
    private static final Field<String> OUTCOME = field(name("secondhand_listing_appeal_decision", "outcome"), String.class);
    private static final Field<String> REASON = field(name("secondhand_listing_appeal_decision", "reason"), String.class);
    private static final Field<LocalDateTime> DECIDED_AT = field(name("secondhand_listing_appeal_decision", "decided_at"), LocalDateTime.class);
    private static final Field<Long> EXPECTED_LISTING_VERSION = field(name("secondhand_listing_appeal_decision", "expected_listing_version"), Long.class);
    private static final Field<byte[]> MEDIA_APPEAL_ID = field(name("secondhand_listing_appeal_media", "appeal_id"), byte[].class);
    private static final Field<Long> MEDIA_TENANT_ID = field(name("secondhand_listing_appeal_media", "tenant_id"), Long.class);
    private static final Field<byte[]> MEDIA_ID = field(name("secondhand_listing_appeal_media", "media_id"), byte[].class);
    private static final Field<Integer> POSITION = field(name("secondhand_listing_appeal_media", "position"), Integer.class);

    private final DSLContext dsl;

    public JooqSecondhandListingAppealRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void insertSubmission(Appeal appeal) {
        dsl.insertInto(APPEAL)
                .set(ID, UuidBytes.toBytes(appeal.appealId().uuid()))
                .set(TENANT_ID, appeal.tenantId())
                .set(LISTING_ID, UuidBytes.toBytes(appeal.listingId().uuid()))
                .set(REVIEW_ID, UuidBytes.toBytes(appeal.sourceReviewId().uuid()))
                .set(SELLER_ID, UuidBytes.toBytes(appeal.sellerId().uuid()))
                .set(SUBMISSION, appeal.submissionText())
                .set(SUBMITTED_AT, utc(appeal.submittedAt()))
                .execute();
    }

    @Override
    public void insertMedia(long tenantId, PublicId appealId, List<PublicId> mediaIds) {
        for (int index = 0; index < mediaIds.size(); index++) {
            dsl.insertInto(MEDIA)
                    .set(MEDIA_TENANT_ID, tenantId)
                    .set(MEDIA_APPEAL_ID, UuidBytes.toBytes(appealId.uuid()))
                    .set(MEDIA_ID, UuidBytes.toBytes(mediaIds.get(index).uuid()))
                    .set(POSITION, index)
                    .execute();
        }
    }

    @Override
    public Optional<Appeal> findByReviewDecision(long tenantId, PublicId reviewDecisionId) {
        return dsl.select(ID).from(APPEAL)
                .where(TENANT_ID.eq(tenantId).and(REVIEW_ID.eq(UuidBytes.toBytes(reviewDecisionId.uuid()))))
                .fetchOptional(row -> id(row.get(ID)))
                .flatMap(appealId -> findByIdInTenant(tenantId, appealId));
    }

    @Override
    public Optional<Appeal> findByIdInTenant(long tenantId, PublicId appealId) {
        return load(tenantId, appealId, false);
    }

    @Override
    public Optional<Appeal> findByIdInTenantForUpdate(long tenantId, PublicId appealId) {
        return load(tenantId, appealId, true);
    }

    private Optional<Appeal> load(long tenantId, PublicId appealId, boolean lock) {
        var query = dsl.select(ID, TENANT_ID, LISTING_ID, REVIEW_ID, SELLER_ID, SUBMISSION, SUBMITTED_AT)
                .from(APPEAL).where(TENANT_ID.eq(tenantId).and(ID.eq(UuidBytes.toBytes(appealId.uuid()))));
        var row = lock ? query.forUpdate().fetchOptional() : query.fetchOptional();
        if (row.isEmpty()) return Optional.empty();
        var submission = row.get();
        var decision = dsl.select(DECISION_ID, REVIEWER_ID, OUTCOME, REASON, DECIDED_AT)
                .from(DECISION)
                .where(DECISION_TENANT_ID.eq(tenantId)
                        .and(DECISION_APPEAL_ID.eq(UuidBytes.toBytes(appealId.uuid()))))
                .fetchOptional();
        List<PublicId> attachments = mediaIds(tenantId, appealId);
        return Optional.of(new Appeal(id(submission.get(ID)), submission.get(TENANT_ID),
                id(submission.get(LISTING_ID)), id(submission.get(REVIEW_ID)), id(submission.get(SELLER_ID)),
                submission.get(SUBMISSION), instant(submission.get(SUBMITTED_AT)), attachments,
                decision.map(item -> Outcome.valueOf(item.get(OUTCOME))).orElse(null),
                decision.map(item -> id(item.get(REVIEWER_ID))).orElse(null),
                decision.map(item -> instant(item.get(DECIDED_AT))).orElse(null),
                decision.map(item -> item.get(REASON)).orElse(null)));
    }

    @Override
    public Optional<Appeal> findLatestForListing(long tenantId, PublicId listingId) {
        return dsl.select(ID).from(APPEAL)
                .where(TENANT_ID.eq(tenantId).and(LISTING_ID.eq(UuidBytes.toBytes(listingId.uuid()))))
                .orderBy(SUBMITTED_AT.desc(), ID.desc()).limit(1)
                .fetchOptional(row -> id(row.get(ID)))
                .flatMap(appealId -> findByIdInTenant(tenantId, appealId));
    }

    @Override
    public List<PublicId> mediaIds(long tenantId, PublicId appealId) {
        return dsl.select(MEDIA_ID).from(MEDIA)
                .where(MEDIA_TENANT_ID.eq(tenantId)
                        .and(MEDIA_APPEAL_ID.eq(UuidBytes.toBytes(appealId.uuid()))))
                .orderBy(POSITION.asc())
                .fetch(row -> id(row.get(MEDIA_ID)));
    }

    @Override
    public void appendDecision(DecisionRecord decision) {
        dsl.insertInto(DECISION)
                .set(DECISION_ID, UuidBytes.toBytes(decision.decisionId().uuid()))
                .set(DECISION_TENANT_ID, decision.tenantId())
                .set(DECISION_APPEAL_ID, UuidBytes.toBytes(decision.appealId().uuid()))
                .set(REVIEWER_ID, UuidBytes.toBytes(decision.reviewerId().uuid()))
                .set(OUTCOME, decision.outcome().name())
                .set(REASON, decision.reason())
                .set(DECIDED_AT, utc(decision.decidedAt()))
                .set(EXPECTED_LISTING_VERSION, decision.expectedListingVersion())
                .execute();
    }

    @Override
    public CursorPage<Appeal> pagePending(long tenantId, String cursor, int limit) {
        var condition = TENANT_ID.eq(tenantId).and(notExists(dsl.selectOne().from(DECISION)
                .where(DECISION_TENANT_ID.eq(tenantId)
                        .and(DECISION_APPEAL_ID.eq(field(name("secondhand_listing_appeal", "id"), byte[].class))))));
        if (cursor != null && !cursor.isBlank()) {
            if (!PublicId.isValid(cursor)) throw ErrorCode.VALIDATION_FAILED.of("申诉游标必须是合法资源 ID");
            condition = condition.and(ID.gt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        var rows = dsl.select(ID, TENANT_ID, LISTING_ID, REVIEW_ID, SELLER_ID, SUBMISSION, SUBMITTED_AT)
                .from(APPEAL).where(condition).orderBy(ID.asc()).limit(limit + 1).fetch();
        boolean hasMore = rows.size() > limit;
        List<Appeal> page = rows.stream().limit(limit).map(row -> new Appeal(id(row.get(ID)), row.get(TENANT_ID),
                id(row.get(LISTING_ID)), id(row.get(REVIEW_ID)), id(row.get(SELLER_ID)), row.get(SUBMISSION),
                instant(row.get(SUBMITTED_AT)), List.of(), null, null, null, null)).toList();
        String next = hasMore && !page.isEmpty() ? page.getLast().appealId().value() : null;
        return new CursorPage<>(page, next, hasMore);
    }

    private static PublicId id(byte[] value) {
        return new PublicId(UuidBytes.fromBytes(value));
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
