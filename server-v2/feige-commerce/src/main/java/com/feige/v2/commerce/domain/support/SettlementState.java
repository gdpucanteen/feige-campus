package com.feige.v2.commerce.domain.support;

/**
 * 资金事实之一：担保资金放款（结算）进度。交易域只推进本状态并投递 {@code SettlementCommand}，
 * 绝不直接改任何账户余额；账本事实由资金上下文以 businessEventId 唯一键落地后回执。
 */
public enum SettlementState {

    /** 尚未申请放款。 */
    NOT_SETTLED,
    /** 放款命令已投递，等待资金上下文回执。 */
    SETTLEMENT_REQUESTED,
    /** 放款完成，终态且不可再次放款。 */
    SETTLED,
    /** 放款被资金上下文拒绝（账户冻结等），可用同一幂等键重试。 */
    SETTLEMENT_FAILED;

    public boolean alreadyDone() {
        return this == SETTLED;
    }

    public boolean inFlight() {
        return this == SETTLEMENT_REQUESTED;
    }

    public boolean canMoveTo(SettlementState target) {
        return switch (this) {
            case NOT_SETTLED -> target == SETTLEMENT_REQUESTED;
            case SETTLEMENT_REQUESTED -> target == SETTLED || target == SETTLEMENT_FAILED;
            case SETTLEMENT_FAILED -> target == SETTLEMENT_REQUESTED;
            case SETTLED -> false;
        };
    }
}
