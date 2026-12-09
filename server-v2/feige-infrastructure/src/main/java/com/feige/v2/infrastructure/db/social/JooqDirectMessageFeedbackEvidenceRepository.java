package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.DirectMessageFeedbackEvidencePort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/** jOOQ persistence for the immutable support-ticket to direct-message report association. */
public final class JooqDirectMessageFeedbackEvidenceRepository implements DirectMessageFeedbackEvidencePort {
    private static final Table<?> LINK = table(name("feedback_ticket_dm_report_link"));
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> TICKET_ID = field(name("feedback_ticket_id"), byte[].class);
    private static final Field<byte[]> REPORT_ID = field(name("report_id"), byte[].class);
    private static final Field<byte[]> LINKED_BY = field(name("linked_by"), byte[].class);
    private static final Field<LocalDateTime> LINKED_AT = field(name("linked_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqDirectMessageFeedbackEvidenceRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<PublicId> findReportId(long tenantId, PublicId feedbackTicketId) {
        byte[] raw = dsl.select(REPORT_ID).from(LINK)
                .where(TENANT_ID.eq(tenantId).and(TICKET_ID.eq(bytes(feedbackTicketId))))
                .fetchOne(REPORT_ID);
        return Optional.ofNullable(raw).map(SocialValues::id);
    }

    @Override
    public Optional<PublicId> findTicketIdByReport(long tenantId, PublicId reportId) {
        byte[] raw = dsl.select(TICKET_ID).from(LINK)
                .where(TENANT_ID.eq(tenantId).and(REPORT_ID.eq(bytes(reportId))))
                .fetchOne(TICKET_ID);
        return Optional.ofNullable(raw).map(SocialValues::id);
    }

    @Override
    public boolean insert(long tenantId, PublicId feedbackTicketId, PublicId reportId,
                          PublicId linkedBy, java.time.Instant linkedAt) {
        try {
            dsl.insertInto(LINK)
                    .set(TENANT_ID, tenantId)
                    .set(TICKET_ID, bytes(feedbackTicketId))
                    .set(REPORT_ID, bytes(reportId))
                    .set(LINKED_BY, bytes(linkedBy))
                    .set(LINKED_AT, utc(linkedAt))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (isDuplicateKey(ex)) return false;
            throw ex;
        }
    }
}
