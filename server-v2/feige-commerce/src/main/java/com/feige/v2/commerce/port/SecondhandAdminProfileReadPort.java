package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/** Tenant-scoped read model for the admin-only secondhand 360 profile. */
public interface SecondhandAdminProfileReadPort {
    Snapshot read(long tenantId, PublicId userId);

    record Snapshot(List<Listing> listings, List<Order> orders, List<Errand> errands,
                    List<Conversation> conversations, List<CreditEvent> creditEvents,
                    List<Rating> ratings) {
        public Snapshot {
            listings = List.copyOf(Objects.requireNonNull(listings, "listings"));
            orders = List.copyOf(Objects.requireNonNull(orders, "orders"));
            errands = List.copyOf(Objects.requireNonNull(errands, "errands"));
            conversations = List.copyOf(Objects.requireNonNull(conversations, "conversations"));
            creditEvents = List.copyOf(Objects.requireNonNull(creditEvents, "creditEvents"));
            ratings = List.copyOf(Objects.requireNonNull(ratings, "ratings"));
        }

        public static Snapshot empty() {
            return new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        }
    }

    record Listing(PublicId id, String title, String state, Instant createdAt) {}
    record Order(PublicId id, String orderNo, String role, String state, long amountMinor, Instant createdAt) {}
    record Errand(PublicId id, String role, String state, Instant createdAt) {}
    record Conversation(PublicId id, PublicId listingId, List<Message> messages) {
        public Conversation {
            messages = List.copyOf(Objects.requireNonNull(messages, "messages"));
        }
    }
    record Message(PublicId id, String body, Instant sentAt, String readStatus, Instant readAt,
                   String contentState, boolean attachmentPresent, Instant destroyedAt) {}
    record CreditEvent(int delta, String reasonCode, String sourceRef, Instant occurredAt) {}
    record Rating(PublicId id, int score, String role, String comment, Instant createdAt) {}
}