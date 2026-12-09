package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Locale;

import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqDirectMessageFeedbackEvidenceRepositoryTest {
    @Test
    void lookupIsTenantAndTicketScopedAndInsertDoesNotReplaceExistingEvidence() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        var repository = new JooqDirectMessageFeedbackEvidenceRepository(db.dsl());
        PublicId ticketId = PublicId.random();
        PublicId reportId = PublicId.random();

        db.enqueueEmptySelect();
        assertThat(repository.findReportId(101L, ticketId)).isEmpty();
        String lookup = db.last().normalised().toLowerCase(Locale.ROOT);
        assertThat(lookup).contains("from `feedback_ticket_dm_report_link`")
                .contains("`tenant_id` = ?")
                .contains("`feedback_ticket_id` = ?")
                .doesNotContain("delete", "update");

        assertThat(repository.insert(101L, ticketId, reportId, PublicId.random(),
                Instant.parse("2026-12-01T00:00:00Z"))).isTrue();
        String insert = db.last().normalised().toLowerCase(Locale.ROOT);
        assertThat(insert).contains("insert into `feedback_ticket_dm_report_link`")
                .contains("feedback_ticket_id", "report_id", "linked_by", "linked_at")
                .doesNotContain("on duplicate key update");
    }

    @Test
    void reportLookupIsTenantScopedAndReturnsOnlyTheLinkedTicketId() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        var repository = new JooqDirectMessageFeedbackEvidenceRepository(db.dsl());
        PublicId reportId = PublicId.random();

        db.enqueueEmptySelect();
        assertThat(repository.findTicketIdByReport(101L, reportId)).isEmpty();
        String lookup = db.last().normalised().toLowerCase(Locale.ROOT);
        assertThat(lookup).contains("from `feedback_ticket_dm_report_link`")
                .contains("`tenant_id` = ?")
                .contains("`report_id` = ?")
                .doesNotContain("delete", "update", "body", "message");
    }

    @Test
    void reportToTicketLookupUsesTheImmutableUniqueAssociation() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        var repository = new JooqDirectMessageFeedbackEvidenceRepository(db.dsl());
        PublicId ticketId = PublicId.random();

        db.enqueueRows(RecordingDatabase.fields(org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("feedback_ticket_id"), byte[].class)),
                new Object[] {SocialValues.bytes(ticketId)});
        assertThat(repository.findTicketIdByReport(101L, PublicId.random())).contains(ticketId);
        String lookup = db.last().normalised().toLowerCase(Locale.ROOT);
        assertThat(lookup).contains("select `feedback_ticket_id`")
                .contains("`tenant_id` = ?")
                .contains("`report_id` = ?")
                .doesNotContain("update", "delete");
    }
}
