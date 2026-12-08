package com.feige.v2.web.rest.commerce;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository.Snapshot;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/** Signs only images read from an already-authorized order snapshot. */
@Component
public final class OrderListingSnapshotRendering {
    private final MediaApplicationService media;

    public OrderListingSnapshotRendering(MediaApplicationService media) {
        this.media = media;
    }

    public View render(long tenantId, Snapshot snapshot) {
        List<Image> images = IntStream.range(0, snapshot.mediaIds().size())
                .mapToObj(index -> image(tenantId, snapshot.mediaIds().get(index), snapshot.imagePositions().get(index)))
                .toList();
        return new View(snapshot.listingVersion(), snapshot.description(), snapshot.conditionLevel(),
                snapshot.category(), snapshot.imageCount(), images, ListingDisclosureView.of(snapshot.categoryDisclosure()));
    }

    private Image image(long tenantId, PublicId id, int position) {
        try {
            var signed = media.issueEvidenceReadUrl(tenantId, id);
            return new Image(id, signed.url(), signed.expiresAt(), position);
        } catch (V2Exception failure) {
            return switch (failure.errorCode()) {
                case RESOURCE_NOT_FOUND, TENANT_MISMATCH, CONTENT_DELETED, CONTENT_REVIEW_REQUIRED,
                     CAPABILITY_NOT_CONFIGURED -> new Image(id, null, null, position);
                default -> throw failure;
            };
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record View(long listingVersion, String description, ConditionLevel conditionLevel, String category,
                       int imageCount, List<Image> images, ListingDisclosureView disclosure) {
        public View {
            images = List.copyOf(images);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Image(PublicId mediaId, String url, Instant expiresAt, int position) { }
}
