package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 阶段证据事实：一行一媒体。策略与保留期取自订单快照；审核状态独立于媒体对象状态
 * （媒体被审核拒绝 ⇒ 证据 REJECTED；provider 超时 ⇒ 停留 PENDING，不得伪装合格）。
 * REJECTED 只能补拍新媒体，本记录不被覆盖（历史可追责）。
 */
public record ErrandEvidence(
        PublicId id,
        long tenantId,
        PublicId orderId,
        ErrandEvidenceStage stage,
        PublicId mediaId,
        PublicId uploadedBy,
        Instant capturedAt,
        String mediaSha256,
        ErrandEvidenceStatus status,
        String rejectReason,
        String visibility,
        Instant expiresAt,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public static final String VISIBILITY_PARTICIPANTS = "PARTICIPANTS";
    public static final String VISIBILITY_ADMIN = "ADMIN";

    public ErrandEvidence {
        id = Objects.requireNonNull(id, "id");
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "证据缺少租户归属");
        orderId = Objects.requireNonNull(orderId, "orderId");
        stage = Objects.requireNonNull(stage, "stage");
        mediaId = Objects.requireNonNull(mediaId, "mediaId");
        uploadedBy = Objects.requireNonNull(uploadedBy, "uploadedBy");
        status = Objects.requireNonNull(status, "status");
        visibility = Invariant.requireText(visibility, ErrorCode.VALIDATION_FAILED, "证据缺少可见范围");
        if (rejectReason != null && rejectReason.isBlank()) {
            rejectReason = null;
        }
        Invariant.check(status != ErrandEvidenceStatus.REJECTED || rejectReason != null,
                ErrorCode.VALIDATION_FAILED, "REJECTED 证据必须写明拒绝原因");
    }

    public ErrandEvidence withStatus(ErrandEvidenceStatus next, String reason, long nextVersion, Instant at) {
        return new ErrandEvidence(id, tenantId, orderId, stage, mediaId, uploadedBy, capturedAt, mediaSha256,
                next, reason, visibility, expiresAt, nextVersion, createdAt, at);
    }

    /** 用户侧可见的合格证据。 */
    public boolean qualified() {
        return status.qualified();
    }
}
