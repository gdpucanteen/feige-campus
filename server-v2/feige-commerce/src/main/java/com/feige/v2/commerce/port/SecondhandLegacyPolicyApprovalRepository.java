package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** 独立的匿名历史内容软删除策略四眼授权与查询端口。 */
public interface SecondhandLegacyPolicyApprovalRepository {

    Optional<Approval> find(long tenantId, PublicId approvalId);

    Optional<Approval> findForUpdate(long tenantId, PublicId approvalId);

    Optional<Approval> active(long tenantId, long policyRevision, Instant now);

    Optional<Approval> findByIdempotency(long tenantId, PublicId requesterId, String keyHash);

    Optional<DecisionReplay> findByDecisionIdempotency(long tenantId, PublicId reviewerId, String keyHash);

    boolean hasPending(long tenantId, long policyRevision, Instant now);

    Approval insert(Approval approval);

    boolean decide(long tenantId, PublicId approvalId, long expectedVersion, PublicId reviewer,
                   Decision decision, String reason, Instant decidedAt, Instant validUntil);

    default boolean decideIdempotently(long tenantId, PublicId approvalId, long expectedVersion, PublicId reviewer,
                                       Decision decision, String reason, Instant decidedAt, Instant validUntil,
                                       String decisionKeyHash, String decisionFingerprint) {
        return decide(tenantId, approvalId, expectedVersion, reviewer, decision, reason, decidedAt, validUntil);
    }

    CursorPage<Approval> page(long tenantId, State state, PublicId cursor, int limit, Instant now);

    enum State { PENDING, APPROVED, REJECTED, EXPIRED }

    enum Decision { APPROVE, REJECT }

    record DecisionReplay(PublicId approvalId, String fingerprint) { }

    record Approval(PublicId id, long tenantId, long policyRevision, PublicId requestedBy,
                    String requestReason, String requestKeyHash, String requestFingerprint,
                    Instant requestedAt, Instant expiresAt, State state,
                    PublicId decidedBy, String decisionReason, Instant decidedAt, Instant validUntil,
                    long version) { }
}
