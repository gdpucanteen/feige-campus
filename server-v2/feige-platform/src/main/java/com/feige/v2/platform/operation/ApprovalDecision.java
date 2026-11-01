package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 审批表决事实（append-only）：同一审批单同一人只允许一票，驳回必须写意见。
 *
 * <p>表的唯一键 {@code (approval_id, actor_id)} 是并发双击的最终裁决：服务层先查后插
 * 在两人同时回车时都会读到"没投过"，唯一键让第二笔在落库时失败并回滚整笔复核。
 */
public record ApprovalDecision(PublicId id, PublicId approvalId, long tenantId, PublicId actorId,
                               String actorRole, ApprovalRequest.Decision decision, String comment,
                               Instant decidedAt) {

    public ApprovalDecision {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(actorRole, "actorRole");
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(decidedAt, "decidedAt");
        if (comment != null && comment.trim().length() > ApprovalRequest.MAX_COMMENT_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("复核意见最长 " + ApprovalRequest.MAX_COMMENT_LENGTH + " 字符");
        }
    }

    public static ApprovalDecision of(PublicId approvalId, long tenantId, PublicId actorId, String actorRole,
                                      ApprovalRequest.Decision decision, String comment, Instant now) {
        String normalized = comment == null || comment.isBlank() ? null : comment.trim();
        if (decision == ApprovalRequest.Decision.REJECT && normalized == null) {
            throw ErrorCode.VALIDATION_FAILED.of("驳回审批必须写明理由（2~" + ApprovalRequest.MAX_COMMENT_LENGTH + " 字）");
        }
        if (normalized != null && normalized.length() < 2) {
            throw ErrorCode.VALIDATION_FAILED.of("复核意见至少 2 字");
        }
        return new ApprovalDecision(PublicId.random(), approvalId, tenantId, actorId, actorRole, decision,
                normalized, now);
    }
}
