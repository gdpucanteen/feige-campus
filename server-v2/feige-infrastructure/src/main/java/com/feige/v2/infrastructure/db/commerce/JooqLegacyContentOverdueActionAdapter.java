package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import com.feige.v2.commerce.port.LegacyContentOverdueActionPort;
import com.feige.v2.commerce.port.LegacyContentOverdueAuditRepository;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.growth.GrowthEventPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.social.port.CommentPinLifecyclePort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** Row-locked content transition and append-only audit in one MySQL transaction. */
public final class JooqLegacyContentOverdueActionAdapter implements LegacyContentOverdueActionPort {
    private static final Table<?> LISTINGS = table(name("secondhand_listing"));
    private static final Table<?> ORDERS = table(name("secondhand_order"));
    private static final Table<?> ARBITRATION = table(name("arbitration_case"));
    private static final Table<?> LISTING_COMMENTS = table(name("secondhand_listing_comment"));
    private static final Table<?> FORUM_COMMENTS = table(name("content_comment"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> CONTENT_ID = field(name("content_id"), byte[].class);
    private static final Field<byte[]> LISTING_ID = field(name("listing_id"), byte[].class);
    private static final Field<byte[]> AUTHOR_ID = field(name("author_id"), byte[].class);
    private static final Field<Long> TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<Boolean> ANONYMOUS = field(name("anonymous"), Boolean.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<byte[]> ORDER_LISTING_ID = field(name("listing_id"), byte[].class);
    private static final Field<byte[]> ARBITRATION_ORDER_ID = field(name("order_id"), byte[].class);
    private static final Field<byte[]> ORDER_ID = field(name("secondhand_order", "id"), byte[].class);
    private static final Field<Long> ORDER_TENANT = field(name("secondhand_order", "tenant_id"), Long.class);
    private static final Field<byte[]> CASE_ORDER_ID = field(name("arbitration_case", "order_id"), byte[].class);
    private static final Field<String> CASE_STATE = field(name("arbitration_case", "state"), String.class);
    private static final Field<String> ORDER_KIND = field(name("arbitration_case", "order_kind"), String.class);

    private final DSLContext dsl;
    private final UnitOfWork unitOfWork;
    private final LegacyContentOverdueAuditRepository audits;
    private final CommentPinLifecyclePort commentPins;
    private final GrowthEventPort growth;

    public JooqLegacyContentOverdueActionAdapter(DSLContext dsl, UnitOfWork unitOfWork,
                                                 LegacyContentOverdueAuditRepository audits,
                                                 CommentPinLifecyclePort commentPins,
                                                 GrowthEventPort growth) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.audits = Objects.requireNonNull(audits, "audits");
        this.commentPins = Objects.requireNonNull(commentPins, "commentPins");
        this.growth = Objects.requireNonNull(growth, "growth");
    }

    @Override
    public boolean apply(Request request) {
        Objects.requireNonNull(request, "request");
        if (request.actedAt().isBefore(request.responseDeadline())) return false;
        return unitOfWork.inTransaction(() -> switch (request.contentFamily()) {
            case SECONDHAND_LISTING -> removeListing(request);
            case SECONDHAND_COMMENT -> deleteListingComment(request);
            case FORUM_COMMENT -> deleteForumComment(request);
        });
    }

    private boolean removeListing(Request request) {
        byte[] id = UuidBytes.toBytes(request.contentId().uuid());
        var row = dsl.select(STATE, ANONYMOUS, VERSION).from(LISTINGS)
                .where(ID.eq(id)).and(TENANT.eq(request.tenantId()))
                .and(DELETED_AT.isNull()).forUpdate().fetchOne();
        if (row == null || !Boolean.TRUE.equals(row.get(ANONYMOUS))
                || !"ON_SALE".equals(row.get(STATE, String.class))) return false;
        // Existing order facts remain available for refund/settlement and arbitration for their full lifetime.
        boolean hasOrder = dsl.fetchExists(dsl.selectOne().from(ORDERS)
                .where(ORDER_TENANT.eq(request.tenantId())).and(ORDER_LISTING_ID.eq(id)));
        if (hasOrder) return false;
        // A second guard documents the arbitration invariant and protects legacy/orphan order projections.
        boolean hasOpenArbitration = dsl.fetchExists(dsl.selectOne().from(ARBITRATION)
                .where(ORDER_KIND.eq("SECONDHAND")).and(CASE_STATE.in("OPEN", "AWAITING_EVIDENCE"))
                .and(CASE_ORDER_ID.in(dsl.select(ORDER_ID).from(ORDERS)
                        .where(ORDER_TENANT.eq(request.tenantId())).and(ORDER_LISTING_ID.eq(id)))));
        if (hasOpenArbitration) return false;
        int updated = dsl.update(LISTINGS).set(STATE, "REMOVED")
                .set(VERSION, row.get(VERSION, Long.class) + 1)
                .set(UPDATED_AT, utc(request.actedAt()))
                .where(ID.eq(id)).and(TENANT.eq(request.tenantId())).and(STATE.eq("ON_SALE"))
                .and(ANONYMOUS.isTrue()).and(DELETED_AT.isNull())
                .and(VERSION.eq(row.get(VERSION, Long.class))).execute();
        return recordIfChanged(updated, request, "ON_SALE");
    }

    private boolean deleteListingComment(Request request) {
        return deleteComment(LISTING_COMMENTS, request, "PUBLISHED");
    }

    private boolean deleteForumComment(Request request) {
        return deleteComment(FORUM_COMMENTS, request, "POLICY_HIDDEN");
    }

    private boolean deleteComment(Table<?> table, Request request, String expectedState) {
        byte[] id = UuidBytes.toBytes(request.contentId().uuid());
        boolean forumComment = request.contentFamily() == ContentFamily.FORUM_COMMENT;
        Field<byte[]> parentId = forumComment ? CONTENT_ID : LISTING_ID;
        var columns = new java.util.ArrayList<org.jooq.SelectFieldOrAsterisk>(
                java.util.List.of(STATE, ANONYMOUS, DELETED_AT, parentId, AUTHOR_ID));
        if (forumComment) columns.add(VERSION);
        var row = dsl.select(columns).from(table)
                .where(ID.eq(id)).and(TENANT.eq(request.tenantId())).forUpdate().fetchOne();
        if (row == null || !Boolean.TRUE.equals(row.get(ANONYMOUS)) || row.get(DELETED_AT) != null) return false;
        String sourceState = row.get(STATE, String.class);
        boolean allowed = request.contentFamily() == ContentFamily.FORUM_COMMENT
                ? "POLICY_HIDDEN".equals(sourceState) || "PUBLISHED".equals(sourceState)
                : "PUBLISHED".equals(sourceState)
                    || "POLICY_HIDDEN".equals(sourceState);
        if (!allowed) return false;
        var update = dsl.update(table).set(STATE, "DELETED").set(DELETED_AT, utc(request.actedAt()));
        var condition = ID.eq(id).and(TENANT.eq(request.tenantId())).and(ANONYMOUS.isTrue())
                .and(STATE.eq(sourceState)).and(DELETED_AT.isNull());
        if (forumComment) {
            // Row locks serialize current writers; advancing the version also fences previously loaded edits.
            long version = row.get(VERSION);
            update.set(VERSION, version + 1);
            condition = condition.and(VERSION.eq(version));
        }
        int updated = update.where(condition).execute();
        if (updated == 1 && request.contentFamily() == ContentFamily.FORUM_COMMENT) {
            commentPins.deactivateForComment(request.tenantId(),
                    com.feige.v2.kernel.id.PublicId.of(UuidBytes.fromBytes(row.get(parentId))),
                    request.contentId(), "DELETED", request.operatorId());
        }
        // SOFT_DELETE is a visibility transition. Keep body and comment_media for audit (V64),
        // just as ordinary comment deletion does; media destruction requires its own retention policy.
        if (updated == 1) growth.revokeAwardedPoints(
                com.feige.v2.kernel.id.PublicId.of(UuidBytes.fromBytes(row.get(AUTHOR_ID))),
                "COMMENT", "comment:" + request.contentId().value());
        return recordIfChanged(updated, request, sourceState);
    }

    private boolean recordIfChanged(int updated, Request request, String sourceState) {
        if (updated == 0) return false;
        var family = switch (request.contentFamily()) {
            case SECONDHAND_LISTING -> LegacyContentOverdueAuditRepository.ContentFamily.SECONDHAND_LISTING;
            case SECONDHAND_COMMENT -> LegacyContentOverdueAuditRepository.ContentFamily.SECONDHAND_COMMENT;
            case FORUM_COMMENT -> LegacyContentOverdueAuditRepository.ContentFamily.FORUM_COMMENT;
        };
        boolean recorded = audits.append(new LegacyContentOverdueAuditRepository.ActionAudit(request.tenantId(),
                family, request.contentId(), LegacyContentOverdueAuditRepository.Action.SOFT_DELETE, sourceState,
                request.firstNoticeAt(), request.responseDeadline(), request.actedAt(), request.operatorId(),
                request.policyRevision()));
        if (!recorded) throw new IllegalStateException("legacy overdue state changed without a new audit record");
        return true;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
