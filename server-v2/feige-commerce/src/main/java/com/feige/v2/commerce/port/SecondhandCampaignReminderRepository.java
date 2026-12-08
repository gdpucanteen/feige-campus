package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** Persistence boundary for student campaign reminders and their durable dispatch. */
public interface SecondhandCampaignReminderRepository {

    Optional<Subscription> findSubscription(long tenantId, String campaignKey, PublicId recipientId);

    default Optional<Subscription> findSubscriptionForShare(long tenantId, String campaignKey, PublicId recipientId) {
        return findSubscription(tenantId, campaignKey, recipientId);
    }

    void subscribe(long tenantId, String campaignKey, PublicId recipientId, Instant at);

    void cancel(long tenantId, String campaignKey, PublicId recipientId, Instant at);

    List<Occurrence> claimOccurrences(Instant now, Instant leaseUntil, int limit);

    void expandOccurrence(Occurrence occurrence, Instant at);

    void skipOccurrence(Occurrence occurrence);

    Optional<Occurrence> findOccurrence(PublicId id);

    List<Delivery> claimDeliveries(Instant now, Instant leaseUntil, int limit);

    void sent(Delivery delivery);

    void skipped(Delivery delivery);

    void retry(Delivery delivery, Instant availableAt);

    record Subscription(long tenantId, String campaignKey, PublicId recipientId,
                        Instant subscribedAt, Instant cancelledAt) {
        public boolean active() {
            return cancelledAt == null;
        }
    }

    record Occurrence(PublicId id, long tenantId, String campaignKey, String title,
                      Instant startsAt, Instant endsAt, long revision) { }

    record Delivery(PublicId id, PublicId occurrenceId, long tenantId, String campaignKey,
                    PublicId recipientId, int attempts) { }
}
