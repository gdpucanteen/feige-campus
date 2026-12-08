package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/** One campus handoff record per order. Mutation requires the order lock and the expected handoff version. */
public interface SecondhandHandoffRepository {
    Optional<Entry> find(long tenantId, PublicId orderId);

    void save(long tenantId, PublicId orderId, Entry entry, long expectedVersion);

    record Entry(long version, long orderVersion, long policyRevision, byte[] codeCiphertext, int attempts, Instant issuedAt,
                 Instant expiresAt, Instant revokedAt, Instant verifiedAt) {
        public Entry {
            codeCiphertext = codeCiphertext == null ? null : codeCiphertext.clone();
        }

        @Override
        public byte[] codeCiphertext() {
            return codeCiphertext == null ? null : codeCiphertext.clone();
        }
    }
}
