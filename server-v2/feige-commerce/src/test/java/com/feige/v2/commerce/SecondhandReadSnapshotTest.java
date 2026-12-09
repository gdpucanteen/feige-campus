package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.application.SecondhandListingApplicationService.CampaignPage;
import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService.DuplicatePhotoMatch;
import com.feige.v2.commerce.application.SecondhandListingReviewApplicationService.DuplicatePhotoReview;
import com.feige.v2.commerce.application.SecondhandMeetingNegotiationService.Change;
import com.feige.v2.commerce.application.SecondhandMeetingNegotiationService.History;
import com.feige.v2.commerce.application.SecondhandMeetingService.AvailableSlots;
import com.feige.v2.commerce.application.SecondhandMeetingService.PublicDirectory;
import com.feige.v2.commerce.application.SecondhandMeetingService.PublicPlace;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Slot;
import com.feige.v2.commerce.port.SecondhandListingRepository.PhotoReviewCandidate;
import com.feige.v2.commerce.port.SecondhandListingRepository.PhotoReviewSample;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class SecondhandReadSnapshotTest {
    @Test
    void campaignItemsAreReadOnlySnapshot() {
        var listing = mock(SecondhandListing.class);
        var items = new ArrayList<>(List.of(listing));
        var page = new CampaignPage(mock(Campaign.class), items);

        assertSnapshot(items, page.items(), listing);
    }

    @Test
    void photoReviewCopiesCandidateMediaMatchesAndDigests() {
        var listingId = PublicId.random();
        var mediaId = PublicId.random();
        var media = new ArrayList<>(List.of(mediaId));
        var candidate = new PhotoReviewCandidate(listingId, "教材", Instant.EPOCH, media);
        var candidates = new ArrayList<>(List.of(candidate));
        var digests = new HashMap<>(Map.of(mediaId, "verified-digest"));
        var sample = new PhotoReviewSample(candidates, digests, 1, false);
        var match = new DuplicatePhotoMatch(listingId, candidate.title(), candidate.createdAt());
        var matches = new ArrayList<>(List.of(match));
        var review = new DuplicatePhotoReview(24, 100, 1, false, true, 0, 1, matches);

        assertSnapshot(media, candidate.mediaIds(), mediaId);
        assertSnapshot(candidates, sample.candidates(), candidate);
        assertSnapshot(matches, review.matches(), match);
        digests.clear();
        assertThat(sample.verifiedDigests()).containsEntry(mediaId, "verified-digest");
        assertThatThrownBy(() -> sample.verifiedDigests().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void publicMeetingsAndOrderHistoryReturnReadOnlySnapshots() {
        var place = new PublicPlace("LIBRARY", "主校区", "图书馆", "服务台");
        var slot = mock(Slot.class);
        var change = mock(Change.class);
        var places = new ArrayList<>(List.of(place));
        var slots = new ArrayList<>(List.of(slot));
        var events = new ArrayList<>(List.of(change));
        var directory = new PublicDirectory(1, "Asia/Shanghai", places);
        var availability = new AvailableSlots(1, slots);
        var history = new History(null, 1, true, true, events, true);

        assertSnapshot(places, directory.places(), place);
        assertSnapshot(slots, availability.slots(), slot);
        assertSnapshot(events, history.events(), change);
    }

    private static <T> void assertSnapshot(List<T> source, List<T> snapshot, T expected) {
        source.clear();
        assertThat(snapshot).containsExactly(expected);
        assertThatThrownBy(snapshot::clear).isInstanceOf(UnsupportedOperationException.class);
    }
}
