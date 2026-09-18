package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 举报事实。
 *
 * <p>同一举报人对同一目标的重复举报不累加阈值（{@link #countedTowardThreshold()} 为 false），
 * 否则一个人可以开小号刷折叠。折叠动作由应用层按"去重后的独立举报人数"触发。
 */
public record Report(
        PublicId reportId,
        PublicId targetId,
        ReactionTargetType targetType,
        long tenantId,
        PublicId reporterId,
        Reason reason,
        String detail,
        Status status,
        boolean duplicate,
        Instant createdAt,
        Instant decidedAt,
        PublicId decidedBy,
        String decisionReason) {

    public enum Reason {
        SPAM, HARASSMENT, FRAUD, PRIVACY_LEAK, ILLEGAL, OTHER
    }

    public enum Status {
        PENDING, FOLDED, UPHELD, REJECTED
    }

    public Report {
        Objects.requireNonNull(reportId, "reportId");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(reporterId, "reporterId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        if (detail != null && detail.codePointCount(0, detail.length()) > 500) {
            throw ErrorCode.VALIDATION_FAILED.of("举报说明过长");
        }
        if (status != Status.PENDING && decidedAt == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "举报状态变更必须记录发生时间");
        }
        // 人工裁决（成立/驳回）必须留裁决人；自动折叠与重复举报是策略结果，没有人类裁决者——
        // 为了让守卫通过而伪造一个 actorId，会让审计指向一个并不存在的账号。
        boolean humanAdjudication = status == Status.UPHELD || (status == Status.REJECTED && !duplicate);
        if (humanAdjudication && decidedBy == null) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "人工裁决的举报必须记录裁决人");
        }
        if (status == Status.PENDING && (decidedAt != null || decidedBy != null)) {
            throw new V2Exception(ErrorCode.VALIDATION_FAILED, "待处理的举报不得携带裁决结果");
        }
    }

    public static Report pending(PublicId reportId, PublicId targetId, ReactionTargetType targetType, long tenantId,
                                 PublicId reporterId, Reason reason, String detail, Instant now, boolean duplicate) {
        return new Report(reportId, targetId, targetType, tenantId, reporterId, reason, detail,
                duplicate ? Status.REJECTED : Status.PENDING, duplicate, now,
                duplicate ? now : null, null, duplicate ? "同一举报人对同一目标的重复举报" : null);
    }

    public Report folded(Instant now) {
        if (status != Status.PENDING) {
            throw ErrorCode.CONFLICT.of("只有待处理的举报可标记为已折叠");
        }
        return new Report(reportId, targetId, targetType, tenantId, reporterId, reason, detail, Status.FOLDED,
                duplicate, createdAt, now, null, "达到自动折叠阈值");
    }

    public Report decide(PublicId moderator, Status outcome, String why, Instant now) {
        if (outcome == Status.PENDING) {
            throw ErrorCode.VALIDATION_FAILED.of("裁决结果不能是待处理");
        }
        if (why == null || why.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("裁决必须记录理由");
        }
        return new Report(reportId, targetId, targetType, tenantId, reporterId, reason, detail, outcome, duplicate,
                createdAt, now, moderator, why);
    }

    /** 重复举报只留痕，不参与阈值。 */
    public boolean countedTowardThreshold() {
        return !duplicate;
    }
}
