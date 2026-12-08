package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.Test;

class SecondhandLegacyListingNoticeWorkerTest {

    @Test
    void sendsOnePrivateManagementNoticePerPageCandidateAndContinuesByCursor() {
        var listings = mock(SecondhandListingRepository.class);
        var notifications = mock(NotificationPort.class);
        var author = PublicId.random();
        var listingId = PublicId.random();
        when(listings.findLegacyAnonymousNoticePage(isNull(), anyInt())).thenReturn(
                new CursorPage<>(List.of(new SecondhandListingRepository.LegacyListingNotice(
                        101L, author, listingId)), listingId.value(), true));
        when(listings.findLegacyAnonymousNoticePage(listingId.value(), 10)).thenReturn(CursorPage.empty());
        var time = TimeProvider.mutable(Instant.parse("2026-12-01T00:00:00Z"));
        var worker = new SecondhandLegacyListingNoticeWorker(listings, notifications, time, 2, 10);

        worker.dispatch();

        verify(notifications).notify(NotificationPort.Notice.legacyListing(101L, author, listingId, time.now()));
        verify(listings).findLegacyAnonymousNoticePage(null, 10);
        verify(listings).findLegacyAnonymousNoticePage(listingId.value(), 10);
    }
}
