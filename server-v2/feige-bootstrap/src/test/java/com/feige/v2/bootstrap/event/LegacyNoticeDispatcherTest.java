package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.LegacyNoticeHistoryRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class LegacyNoticeDispatcherTest {

    @Test
    void observesPerSchoolIntervalAndUsesAttemptOrdinalForIdempotentRetries() {
        var history = mock(LegacyNoticeHistoryRepository.class);
        var policyRows = mock(SecondhandLegacyNoticePolicyRepository.class);
        var notices = mock(NotificationPort.class);
        var firstAt = Instant.parse("2026-12-01T00:00:00Z");
        var author = PublicId.random();
        var dueId = PublicId.random();
        var waitingId = PublicId.random();
        var due = new LegacyNoticeHistoryRepository.NoticeTarget(101, author,
                NotificationPort.TARGET_LEGACY_LISTING, "secondhand.legacy.listing", dueId);
        var waiting = new LegacyNoticeHistoryRepository.NoticeTarget(101, author,
                NotificationPort.TARGET_LEGACY_LISTING, "secondhand.legacy.listing", waitingId);
        when(history.findHistory(anyCollection())).thenReturn(Map.of(
                due, new LegacyNoticeHistoryRepository.History(1, firstAt, firstAt),
                waiting, new LegacyNoticeHistoryRepository.History(1, firstAt, firstAt.plusSeconds(168 * 3600L))));
        when(policyRows.find(101)).thenReturn(java.util.Optional.of(
                new SecondhandLegacyNoticePolicyRepository.Snapshot(SecondhandLegacyNoticePolicy.DEFAULTS, 1)));
        var dispatcher = new LegacyNoticeDispatcher(history,
                new SecondhandLegacyNoticePolicyService(policyRows), notices);

        dispatcher.dispatch(List.of(due, waiting), firstAt.plusSeconds(169 * 3600L));

        verify(notices).notify(NotificationPort.Notice.legacyListing(101, author, dueId, 2,
                firstAt.plusSeconds(169 * 3600L)));
        verify(notices, never()).notify(NotificationPort.Notice.legacyListing(101, author, waitingId, 2,
                firstAt.plusSeconds(169 * 3600L)));
    }
}
