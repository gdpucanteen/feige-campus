package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.social.port.DirectMessageFeedbackEvidencePort;
import com.feige.v2.social.port.ReportRepository;
import org.junit.jupiter.api.Test;

class DirectMessageFeedbackEvidenceServiceTest {
    private final ReportRepository reports = mock(ReportRepository.class);
    private final DirectMessageAdminReadPort messages = mock(DirectMessageAdminReadPort.class);
    private final DirectMessageFeedbackEvidencePort links = mock(DirectMessageFeedbackEvidencePort.class);
    private final DirectMessageFeedbackEvidenceService service =
            new DirectMessageFeedbackEvidenceService(reports, messages, links);

    @Test
    void onlyTheSameTenantReportFiledByTheTicketSubmitterCanBeLinkedAndRead() {
        PublicId ticketId = PublicId.random();
        PublicId reporterId = SocialFixtures.DM_RECEIVER;
        PublicId reportId = PublicId.random();
        PublicId messageId = PublicId.random();
        PublicId adminId = PublicId.random();
        var report = Report.pending(reportId, messageId, ReactionTargetType.DIRECT_MESSAGE,
                SocialFixtures.SCHOOL_A, reporterId, Report.Reason.HARASSMENT, null,
                Instant.parse("2026-11-30T00:00:00Z"), false);
        var message = new DirectMessageAdminReadPort.Message(messageId, SocialFixtures.DM_SENDER,
                "证据正文", Instant.parse("2026-11-29T00:00:00Z"), null, "AVAILABLE", false, null);
        when(reports.findById(reportId)).thenReturn(Optional.of(report));
        when(links.findReportId(SocialFixtures.SCHOOL_A, ticketId))
                .thenReturn(Optional.empty(), Optional.of(reportId));
        when(links.insert(SocialFixtures.SCHOOL_A, ticketId, reportId, adminId,
                Instant.parse("2026-12-01T00:00:00Z"))).thenReturn(true);
        when(messages.findById(SocialFixtures.SCHOOL_A, messageId)).thenReturn(Optional.of(message));

        service.link(SocialFixtures.SCHOOL_A, ticketId, reporterId, reportId,
                adminId, Instant.parse("2026-12-01T00:00:00Z"));

        assertThat(service.messageOf(SocialFixtures.SCHOOL_A, ticketId)).isEqualTo(message);
        verify(links).insert(SocialFixtures.SCHOOL_A, ticketId, reportId,
                adminId, Instant.parse("2026-12-01T00:00:00Z"));
        verify(messages).findById(SocialFixtures.SCHOOL_A, messageId);
    }

    @Test
    void crossTenantNonMessageAndDifferentSubmitterReportsCannotBeLinked() {
        PublicId ticketId = PublicId.random();
        PublicId reportId = PublicId.random();
        PublicId anotherReporter = PublicId.random();
        when(reports.findById(reportId)).thenReturn(Optional.of(Report.pending(reportId, PublicId.random(),
                ReactionTargetType.DIRECT_MESSAGE, SocialFixtures.SCHOOL_A, anotherReporter,
                Report.Reason.HARASSMENT, null, Instant.parse("2026-11-30T00:00:00Z"), false)));

        assertThatThrownBy(() -> service.link(SocialFixtures.SCHOOL_A, ticketId, SocialFixtures.DM_RECEIVER,
                reportId, PublicId.random(), Instant.parse("2026-12-01T00:00:00Z")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> service.link(SocialFixtures.SCHOOL_B, ticketId, anotherReporter,
                reportId, PublicId.random(), Instant.parse("2026-12-01T00:00:00Z")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        verifyNoInteractions(links, messages);
    }

    @Test
    void linkCannotBeRepointedToAnotherReport() {
        PublicId ticketId = PublicId.random();
        PublicId reportId = PublicId.random();
        PublicId otherReportId = PublicId.random();
        when(reports.findById(reportId)).thenReturn(Optional.of(Report.pending(reportId, PublicId.random(),
                ReactionTargetType.DIRECT_MESSAGE, SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER,
                Report.Reason.HARASSMENT, null, Instant.parse("2026-11-30T00:00:00Z"), false)));
        when(links.findReportId(SocialFixtures.SCHOOL_A, ticketId)).thenReturn(Optional.of(otherReportId));

        assertThatThrownBy(() -> service.link(SocialFixtures.SCHOOL_A, ticketId, SocialFixtures.DM_RECEIVER,
                reportId, PublicId.random(), Instant.parse("2026-12-01T00:00:00Z")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        verifyNoInteractions(messages);
    }

    @Test
    void concurrentSameLinkWinnerIsTreatedAsAnIdempotentReplay() {
        PublicId ticketId = PublicId.random();
        PublicId reportId = PublicId.random();
        PublicId adminId = PublicId.random();
        when(reports.findById(reportId)).thenReturn(Optional.of(Report.pending(reportId, PublicId.random(),
                ReactionTargetType.DIRECT_MESSAGE, SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER,
                Report.Reason.HARASSMENT, null, Instant.parse("2026-11-30T00:00:00Z"), false)));
        when(links.findReportId(SocialFixtures.SCHOOL_A, ticketId))
                .thenReturn(Optional.empty(), Optional.of(reportId));
        when(links.insert(SocialFixtures.SCHOOL_A, ticketId, reportId, adminId,
                Instant.parse("2026-12-01T00:00:00Z"))).thenReturn(false);

        service.link(SocialFixtures.SCHOOL_A, ticketId, SocialFixtures.DM_RECEIVER, reportId, adminId,
                Instant.parse("2026-12-01T00:00:00Z"));

        verify(links).insert(SocialFixtures.SCHOOL_A, ticketId, reportId, adminId,
                Instant.parse("2026-12-01T00:00:00Z"));
    }
}
