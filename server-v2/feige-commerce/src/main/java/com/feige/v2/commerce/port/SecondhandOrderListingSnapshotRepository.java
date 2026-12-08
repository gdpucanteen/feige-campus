package com.feige.v2.commerce.port;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.kernel.id.PublicId;
import java.util.List;
import java.util.Optional;
import java.time.Instant;
import java.util.stream.IntStream;

/** Immutable listing facts captured while the order transaction holds the listing lock. */
public interface SecondhandOrderListingSnapshotRepository {

    void freeze(PublicId orderId, SecondhandListing listing);

    /** Freeze the current policy into a new order. Empty means permanent retention. */
    default void freeze(PublicId orderId, SecondhandListing listing, Optional<Instant> releaseAfter) {
        freeze(orderId, listing);
    }

    Optional<Snapshot> find(long tenantId, PublicId orderId);

    default Optional<String> findCategory(long tenantId, PublicId orderId) {
        return find(tenantId, orderId).map(Snapshot::category);
    }

    record Snapshot(long listingVersion, String description, SecondhandListing.ConditionLevel conditionLevel,
                    String category, int imageCount, List<PublicId> mediaIds, List<Integer> imagePositions,
                    SecondhandListing.CategoryDisclosure categoryDisclosure) {
        public Snapshot(long listingVersion, String description, SecondhandListing.ConditionLevel conditionLevel,
                        String category, int imageCount, List<PublicId> mediaIds) {
            this(listingVersion, description, conditionLevel, category, imageCount, mediaIds,
                    IntStream.range(0, mediaIds.size()).boxed().toList(), SecondhandListing.CategoryDisclosure.empty());
        }

        public Snapshot {
            mediaIds = List.copyOf(mediaIds);
            imagePositions = List.copyOf(imagePositions);
            if (mediaIds.size() != imagePositions.size()) {
                throw new IllegalArgumentException("Each snapshot media ID requires its original image position");
            }
        }
    }
}
