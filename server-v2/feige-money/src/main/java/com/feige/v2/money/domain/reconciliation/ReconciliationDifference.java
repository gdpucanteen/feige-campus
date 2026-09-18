package com.feige.v2.money.domain.reconciliation;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 一条对账差异。差异只描述"应该多少 / 实际多少 / 在哪一侧"，不包含任何修正动作。
 */
public record ReconciliationDifference(
        Kind kind,
        PublicId subjectId,
        String subjectType,
        Money expected,
        Money actual,
        String detail) {

    public ReconciliationDifference {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(subjectType, "subjectType");
    }

    /** 差异金额绝对值，用于工单排序与统计；单侧缺失时以另一侧金额计。 */
    public Money discrepancyAmount() {
        if (expected == null) {
            return actual;
        }
        if (actual == null) {
            return expected;
        }
        Money delta = expected.subtractOrNegative(actual);
        return delta.isNegative() ? delta.negate() : delta;
    }

    public CompensationKind compensationKind() {
        return switch (kind) {
            case LEDGER_ENTRY_WITHOUT_PAID_ORDER -> CompensationKind.RECONCILIATION_DIFFERENCE;
            case LEDGER_DUPLICATE_CAPTURE -> CompensationKind.LEDGER_DUPLICATE_CAPTURE;
            case WALLET_PROJECTION_DRIFT, LEDGER_CHAIN_BROKEN -> CompensationKind.LEDGER_BALANCE_DRIFT;
            case CHANNEL_PAID_LOCAL_NOT_PAID -> CompensationKind.LATE_CALLBACK_AFTER_CLOSE;
            case CHANNEL_TX_MISMATCH -> CompensationKind.DUPLICATE_CHANNEL_TRANSACTION;
            default -> CompensationKind.RECONCILIATION_DIFFERENCE;
        };
    }

    public enum Kind {
        /** 订单已收款但账本没有 capture 分录。 */
        LEDGER_ENTRY_MISSING,
        /** 账本已落收款而订单并不持有资金。 */
        LEDGER_ENTRY_WITHOUT_PAID_ORDER,
        /** 账本 capture 金额与订单金额不等。 */
        LEDGER_AMOUNT_MISMATCH,
        /** 同一订单出现多条 capture 分录（幂等键被绕过）。 */
        LEDGER_DUPLICATE_CAPTURE,
        /** 退款合计超过收款合计。 */
        REFUND_EXCEEDS_CAPTURE,
        /** 钱包读模型与账本独立重算不一致。 */
        WALLET_PROJECTION_DRIFT,
        /** 账本分录余额链断裂。 */
        LEDGER_CHAIN_BROKEN,
        /** 渠道账单显示已收款，本地订单未持有资金。 */
        CHANNEL_PAID_LOCAL_NOT_PAID,
        /** 本地已收款，渠道账单无记录。 */
        CHANNEL_BILL_MISSING,
        /** 渠道账单金额与订单金额不等。 */
        CHANNEL_AMOUNT_MISMATCH,
        /** 渠道交易号两侧不一致。 */
        CHANNEL_TX_MISMATCH,
        /** 业务结算合计超过订单收款。 */
        SETTLEMENT_EXCEEDS_PAID
    }
}
