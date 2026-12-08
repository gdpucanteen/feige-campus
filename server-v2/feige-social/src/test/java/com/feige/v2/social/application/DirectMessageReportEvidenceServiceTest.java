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
import com.feige.v2.social.port.ReportRepository;
import org.junit.jupiter.api.Test;

class DirectMessageReportEvidenceServiceTest {
    private final ReportRepository reports = mock(ReportRepository.class);
    private final DirectMessageAdminReadPort messages = mock(DirectMessageAdminReadPort.class);
    private final DirectMessageReportEvidenceService service = new DirectMessageReportEvidenceService(reports, messages);

    @Test
    void readsOnlyTheMessageNamedByAnInTenantDirectMessageReport() {
        PublicId reportId = PublicId.random();
        PublicId messageId = PublicId.random();
        when(reports.findById(reportId)).thenReturn(Optional.of(Report.pending(reportId, messageId,
                ReactionTargetType.DIRECT_MESSAGE, SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER,
                Report.Reason.HARASSMENT, null, Instant.parse("2026-11-30T00:00:00Z"), false)));
        var expected = new DirectMessageAdminReadPort.Message(messageId, SocialFixtures.DM_SENDER,
                "证据正文", Instant.parse("2026-11-29T00:00:00Z"), null, "AVAILABLE", false, null);
        when(messages.findById(SocialFixtures.SCHOOL_A, messageId)).thenReturn(Optional.of(expected));

        assertThat(service.messageOf(SocialFixtures.SCHOOL_A, reportId)).isEqualTo(expected);
        verify(messages).findById(SocialFixtures.SCHOOL_A, messageId);
    }

    @Test
    void crossTenantAndNonMessageReportsCannotReachTheBodyPort() {
        PublicId reportId = PublicId.random();
        PublicId messageId = PublicId.random();
        when(reports.findById(reportId)).thenReturn(Optional.of(Report.pending(reportId, messageId,
                ReactionTargetType.USER, SocialFixtures.SCHOOL_A, SocialFixtures.DM_RECEIVER,
                Report.Reason.HARASSMENT, null, Instant.parse("2026-11-30T00:00:00Z"), false)));

        assertThatThrownBy(() -> service.messageOf(SocialFixtures.SCHOOL_A, reportId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> service.messageOf(SocialFixtures.SCHOOL_B, reportId))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        verifyNoInteractions(messages);
    }
}
