package com.feige.v2.commerce.port;

import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import java.time.Instant;
import java.util.List;

/** Read-only projection of durable facts shared by rescue-queue and SLA supervision. */
public interface ErrandRiskSignalRepository {
    enum RiskType {
        ACCEPT_DUE_SOON, PICKUP_OVERDUE, DELIVERY_OVERDUE, PAYMENT_UNCONFIRMED,
        REFUND_UNCONFIRMED, HANDOFF_INTERRUPTED, SOURCE_ABNORMAL, DISPUTE_OPEN, AUTO_COMPLETE_BLOCK
    }

    record Candidate(long tenantId, PublicId orderId) {}
    /** Refund factState mirrors the settlement command state; COMMAND_MISSING means no matching command row. */
    record Signal(RiskType type, Instant machineDeadline, ErrandSlaLayer layer, String factState, Instant factUpdatedAt) {
        public Signal(RiskType type, Instant machineDeadline, ErrandSlaLayer layer, String factState) {
            this(type, machineDeadline, layer, factState, null);
        }

        public Signal(RiskType type, Instant machineDeadline, ErrandSlaLayer layer) {
            this(type, machineDeadline, layer, null);
        }
    }

    CursorPage<Candidate> candidates(String cursor, int limit);
    default java.util.Map<Candidate, List<Signal>> signalsFor(List<Candidate> candidates, Instant now) {
        if (candidates.size() > 200) throw new IllegalArgumentException("maximum 200 candidates");
        var result = new java.util.LinkedHashMap<Candidate, List<Signal>>();
        for (var candidate : candidates) result.computeIfAbsent(candidate,
                key -> signals(key.tenantId(), key.orderId(), now));
        return java.util.Map.copyOf(result);
    }

    List<Signal> signals(long tenantId, PublicId orderId, Instant now);
}



