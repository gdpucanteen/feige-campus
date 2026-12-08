package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.feige.v2.identity.port.SchoolUserSanctionNoticeRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.notification.NotificationApplicationService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SchoolUserSanctionNoticeDispatcherTest {
    @Test
    void projectsReadableActionLabelsAndARegisteredReceiptRouteWithoutPrivateCaseFacts() {
        var notice = new SchoolUserSanctionNoticeRepository.Notice(PublicId.random(), 101L, PublicId.random(),
                PublicId.random(), "CREATED", "公开理由", List.of("forum.post.normal"),
                Instant.parse("2026-11-30T10:00:00Z"), null, null, null,
                Instant.parse("2026-11-30T09:00:00Z"));
        var outbox = mock(SchoolUserSanctionNoticeRepository.class);
        var notifications = mock(NotificationApplicationService.class);
        when(outbox.pending(100)).thenReturn(List.of(notice));
        var dispatcher = new SchoolUserSanctionNoticeDispatcher(outbox, notifications,
                TimeProvider.fixed(Instant.parse("2026-11-30T09:01:00Z")));

        dispatcher.dispatch();

        var command = ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications).notifyRecipient(command.capture());
        assertThat(command.getValue().route()).isEqualTo("/v2/pages/sanctions/index");
        assertThat(command.getValue().body()).contains("普通帖", "公开理由", "永久有效")
                .doesNotContain("forum.post.normal", "internalEvidence", "caseReference", "operatorId");
        verify(outbox).delivered(notice.id(), Instant.parse("2026-11-30T09:01:00Z"));
    }

    @Test
    void appealUpheldNoticeExplainsTheAppealAndSanctionRelease() {
        var notice = appealNotice("APPEAL_UPHELD", "UPHELD", "申诉成立，处分已解除");

        var command = dispatchAndCapture(notice);

        assertThat(command.title()).contains("申诉成立");
        assertThat(command.body()).contains("申诉成立", "处分已解除", "本人结果");
        assertThat(command.route()).isEqualTo("/v2/pages/sanctions/index");
    }

    @Test
    void appealRejectedNoticeExplainsTheSanctionRemainsInEffect() {
        var notice = appealNotice("APPEAL_REJECTED", "REJECTED", "申诉未通过，处分继续生效");

        var command = dispatchAndCapture(notice);

        assertThat(command.title()).contains("申诉未通过");
        assertThat(command.body()).contains("申诉未通过", "处分继续生效", "本人结果")
                .doesNotContain("已解除");
    }

    @Test
    void expiredSanctionNoticeExplainsThatRestrictionHasEnded() {
        var notice = new SchoolUserSanctionNoticeRepository.Notice(PublicId.random(), 101L, PublicId.random(),
                PublicId.random(), "EXPIRED", "公开理由", List.of("forum.post.normal"),
                Instant.parse("2026-11-30T10:00:00Z"), Instant.parse("2026-11-30T11:00:00Z"), null, null,
                Instant.parse("2026-11-30T11:00:01Z"));

        var command = dispatchAndCapture(notice);

        assertThat(command.title()).contains("到期");
        assertThat(command.body()).contains("已到期", "普通帖", "本人回执");
    }

    @Test
    void invalidNoticeDoesNotPreventLaterNoticesFromBeingDelivered() {
        var failedNotice = new SchoolUserSanctionNoticeRepository.Notice(PublicId.random(), 101L, PublicId.random(),
                PublicId.random(), "CORRUPT_PAYLOAD", "", List.of(), Instant.EPOCH, null, null, null,
                Instant.parse("2026-11-30T09:00:00Z"));
        var validNotice = appealNotice("APPEAL_UPHELD", "UPHELD", "申诉成立");
        var outbox = mock(SchoolUserSanctionNoticeRepository.class);
        var notifications = mock(NotificationApplicationService.class);
        when(outbox.pending(100)).thenReturn(List.of(failedNotice, validNotice));
        var dispatcher = new SchoolUserSanctionNoticeDispatcher(outbox, notifications,
                TimeProvider.fixed(Instant.parse("2026-11-30T09:01:00Z")));

        dispatcher.dispatch();

        verify(outbox).failed(failedNotice.id(), "CORRUPT_PAYLOAD", Instant.parse("2026-11-30T09:01:00Z"));
        verify(outbox).delivered(validNotice.id(), Instant.parse("2026-11-30T09:01:00Z"));
    }

    private static SchoolUserSanctionNoticeRepository.Notice appealNotice(
            String operation, String appealStatus, String reviewReason) {
        return new SchoolUserSanctionNoticeRepository.Notice(PublicId.random(), 101L, PublicId.random(),
                PublicId.random(), operation, "公开理由", List.of("forum.post.normal"),
                Instant.parse("2026-11-30T10:00:00Z"), null, appealStatus, reviewReason,
                Instant.parse("2026-11-30T09:00:00Z"));
    }

    private static NotificationApplicationService.NotificationCommand dispatchAndCapture(
            SchoolUserSanctionNoticeRepository.Notice notice) {
        var outbox = mock(SchoolUserSanctionNoticeRepository.class);
        var notifications = mock(NotificationApplicationService.class);
        when(outbox.pending(100)).thenReturn(List.of(notice));
        var dispatcher = new SchoolUserSanctionNoticeDispatcher(outbox, notifications,
                TimeProvider.fixed(Instant.parse("2026-11-30T09:01:00Z")));
        dispatcher.dispatch();
        var command = ArgumentCaptor.forClass(NotificationApplicationService.NotificationCommand.class);
        verify(notifications).notifyRecipient(command.capture());
        verify(outbox).delivered(notice.id(), Instant.parse("2026-11-30T09:01:00Z"));
        return command.getValue();
    }
}
