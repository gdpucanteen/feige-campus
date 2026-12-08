package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

/** 一次预约发布的持久事实；已结束排期保留，不能覆盖历史结果。 */
public record AgreementPublicationSchedule(String id, String docKey, long draftEditRevision,
                                           Instant effectiveAt, Status status, String scheduledBy,
                                           String reason, Instant createdAt, Instant processedAt,
                                           String failureReason, String resolvedBy) {
    public enum Status { SCHEDULED, APPLIED, CANCELLED, FAILED }

    public AgreementPublicationSchedule {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(docKey, "docKey");
        Objects.requireNonNull(effectiveAt, "effectiveAt");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(scheduledBy, "scheduledBy");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(createdAt, "createdAt");
        if (draftEditRevision < 0) throw new IllegalArgumentException("draftEditRevision 不能为负数");
    }
}
