package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.function.Supplier;

import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandMeetingPolicy.Snapshot;
import com.feige.v2.kernel.id.PublicId;

public interface SecondhandMeetingRepository {
    Optional<SecondhandMeetingPolicy> policy(long tenantId, boolean forShare);

    boolean savePolicy(long tenantId, SecondhandMeetingPolicy policy, PublicId administrator, Instant changedAt);

    void attach(long tenantId, PublicId orderId, Snapshot snapshot);

    Optional<Snapshot> find(long tenantId, PublicId orderId);

    boolean replace(long tenantId, PublicId orderId, Snapshot snapshot, long expectedRevision);

    boolean advanceRevision(long tenantId, PublicId orderId, long expectedRevision, Snapshot snapshot);

    List<AvailabilityCandidate> pendingAvailability(Instant now, int limit);

    Optional<Availability> availability(long tenantId, PublicId orderId);

    void recordAvailability(long tenantId, PublicId orderId, long policyVersion, boolean unavailable);

    default long revision(long tenantId, PublicId orderId) {
        return find(tenantId, orderId).isPresent() ? 1 : 0;
    }

    default <T> T withOrderLock(long tenantId, PublicId orderId, Supplier<T> action) {
        return action.get();
    }

    Optional<NegotiationEvent> latestNegotiation(long tenantId, PublicId orderId);

    List<NegotiationEvent> negotiationHistory(long tenantId, PublicId orderId);

    boolean appendNegotiation(long tenantId, PublicId orderId, NegotiationEvent event, long expectedVersion);

    record AvailabilityCandidate(long tenantId, PublicId orderId) { }

    record Availability(Snapshot meeting, Long checkedPolicyVersion, boolean noticeSent) { }

    record NegotiationEvent(long version, PublicId eventId, PublicId actorId, String action, String status,
                            byte[] intentCiphertext, Instant at) {
        public NegotiationEvent {
            intentCiphertext = intentCiphertext == null ? null : intentCiphertext.clone();
        }

        @Override
        public byte[] intentCiphertext() {
            return intentCiphertext == null ? null : intentCiphertext.clone();
        }
    }
}
