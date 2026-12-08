package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 审核结论事实。审核人、时间、原因、证据类型与当时的策略版本必须一起固化，
 * 否则事后无法解释"为什么这条内容当时被放行"。
 */
public record ReviewRecord(PublicId reviewerId, Outcome outcome, Instant reviewedAt,
                           String reason, EvidenceType evidenceType, long policyVersion) {

    public enum Outcome {
        APPROVED, REJECTED
    }

    public enum EvidenceType {
        MANUAL, AUTO_MODEL, ADMIN_CONFIRMED, ACCESS_POLICY
    }

    public ReviewRecord {
        Objects.requireNonNull(reviewerId, "reviewerId");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(reviewedAt, "reviewedAt");
        Objects.requireNonNull(evidenceType, "evidenceType");
        if (reason == null || reason.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("审核结论必须记录原因");
        }
        if (policyVersion < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("审核时的策略版本非法");
        }
    }

    public static ReviewRecord approved(PublicId reviewerId, Instant at, String reason,
                                        ReviewRecord.EvidenceType evidenceType, long policyVersion) {
        return new ReviewRecord(reviewerId, Outcome.APPROVED, at, reason, evidenceType, policyVersion);
    }

    public static ReviewRecord rejected(PublicId reviewerId, Instant at, String reason,
                                        ReviewRecord.EvidenceType evidenceType, long policyVersion) {
        return new ReviewRecord(reviewerId, Outcome.REJECTED, at, reason, evidenceType, policyVersion);
    }

    public boolean approved() {
        return outcome == Outcome.APPROVED;
    }
}
