package com.feige.v2.bootstrap.event;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.LegacyContentOverdueActionPort;
import com.feige.v2.commerce.port.LegacyNoticeHistoryRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class LegacyContentOverdueDispatcherTest {

    private static final Instant FIRST_NOTICE = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");

    @Test
    void softDeletesOnlyAfterARecordedFirstNoticeDeadline() {
        var target = new LegacyNoticeHistoryRepository.NoticeTarget(101L, PublicId.random(),
                NotificationPort.TARGET_LEGACY_FORUM_COMMENT, "forum.legacy.comment", PublicId.random());
        var history = mock(LegacyNoticeHistoryRepository.class);
        var policies = mock(SecondhandLegacyNoticePolicyService.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        var policy = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        var revisionTarget = target.withDisposalPolicy(7);
        when(history.findHistory(List.of(revisionTarget))).thenReturn(Map.of(revisionTarget,
                new LegacyNoticeHistoryRepository.History(1, FIRST_NOTICE, FIRST_NOTICE)));
        when(policies.versioned(101L)).thenReturn(
                new SecondhandLegacyNoticePolicyService.Versioned(policy, 7, true));
        when(policies.hasActiveSoftDeleteApproval(101L, 7, NOW)).thenReturn(true);
        var operator = PublicId.random();

        new LegacyContentOverdueDispatcher(history, policies, actions, mock(NotificationPort.class), operator)
                .dispatch(List.of(target), NOW);

        verify(actions).apply(new LegacyContentOverdueActionPort.Request(
                LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT, 101L, target.targetId(),
                FIRST_NOTICE, FIRST_NOTICE.plusSeconds(30L * 86_400L), NOW,
                operator, 7));
    }

    @Test
    void oldReminderWithoutTheCurrentDisposalPolicyTriggersANewNoticeAndNoDeletion() {
        var target = new LegacyNoticeHistoryRepository.NoticeTarget(101L, PublicId.random(),
                NotificationPort.TARGET_LEGACY_FORUM_COMMENT, "forum.legacy.comment", PublicId.random());
        var history = mock(LegacyNoticeHistoryRepository.class);
        var policies = mock(SecondhandLegacyNoticePolicyService.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        var notices = mock(NotificationPort.class);
        when(history.findHistory(List.of(target))).thenReturn(Map.of(target,
                new LegacyNoticeHistoryRepository.History(1, FIRST_NOTICE, FIRST_NOTICE)));
        when(policies.versioned(101L)).thenReturn(new SecondhandLegacyNoticePolicyService.Versioned(
                new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE), 7, true));
        when(policies.hasActiveSoftDeleteApproval(101L, 7, NOW)).thenReturn(true);

        new LegacyContentOverdueDispatcher(history, policies, actions, notices, PublicId.random())
                .dispatch(List.of(target), NOW);

        verifyNoInteractions(actions);
        var sent = org.mockito.ArgumentCaptor.forClass(NotificationPort.Notice.class);
        verify(notices).notify(sent.capture());
        org.assertj.core.api.Assertions.assertThat(sent.getValue().params())
                .containsEntry("_dedupeDiscriminator", "overdue:7")
                .containsEntry("responseDeadline", NOW.plusSeconds(30L * 86_400L).toString());
    }

    @Test
    void disabledSchoolNeverAppliesPreviouslyScheduledOverdueDeletion() {
        var target = new LegacyNoticeHistoryRepository.NoticeTarget(101L, PublicId.random(),
                NotificationPort.TARGET_LEGACY_FORUM_COMMENT, "forum.legacy.comment", PublicId.random());
        var history = mock(LegacyNoticeHistoryRepository.class);
        var policies = mock(SecondhandLegacyNoticePolicyService.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        when(history.findHistory(List.of(target))).thenReturn(Map.of(target,
                new LegacyNoticeHistoryRepository.History(1, FIRST_NOTICE, FIRST_NOTICE)));
        when(policies.versioned(101L)).thenReturn(new SecondhandLegacyNoticePolicyService.Versioned(
                new SecondhandLegacyNoticePolicy(false, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE), 7, true));

        new LegacyContentOverdueDispatcher(history, policies, actions, mock(NotificationPort.class), PublicId.random())
                .dispatch(List.of(target), NOW);

        verify(actions, never()).apply(any());
    }

    @Test
    void softDeletePolicyWithoutCurrentApprovalDoesNotNotifyOrDelete() {
        var target = new LegacyNoticeHistoryRepository.NoticeTarget(101L, PublicId.random(),
                NotificationPort.TARGET_LEGACY_FORUM_COMMENT, "forum.legacy.comment", PublicId.random());
        var history = mock(LegacyNoticeHistoryRepository.class);
        var policies = mock(SecondhandLegacyNoticePolicyService.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        var notices = mock(NotificationPort.class);
        when(policies.versioned(101L)).thenReturn(new SecondhandLegacyNoticePolicyService.Versioned(
                new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE), 9, true));

        new LegacyContentOverdueDispatcher(history, policies, actions, notices, PublicId.random())
                .dispatch(List.of(target), NOW);

        verifyNoInteractions(history, actions, notices);
    }

    @Test
    void doesNothingForUnnotifiedOrKeepPrivateContent() {
        var target = new LegacyNoticeHistoryRepository.NoticeTarget(101L, PublicId.random(),
                NotificationPort.TARGET_LEGACY_LISTING, "secondhand.legacy.listing", PublicId.random());
        var history = mock(LegacyNoticeHistoryRepository.class);
        var policies = mock(SecondhandLegacyNoticePolicyService.class);
        var actions = mock(LegacyContentOverdueActionPort.class);
        when(history.findHistory(List.of(target))).thenReturn(Map.of());
        when(policies.versioned(101L)).thenReturn(new SecondhandLegacyNoticePolicyService.Versioned(
                new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE), 3, true));
        var operator = PublicId.random();
        var dispatcher = new LegacyContentOverdueDispatcher(history, policies, actions,
                mock(NotificationPort.class), operator);

        dispatcher.dispatch(List.of(target), NOW);

        when(history.findHistory(List.of(target))).thenReturn(Map.of(target,
                new LegacyNoticeHistoryRepository.History(1, FIRST_NOTICE, FIRST_NOTICE)));
        when(policies.versioned(101L)).thenReturn(new SecondhandLegacyNoticePolicyService.Versioned(
                new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE), 4, true));
        dispatcher.dispatch(List.of(target), NOW);
        verifyNoInteractions(actions);
    }
}
