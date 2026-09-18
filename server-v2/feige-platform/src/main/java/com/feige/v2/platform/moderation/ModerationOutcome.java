package com.feige.v2.platform.moderation;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActorRole;

/**
 * 审核结果驱动的内容状态变更负载（{@code content.stateChanged} 事件）。
 *
 * <p>审核模块不直接改 {@code content} / {@code media_object} 表：结论以事件投递，
 * 由各上下文自己按 {@code outcome} 迁移状态。这样"审核通过但索引未更新"这类不一致
 * 至少是可观测、可重放的，而不是静默的。
 *
 * @param targetType {@code CONTENT / COMMENT / MEDIA / COURSE_RATING / QUESTION_ITEM}
 * @param toState    目标内容状态，取自 {@code content.state} 值域
 * @param policyVersion 判定时的策略版本，接收方据此判断是否需要重算可见性
 */
public record ModerationOutcome(
        long tenantId,
        String targetType,
        String targetId,
        String policyCode,
        ModerationItem.Machine machineDecision,
        ModerationItem.Human decision,
        String outcomeState,
        String reason,
        String reviewerId,
        ActorRole reviewerRole,
        long policyVersion) {

    public static final String STATE_PUBLISHED = "PUBLISHED";
    public static final String STATE_HIDDEN = "HIDDEN";

    public ModerationOutcome {
        Objects.requireNonNull(targetType, "targetType");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(outcomeState, "outcomeState");
        Objects.requireNonNull(decision, "decision");
    }

    public static ModerationOutcome of(ModerationItem item, ActorRole reviewerRole, long policyVersion) {
        String outcome = item.decision() == ModerationItem.Human.APPROVE ? STATE_PUBLISHED : STATE_HIDDEN;
        return new ModerationOutcome(item.tenantId(), item.targetType(), item.targetId().value(),
                item.policyCode(), item.machineDecision(), item.decision(), outcome, item.reason(),
                item.reviewerId() == null ? null : item.reviewerId().value(), reviewerRole, policyVersion);
    }

    public boolean approved() {
        return decision == ModerationItem.Human.APPROVE;
    }
}
