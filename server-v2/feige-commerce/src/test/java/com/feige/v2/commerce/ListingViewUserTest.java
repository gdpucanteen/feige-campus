package com.feige.v2.commerce;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.ListingViewPort;
import com.feige.v2.kernel.id.PublicId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 二手商品浏览用户维度回归（UV/新用户，V149 2026-11-06）——与内容域 ContentViewUserTest 同构对称。
 */
@DisplayName("二手浏览用户维度（UV/新用户）")
class ListingViewUserTest {

    private final InMemoryListingViews views = new InMemoryListingViews();

    @Test
    @DisplayName("首次浏览记为新用户；同用户重复浏览不重复计 UV")
    void recordsFirstViewOnlyOncePerUser() {
        PublicId listingId = PublicId.random();
        PublicId viewer = PublicId.random();

        assertThat(views.record(101L, listingId, viewer, Instant.now()))
                .as("首次浏览 = 新浏览用户").isTrue();
        assertThat(views.record(101L, listingId, viewer, Instant.now()))
                .as("重复浏览 = 老用户").isFalse();
        assertThat(views.countViewers(listingId)).isEqualTo(1);
        assertThat(views.countNewViewersSince(listingId, Instant.EPOCH)).isEqualTo(1);
    }

    @Test
    @DisplayName("不同用户各自计一行；跨日窗口判定当日新增")
    void countsDistinctViewersAndDayWindow() {
        PublicId listingId = PublicId.random();
        views.record(101L, listingId, PublicId.random(), Instant.parse("2026-11-05T10:00:00Z"));
        views.record(101L, listingId, PublicId.random(), Instant.parse("2026-11-06T09:00:00Z"));
        views.record(101L, listingId, PublicId.random(), Instant.parse("2026-11-06T12:00:00Z"));

        assertThat(views.countViewers(listingId)).isEqualTo(3);
        assertThat(views.countNewViewersSince(listingId, Instant.parse("2026-11-06T00:00:00Z")))
                .as("只有今天首次浏览的人算当日新增").isEqualTo(2);
    }

    @Test
    @DisplayName("跨商品隔离：另一商品的 UV 不串数")
    void isolatesByListing() {
        PublicId listingA = PublicId.random();
        PublicId listingB = PublicId.random();
        PublicId viewer = PublicId.random();
        views.record(101L, listingA, viewer, Instant.now());
        views.record(101L, listingB, viewer, Instant.now());

        assertThat(views.countViewers(listingA)).isEqualTo(1);
        assertThat(views.countViewers(listingB)).isEqualTo(1);
    }

    /** 进程内桩：同语义复刻 secondhand_listing_view_user 的唯一键与窗口查询。 */
    static final class InMemoryListingViews implements ListingViewPort {

        private final Map<PublicId, Set<PublicId>> rows = new ConcurrentHashMap<>();
        private final Map<PublicId, Map<PublicId, Instant>> firstViews = new ConcurrentHashMap<>();

        @Override
        public boolean record(long tenantId, PublicId listingId, PublicId accountId, Instant now) {
            boolean inserted = rows
                    .computeIfAbsent(listingId, key -> ConcurrentHashMap.newKeySet())
                    .add(accountId);
            if (inserted) {
                firstViews.computeIfAbsent(listingId, key -> new ConcurrentHashMap<>())
                        .put(accountId, now);
            }
            return inserted;
        }

        @Override
        public long countViewers(PublicId listingId) {
            return rows.getOrDefault(listingId, Set.of()).size();
        }

        @Override
        public long countNewViewersSince(PublicId listingId, Instant since) {
            return firstViews.getOrDefault(listingId, Map.of()).values().stream()
                    .filter(at -> !at.isBefore(since))
                    .count();
        }
    }
}
