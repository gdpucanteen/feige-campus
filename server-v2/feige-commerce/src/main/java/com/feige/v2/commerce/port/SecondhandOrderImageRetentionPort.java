package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandOrderImageRetentionSettings;
import com.feige.v2.kernel.id.PublicId;

/** Persistence for school policy, per-order holds, immutable hold audit and image-reference release. */
public interface SecondhandOrderImageRetentionPort {

    Optional<SettingsSnapshot> settings(long tenantId);

    boolean saveSettings(long tenantId, SecondhandOrderImageRetentionSettings settings,
                         PublicId updatedBy, Instant at, long expectedRevision);

    Optional<OrderSnapshot> order(long tenantId, PublicId orderId);

    /** Caller transaction spans the shared order lock, the effective hold and its audit event. */
    HoldResult applyHold(long tenantId, PublicId orderId, HoldType type, String reason,
                         PublicId actorId, String idempotencyKey, String requestHash, Instant at);

    /** Caller transaction spans the shared order lock, the release and its audit event. */
    HoldResult releaseHold(long tenantId, PublicId orderId, HoldType type, String reason,
                           PublicId actorId, String idempotencyKey, String requestHash, Instant at);

    List<HoldAudit> holdAudit(long tenantId, PublicId orderId);

    int releaseDueImageReferences(Instant now, int limit);

    enum HoldType { LEGAL, DISPUTE }

    record SettingsSnapshot(SecondhandOrderImageRetentionSettings settings, long revision) { }

    record ActiveHold(HoldType type, String reason, PublicId placedBy, Instant placedAt) { }

    record OrderSnapshot(Instant releaseAfter, Instant imagesReleasedAt, List<ActiveHold> holds) {
        public OrderSnapshot {
            holds = List.copyOf(holds);
        }
    }

    record HoldAudit(PublicId id, HoldType type, String action, String reason,
                     PublicId actorId, Instant createdAt) { }

    record HoldResult(boolean changed, boolean replayed, HoldAudit audit) { }
}
