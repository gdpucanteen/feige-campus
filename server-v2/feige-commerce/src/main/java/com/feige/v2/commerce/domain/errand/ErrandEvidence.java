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

    /**
     * 保留期是否已过。
     *
     * <p>{@code expiresAt} 为 null 视为<b>不过期</b>：历史行（本字段落库之前写入的）没有保留期承诺，
     * 把缺席当成"已过期"会让一批老证据凭空消失。
     */
    public boolean expiredAt(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    /**
     * 参与方此刻是否可见：可见范围仍是 {@code PARTICIPANTS} 且未过保留期。
     *
     * <p>两个条件都要判，因为它们是两回事：{@code visibility} 是<b>授权面</b>
     * （这条证据给不给参与方看），{@code expiresAt} 是<b>时间面</b>（承诺的保留期）。
     * 只判一个就会出现"授权收窄了但过期前还能看"或"过期了但授权仍写着参与者可见"。
     */
    public boolean visibleToParticipantsAt(Instant now) {
        return VISIBILITY_PARTICIPANTS.equals(visibility) && !expiredAt(now);
    }

    /**
     * 过保留期后收窄到仅管理员可见。
     *
     * <p>为什么不直接删：证据是<b>争议与追责的事实</b>，删除时间点由策略定义（保留期），
     * 而"谁在什么时候看过"这类问题在保留期之后仍然会被问到——所以收窄可见范围而不是抹掉记录。
     * 媒体字节的物理回收是另一件事（由媒体域的回收期决定），不在这里表达。
     */
    public ErrandEvidence restrictedToAdmin(long nextVersion, Instant at) {
        return new ErrandEvidence(id, tenantId, orderId, stage, mediaId, uploadedBy, capturedAt, mediaSha256,
                status, rejectReason, VISIBILITY_ADMIN, expiresAt, nextVersion, createdAt, at);
    }
}
