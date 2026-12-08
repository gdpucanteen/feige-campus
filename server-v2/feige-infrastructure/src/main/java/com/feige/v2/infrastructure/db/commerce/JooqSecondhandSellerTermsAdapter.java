package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.bytes;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term;
import com.feige.v2.commerce.port.SecondhandSellerTermsPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AgreementActionPolicy;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jooq.DSLContext;
import org.jooq.Field;

public final class JooqSecondhandSellerTermsAdapter implements SecondhandSellerTermsPort {
    private static final String PUBLICATION_NAME = "secondhand_listing_publication";
    private static final String EVIDENCE_NAME = "secondhand_listing_publication_agreement";
    private static final String ARCHIVE_NAME = "agreement_revision";
    private static final Field<Long> SCHOOL = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> LISTING = field(name("listing_id"), byte[].class);
    private static final Field<Long> VERSION = field(name("listing_version"), Long.class);
    private static final Field<byte[]> SELLER = field(name("seller_id"), byte[].class);
    private static final Field<String> ROLE = field(name("actor_role"), String.class);
    private static final Field<String> ACTION = field(name("action_key"), String.class);
    private static final Field<Long> POLICY = field(name("policy_revision"), Long.class);
    private static final Field<LocalDateTime> PUBLISHED = field(name("published_at"), LocalDateTime.class);
    private static final Field<byte[]> REVISION = field(name("revision_id"), byte[].class);
    private static final Field<byte[]> DIGEST = field(name("content_sha256"), byte[].class);
    private static final Field<Boolean> REQUIRED = field(name("consent_required"), Boolean.class);
    private static final Field<LocalDateTime> CONSENTED = field(name("consented_at"), LocalDateTime.class);

    private final DSLContext dsl;
    private final JooqSecondhandOrderTermsAdapter rules;

    public JooqSecondhandSellerTermsAdapter(DSLContext dsl, JooqSecondhandOrderTermsAdapter rules) {
        this.dsl = dsl;
        this.rules = rules;
    }

    @Override
    public Policy current(boolean lock) {
        return rules.currentTerms(AgreementActionPolicy.SECONDHAND_LISTING_PUBLISH, lock, false);
    }

    @Override
    public String content(Term term) {
        return rules.currentTermsContent(term);
    }

    @Override
    public void record(ActiveTenant seller, SecondhandListing listing, Action action, Policy policy,
                       Set<String> consentedIds, Instant at) {
        var school = seller.tenantId();
        byte[] listingId = bytes(listing.listingId());
        dsl.insertInto(table(name(PUBLICATION_NAME)), SCHOOL, LISTING, VERSION, SELLER, ROLE, ACTION, POLICY, PUBLISHED)
                .values(school, listingId, listing.version(), bytes(seller.actorId()), seller.role().name(), action.name(),
                        policy.revision(), utc(at)).execute();
        if (policy.terms().isEmpty()) return;
        var insert = dsl.insertInto(table(name(EVIDENCE_NAME)), SCHOOL, LISTING, VERSION, REVISION, DIGEST,
                REQUIRED, CONSENTED);
        for (Term term : policy.terms()) {
            insert = insert.values(school, listingId, listing.version(), bytes(PublicId.parse(term.revisionId())),
                    HexFormat.of().parseHex(term.contentSha256()), term.explicitConsentRequired(),
                    consentedIds.contains(term.revisionId()) ? utc(at) : null);
        }
        insert.execute();
    }

    @Override
    public Optional<Publication> find(long school, PublicId listing, PublicId seller, long listingVersion) {
        var scope = SCHOOL.eq(school).and(LISTING.eq(bytes(listing)));
        return dsl.select(VERSION, POLICY, PUBLISHED).from(table(name(PUBLICATION_NAME)))
                .where(scope.and(SELLER.eq(bytes(seller))).and(VERSION.le(listingVersion)))
                .orderBy(VERSION.desc()).limit(1).fetchOptional()
                .map(row -> new Publication(row.value1(), row.value2(), instant(row.value3()),
                        evidence(school, listing, row.value1())));
    }

    private List<Evidence> evidence(long school, PublicId listing, long version) {
        var archiveId = field(name(ARCHIVE_NAME, "id"), byte[].class);
        var docKey = field(name(ARCHIVE_NAME, "doc_key"), String.class);
        var displayVersion = field(name(ARCHIVE_NAME, "doc_version"), String.class);
        var title = field(name(ARCHIVE_NAME, "title"), String.class);
        var published = field(name(ARCHIVE_NAME, "published_at"), LocalDateTime.class);
        var digest = field(name(EVIDENCE_NAME, "content_sha256"), byte[].class);
        var archiveDigest = field(name(ARCHIVE_NAME, "content_sha256"), byte[].class);
        return dsl.select(REVISION, docKey, displayVersion, title, digest, archiveDigest, published, REQUIRED, CONSENTED)
                .from(table(name(EVIDENCE_NAME))).join(table(name(ARCHIVE_NAME))).on(archiveId.eq(REVISION))
                .where(SCHOOL.eq(school).and(LISTING.eq(bytes(listing))).and(VERSION.eq(version)))
                .orderBy(docKey).fetch(row -> {
                    if (!Arrays.equals(row.value5(), row.value6())) {
                        throw ErrorCode.INTERNAL_ERROR.of("卖家条款证据摘要与发布档案不一致");
                    }
                    var term = new Term(id(row.value1()).value(), row.value2(), row.value3(), row.value4(),
                            HexFormat.of().formatHex(row.value5()), instant(row.value7()), Boolean.TRUE.equals(row.value8()));
                    return new Evidence(term, content(term), instant(row.value9()));
                });
    }
}
