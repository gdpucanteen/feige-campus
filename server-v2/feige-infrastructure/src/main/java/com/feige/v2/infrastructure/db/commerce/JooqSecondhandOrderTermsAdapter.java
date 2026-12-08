package com.feige.v2.infrastructure.db.commerce;

import com.feige.v2.commerce.port.SecondhandOrderTermsPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AgreementActionPolicy;
import com.feige.v2.platform.operation.AgreementService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

/** Loads current applicable rule revisions and records their immutable order-boundary facts. */
public final class JooqSecondhandOrderTermsAdapter implements SecondhandOrderTermsPort {

    private static final org.jooq.Table<?> EVIDENCE = DSL.table(DSL.name("secondhand_order_agreement"));
    private static final Field<Long> TENANT_ID = DSL.field(DSL.name("tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = DSL.field(DSL.name("order_id"), byte[].class);
    private static final Field<byte[]> BUYER_ID = DSL.field(DSL.name("buyer_id"), byte[].class);
    private static final Field<String> DOC_KEY = DSL.field(DSL.name("doc_key"), String.class);
    private static final Field<byte[]> REVISION_ID = DSL.field(DSL.name("revision_id"), byte[].class);
    private static final Field<String> DOC_VERSION = DSL.field(DSL.name("doc_version"), String.class);
    private static final Field<String> TITLE = DSL.field(DSL.name("title"), String.class);
    private static final Field<byte[]> CONTENT_SHA256 = DSL.field(DSL.name("content_sha256"), byte[].class);
    private static final Field<LocalDateTime> PUBLISHED_AT = DSL.field(DSL.name("published_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> BOUND_AT = DSL.field(DSL.name("bound_at"), LocalDateTime.class);
    private static final Field<Boolean> CONSENT_REQUIRED = DSL.field(DSL.name("explicit_consent_required"), Boolean.class);
    private static final Field<LocalDateTime> CONSENTED_AT = DSL.field(DSL.name("consented_at"), LocalDateTime.class);
    private static final org.jooq.Table<?> CLAUSE = DSL.table(DSL.name("agreement_action_policy_clause")).as("c");
    private static final org.jooq.Table<?> DOCUMENT = DSL.table(DSL.name("agreement_document")).as("d");
    private static final org.jooq.Table<?> REVISION = DSL.table(DSL.name("agreement_revision")).as("r");
    private static final org.jooq.Table<?> POLICY = DSL.table(DSL.name("agreement_action_policy")).as("p");
    private static final Field<String> POLICY_KEY = DSL.field(DSL.name("p", "action_key"), String.class);
    private static final Field<Long> POLICY_REVISION = DSL.field(DSL.name("p", "edit_revision"), Long.class);
    private static final Field<String> CLAUSE_ACTION = DSL.field(DSL.name("c", "action_key"), String.class);
    private static final Field<String> CLAUSE_KEY = DSL.field(DSL.name("c", "doc_key"), String.class);
    private static final Field<Boolean> CLAUSE_CONSENT =
            DSL.field(DSL.name("c", "explicit_consent_required"), Boolean.class);
    private static final Field<String> DOCUMENT_KEY = DSL.field(DSL.name("d", "doc_key"), String.class);
    private static final Field<String> DOCUMENT_VERSION = DSL.field(DSL.name("d", "version"), String.class);
    private static final Field<String> DOCUMENT_STATUS = DSL.field(DSL.name("d", "status"), String.class);
    private static final Field<byte[]> ARCHIVE_ID = DSL.field(DSL.name("r", "id"), byte[].class);
    private static final Field<String> ARCHIVE_KEY = DSL.field(DSL.name("r", "doc_key"), String.class);
    private static final Field<String> ARCHIVE_VERSION = DSL.field(DSL.name("r", "doc_version"), String.class);
    private static final Field<String> ARCHIVE_TITLE = DSL.field(DSL.name("r", "title"), String.class);
    private static final Field<byte[]> ARCHIVE_DIGEST = DSL.field(DSL.name("r", "content_sha256"), byte[].class);
    private static final Field<LocalDateTime> ARCHIVE_TIME =
            DSL.field(DSL.name("r", "published_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final AgreementService agreements;

    public JooqSecondhandOrderTermsAdapter(DSLContext dsl, AgreementService agreements) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.agreements = Objects.requireNonNull(agreements, "agreements");
    }

    @Override
    public List<Term> currentOrderTerms() {
        return currentOrderTerms(false);
    }

    @Override
    public List<Term> lockCurrentOrderTerms() {
        return currentOrderTerms(true);
    }

    @Override
    public String currentTermsContent(Term term) {
        return agreements.getPublishedRevision(term.docKey(), term.revisionId()).content();
    }

    private List<Term> currentOrderTerms(boolean lock) {
        return currentTerms(AgreementActionPolicy.SECONDHAND_ORDER_CREATE, lock, true).terms();
    }

    com.feige.v2.commerce.port.SecondhandSellerTermsPort.Policy currentTerms(String actionKey, boolean lock,
            boolean requireConfigured) {
        // Acquire the policy lock before reading its clauses, in the same order as the editor.
        var policyQuery = dsl.select(POLICY_REVISION).from(POLICY).where(POLICY_KEY.eq(actionKey));
        Long revision = (lock ? policyQuery.forShare() : policyQuery).fetchOne(POLICY_REVISION);
        if (revision == null) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("尚未配置业务适用规则");
        var query = dsl.select(CLAUSE_KEY, CLAUSE_CONSENT, ARCHIVE_ID, ARCHIVE_VERSION,
                        ARCHIVE_TITLE, ARCHIVE_DIGEST, ARCHIVE_TIME)
                .from(CLAUSE)
                .join(DOCUMENT).on(DOCUMENT_KEY.eq(CLAUSE_KEY))
                .leftJoin(REVISION).on(ARCHIVE_KEY.eq(DOCUMENT_KEY).and(ARCHIVE_VERSION.eq(DOCUMENT_VERSION))
                        .and(DOCUMENT_STATUS.eq("PUBLISHED")))
                .where(CLAUSE_ACTION.eq(actionKey))
                .orderBy(DSL.field(DSL.name("c", "sort_order")).asc(), CLAUSE_KEY.asc());
        var rows = lock ? query.forShare().fetch() : query.fetch();
        if (requireConfigured && rows.isEmpty()) throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("尚未配置二手下单适用规则");
        var terms = rows.stream().map(row -> {
            byte[] archiveId = row.get(ARCHIVE_ID);
            if (archiveId == null) throw ErrorCode.CONFLICT.of("适用规则暂时不可用: " + row.get(CLAUSE_KEY));
            return new Term(PublicId.of(UuidBytes.fromBytes(archiveId)).value(), row.get(CLAUSE_KEY),
                    row.get(ARCHIVE_VERSION), row.get(ARCHIVE_TITLE), HexFormat.of().formatHex(row.get(ARCHIVE_DIGEST)),
                    toInstant(row.get(ARCHIVE_TIME)), Boolean.TRUE.equals(row.get(CLAUSE_CONSENT)));
        }).toList();
        return new com.feige.v2.commerce.port.SecondhandSellerTermsPort.Policy(revision, terms);
    }

    @Override
    public void bindToOrder(long tenantId, PublicId orderId, PublicId buyerId, List<Term> terms,
                            List<String> consentedRevisionIds, Instant boundAt) {
        for (Term term : terms) {
            LocalDateTime consentedAt = consentedRevisionIds.contains(term.revisionId())
                    ? toDateTime(boundAt) : null;
            dsl.insertInto(EVIDENCE)
                    .columns(TENANT_ID, ORDER_ID, BUYER_ID, DOC_KEY, REVISION_ID, DOC_VERSION, TITLE,
                            CONTENT_SHA256, PUBLISHED_AT, BOUND_AT, CONSENT_REQUIRED, CONSENTED_AT)
                    .values(tenantId, UuidBytes.toBytes(orderId.uuid()), UuidBytes.toBytes(buyerId.uuid()),
                            term.docKey(), UuidBytes.toBytes(PublicId.of(java.util.UUID.fromString(term.revisionId())).uuid()),
                            term.version(), term.title(), HexFormat.of().parseHex(term.contentSha256()),
                            toDateTime(term.publishedAt()), toDateTime(boundAt), term.explicitConsentRequired(), consentedAt)
                    .execute();
        }
    }

    @Override
    public List<Evidence> findForOrder(long tenantId, PublicId orderId) {
        Field<byte[]> digest = DSL.field(DSL.name("secondhand_order_agreement", "content_sha256"), byte[].class);
        Field<String> key = DSL.field(DSL.name("secondhand_order_agreement", "doc_key"), String.class);
        Field<String> version = DSL.field(DSL.name("secondhand_order_agreement", "doc_version"), String.class);
        Field<String> title = DSL.field(DSL.name("secondhand_order_agreement", "title"), String.class);
        Field<LocalDateTime> published = DSL.field(
                DSL.name("secondhand_order_agreement", "published_at"), LocalDateTime.class);
        return dsl.select(key.as(DOC_KEY), REVISION_ID, version.as(DOC_VERSION), title.as(TITLE),
                        digest.as(CONTENT_SHA256), published.as(PUBLISHED_AT), CONSENT_REQUIRED, BOUND_AT,
                        CONSENTED_AT, ARCHIVE_DIGEST.as("archive_digest"))
                .from(EVIDENCE)
                .join(REVISION).on(ARCHIVE_ID.eq(REVISION_ID))
                .where(TENANT_ID.eq(tenantId).and(ORDER_ID.eq(UuidBytes.toBytes(orderId.uuid()))))
                .orderBy(key.asc())
                .fetch(this::toEvidence);
    }

    private Evidence toEvidence(Record row) {
        if (!Arrays.equals(row.get(CONTENT_SHA256), row.get("archive_digest", byte[].class))) {
            throw ErrorCode.INTERNAL_ERROR.of("订单条款与发布存档的正文摘要不一致");
        }
        Term term = new Term(PublicId.of(UuidBytes.fromBytes(row.get(REVISION_ID))).value(),
                        row.get(DOC_KEY), row.get(DOC_VERSION), row.get(TITLE),
                HexFormat.of().formatHex(row.get(CONTENT_SHA256)), toInstant(row.get(PUBLISHED_AT)),
                Boolean.TRUE.equals(row.get(CONSENT_REQUIRED)));
        return new Evidence(term, currentTermsContent(term), toInstant(row.get(BOUND_AT)), toInstant(row.get(CONSENTED_AT)));
    }

    private static LocalDateTime toDateTime(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
