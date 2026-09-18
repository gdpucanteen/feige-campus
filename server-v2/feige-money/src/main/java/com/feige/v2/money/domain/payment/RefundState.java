package com.feige.v2.money.domain.payment;

import java.util.Set;

/**
 * 退款状态机。
 *
 * <p>{@code FAILED} 不是终态：渠道抖动很常见，允许带次数上限重试；重试耗尽后由补偿工单接管，
 * 此时通过 {@code RefundOrder.compensationCaseId} 阻断后续自动迁移。
 * {@code SUCCEEDED} 是绝对终态，任何再次迁移都报 {@code REFUND_ALREADY_FINAL}。
 */
public enum RefundState {

    /** 已受理，资金已从来源账户划入待退科目。 */
    REQUESTED,
    /** 已提交渠道，等待结果。 */
    PROCESSING,
    /** 渠道已出款，账本已落 payout 分录。 */
    SUCCEEDED,
    /** 渠道失败，可重试或已升级人工。 */
    FAILED;

    public boolean isFinal() {
        return this == SUCCEEDED;
    }

    /** 尚未终结、但已不允许自动推进（人工工单接管）的形态。 */
    public boolean requiresHumanDecision() {
        return this == FAILED;
    }

    public boolean canTransitionTo(RefundState target) {
        return target != null && allowedTargets().contains(target);
    }

    public Set<RefundState> allowedTargets() {
        return switch (this) {
            // 渠道可能在本地记录 PROCESSING 之前就同步返回成功，因此 REQUESTED 可直接终态。
            case REQUESTED -> Set.of(PROCESSING, SUCCEEDED, FAILED);
            case PROCESSING -> Set.of(SUCCEEDED, FAILED);
            case FAILED -> Set.of(PROCESSING);
            case SUCCEEDED -> Set.of();
        };
    }

    /** 资金是否还挂在待退科目里（决定失败时是否需要红冲划回）。 */
    public boolean holdsReservedFunds() {
        return this == REQUESTED || this == PROCESSING;
    }
}
