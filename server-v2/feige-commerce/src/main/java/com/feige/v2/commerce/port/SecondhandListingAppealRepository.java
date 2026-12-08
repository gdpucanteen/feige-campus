package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/** 商品审核决定申诉事实的 append-only 仓储。提交、裁决和媒体关联分别只提供插入。 */
public interface SecondhandListingAppealRepository {

    void insertSubmission(Appeal appeal);

    void insertMedia(long tenantId, PublicId appealId, List<PublicId> mediaIds);

    Optional<Appeal> findByReviewDecision(long tenantId, PublicId reviewDecisionId);

    Optional<Appeal> findByIdInTenant(long tenantId, PublicId appealId);

    Optional<Appeal> findByIdInTenantForUpdate(long tenantId, PublicId appealId);

    Optional<Appeal> findLatestForListing(long tenantId, PublicId listingId);

    List<PublicId> mediaIds(long tenantId, PublicId appealId);

    void appendDecision(DecisionRecord decision);

    CursorPage<Appeal> pagePending(long tenantId, String cursor, int limit);

    record Appeal(PublicId appealId, long tenantId, PublicId listingId, PublicId sourceReviewId,
                  PublicId sellerId, String submissionText, Instant submittedAt, List<PublicId> mediaIds,
                  Outcome outcome, PublicId reviewerId, Instant decidedAt, String decisionReason) {
        public Appeal {
            mediaIds = List.copyOf(mediaIds == null ? List.of() : mediaIds);
        }

        public boolean pending() {
            return outcome == null;
        }
    }

    record DecisionRecord(PublicId decisionId, long tenantId, PublicId appealId, PublicId reviewerId,
                          Outcome outcome, String reason, Instant decidedAt, long expectedListingVersion) { }

    enum Outcome {
        UPHELD,
        OVERTURNED
    }
}
