package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;
import com.feige.v2.kernel.id.PublicId;

/** 独立展示修正，不代表任何用户表态事实。 */
public record ReactionDisplayAdjustment(long tenantId, ReactionTargetType targetType, PublicId targetId,
                                       long adjustment, long revision, PublicId changedBy, Instant updatedAt) {
    public ReactionDisplayAdjustment {
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(changedBy, "changedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (tenantId < 0 || revision < 1
                || (targetType != ReactionTargetType.CONTENT && targetType != ReactionTargetType.COMMENT)) {
            throw new IllegalArgumentException("Invalid forum adjustment scope or revision");
        }
    }

    public long displayCount(long actualCount) {
        if (actualCount < 0) throw new IllegalArgumentException("actualCount must be non-negative");
        try {
            return Math.max(0L, Math.addExact(actualCount, adjustment));
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Adjusted count exceeds integer range", ex);
        }
    }
}
