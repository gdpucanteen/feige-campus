package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** 有界、可重入地提醒仍在售的历史匿名商品作者；通知唯一键负责跨副本去重。 */
public final class SecondhandLegacyListingNoticeWorker {

    private static final Logger log = LoggerFactory.getLogger(SecondhandLegacyListingNoticeWorker.class);
    private final SecondhandListingRepository listings;
    private final NotificationPort notifications;
    private final LegacyNoticeDispatcher dispatcher;
    private final TimeProvider time;
    private final int maxPagesPerSweep;
    private final int pageSize;
    private String sweepCursor;

    public SecondhandLegacyListingNoticeWorker(SecondhandListingRepository listings, NotificationPort notifications,
                                               TimeProvider time, int maxPagesPerSweep, int pageSize) {
        this(listings, notifications, time, null, maxPagesPerSweep, pageSize);
    }

    public SecondhandLegacyListingNoticeWorker(SecondhandListingRepository listings, NotificationPort notifications,
                                               TimeProvider time, LegacyNoticeDispatcher dispatcher,
                                               int maxPagesPerSweep, int pageSize) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.dispatcher = dispatcher;
        this.time = Objects.requireNonNull(time, "time");
        if (maxPagesPerSweep < 1 || maxPagesPerSweep > 100 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("legacy listing notice sweep bounds must be 1..100");
        }
        this.maxPagesPerSweep = maxPagesPerSweep;
        this.pageSize = pageSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.legacy-listing-notice.interval-ms:300000}",
            initialDelayString = "${feige.v2.commerce.legacy-listing-notice.initial-delay-ms:90000}")
    public void dispatch() {
        for (int pageNumber = 0; pageNumber < maxPagesPerSweep; pageNumber++) {
            try {
                var page = listings.findLegacyAnonymousNoticePage(sweepCursor, pageSize);
                if (dispatcher == null) {
                    for (var candidate : page.items()) notifications.notify(NotificationPort.Notice.legacyListing(
                            candidate.tenantId(), candidate.sellerId(), candidate.listingId(), time.now()));
                } else {
                    dispatcher.dispatch(page.items().stream().map(candidate ->
                            new com.feige.v2.commerce.port.LegacyNoticeHistoryRepository.NoticeTarget(
                                    candidate.tenantId(), candidate.sellerId(), NotificationPort.TARGET_LEGACY_LISTING,
                                    "secondhand.legacy.listing", candidate.listingId())).toList(), time.now());
                }
                if (!page.hasMore() || page.nextCursor() == null) {
                    sweepCursor = null;
                    return;
                }
                sweepCursor = page.nextCursor();
            } catch (RuntimeException failure) {
                log.error("legacy anonymous secondhand listing notice sweep failed at cursor={}", sweepCursor, failure);
                return;
            }
        }
    }
}
