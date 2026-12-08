package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

public interface SecondhandPriceDropSubscriptionRepository {
    record Subscription(PublicId id, long tenantId, PublicId listingId, PublicId subscriberId,
                        long subscribedPriceMinor, Instant expiresAt, Instant nextCheckAt) { }

    Optional<Subscription> find(long tenantId, PublicId listingId, PublicId subscriberId);

    void insert(Subscription subscription);

    void delete(Subscription subscription);

    void defer(Subscription subscription, Instant nextCheckAt);

    List<Subscription> due(Instant now, int limit);
}
