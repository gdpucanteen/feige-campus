package com.feige.v2.money.domain.reconciliation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 补偿工单：所有"系统不能安全自动完成"的资金事实差异都落到这里，由人工裁决。
 *
 * <p>硬性规则：工单的处理只能<b>追加红冲分录 + 记录审计</b>，永远不允许直接改余额。
 * 因此本类没有任何金额修正字段，只有差异描述与结论。
 *
 * @param dedupeKey 去重键 {@code kind:subjectId}，同一差异重复检出只保留一张工单
 */
public record CompensationCase(
        PublicId caseId,
        long tenantId,
        CompensationKind kind,
        String subjectType,
        PublicId subjectId,
        Money discrepancyAmount,
        String detail,
        State state,
        PublicId openedBy,
        PublicId assignee,
        String resolutionNote,
        String traceId,
        String dedupeKey,
        Instant openedAt,
        Instant updatedAt,
        long version) {

    public CompensationCase {
        Objects.requireNonNull(caseId, "caseId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(openedAt, "openedAt");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("补偿工单必须属于具体租户");
        }
        if (subjectType == null || subjectType.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("补偿工单必须指明差异主体类型");
        }
        if (discrepancyAmount != null && discrepancyAmount.isNegative()) {
            throw ErrorCode.RECONCILIATION_DIFFERENCE.of("差异金额不得为负: " + discrepancyAmount);
        }
    }

    public static CompensationCase open(PublicId caseId, long tenantId, CompensationKind kind, String subjectType,
                                        PublicId subjectId, Money discrepancyAmount, String detail,
                                        PublicId openedBy, String traceId, Instant openedAt) {
        return new CompensationCase(caseId, tenantId, kind, subjectType, subjectId, discrepancyAmount, detail,
                State.OPEN, openedBy, null, null, traceId, kind + ":" + subjectId, openedAt, openedAt, 0L);
    }

    public static CompensationCase restore(PublicId caseId, long tenantId, CompensationKind kind, String subjectType,
                                           PublicId subjectId, Money discrepancyAmount, String detail, State state,
                                           PublicId openedBy, PublicId assignee, String resolutionNote, String traceId,
                                           Instant openedAt, Instant updatedAt, long version) {
        return new CompensationCase(caseId, tenantId, kind, subjectType, subjectId, discrepancyAmount, detail, state,
                openedBy, assignee, resolutionNote, traceId, kind + ":" + subjectId, openedAt, updatedAt, version);
    }

    public CompensationCase assign(PublicId newAssignee, Instant now) {
        requireTransition(State.IN_REVIEW);
        return new CompensationCase(caseId, tenantId, kind, subjectType, subjectId, discrepancyAmount, detail,
                State.IN_REVIEW, openedBy, Objects.requireNonNull(newAssignee, "newAssignee"), null, traceId,
                dedupeKey, openedAt, Objects.requireNonNull(now, "now"), version + 1);
    }

    /** 裁决前置：OPEN 工单先由裁决人认领，使工单轨迹上始终有经办人。 */
    public CompensationCase claimForAdjudication(PublicId operatorId, Instant now) {
        return state == State.OPEN ? assign(operatorId, now) : this;
    }

    /**
     * 结单。人工修正只能以红冲分录的形式另行落账（其幂等键写入 {@code note}），
     * 本方法只记录结论；{@code note} 为空视为无效结单。
     */
    public CompensationCase resolve(String note, PublicId operatorId, Instant now) {
        requireTransition(State.RESOLVED);
        if (note == null || note.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("结单必须写明处理结论");
        }
        Objects.requireNonNull(operatorId, "operatorId");
        return new CompensationCase(caseId, tenantId, kind, subjectType, subjectId, discrepancyAmount, detail,
                State.RESOLVED, openedBy, operatorId, note, traceId, dedupeKey, openedAt,
                Objects.requireNonNull(now, "now"), version + 1);
    }

    public CompensationCase reject(String note, PublicId operatorId, Instant now) {
        requireTransition(State.REJECTED);
        if (note == null || note.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("驳回工单必须写明理由");
        }
        Objects.requireNonNull(operatorId, "operatorId");
        return new CompensationCase(caseId, tenantId, kind, subjectType, subjectId, discrepancyAmount, detail,
                State.REJECTED, openedBy, operatorId, note, traceId, dedupeKey, openedAt,
                Objects.requireNonNull(now, "now"), version + 1);
    }

    private void requireTransition(State target) {
        if (!state.canTransitionTo(target)) {
            throw ErrorCode.CONFLICT.of("工单 " + caseId + " 状态 " + state + " 不可迁移到 " + target);
        }
    }

    public boolean isOpen() {
        return state == State.OPEN || state == State.IN_REVIEW;
    }

    public long expectedVersion() {
        return version;
    }

    public enum State {
        OPEN, IN_REVIEW, RESOLVED, REJECTED;

        public boolean isFinal() {
            return this == RESOLVED || this == REJECTED;
        }

        public boolean canTransitionTo(State target) {
            return switch (this) {
                case OPEN -> target == IN_REVIEW || target == REJECTED;
                case IN_REVIEW -> target == RESOLVED || target == REJECTED;
                case RESOLVED, REJECTED -> false;
            };
        }
    }
}
