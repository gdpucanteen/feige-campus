package com.feige.v2.money.domain.reconciliation;

import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 四方对账的一次快照输入（订单 / 账本 / 钱包投影 / 渠道账单 + 业务结算）。
 *
 * <p>只做数据装载，不做判定；判定集中在 {@link FourWayReconciliation}，便于单测覆盖全部差异组合。
 * 所有金额必须同币种，跨币种订单在对账层直接拒绝（防止把汇率差当成差异）。
 */
public record ReconciliationSnapshot(
        PublicId paymentOrderId,
        long tenantId,
        String currency,
        OrderFacts order,
        LedgerFacts ledger,
        WalletFacts wallet,
        ChannelFacts channel,
        SettlementFacts settlement) {

    public ReconciliationSnapshot {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(order, "order");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(wallet, "wallet");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(settlement, "settlement");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("对账快照必须属于具体租户");
        }
        requireCurrency(order.amount, "订单金额", currency);
        requireCurrency(ledger.captureTotal, "账本收款合计", currency);
        requireCurrency(ledger.refundTotal, "账本退款合计", currency);
        requireCurrency(settlement.settledTotal, "业务结算合计", currency);
        requireCurrency(wallet.available, "钱包可用余额", currency);
        requireCurrency(wallet.frozen, "钱包冻结金额", currency);
    }

    private static void requireCurrency(Money value, String label, String currency) {
        if (value != null && !value.currency().equals(currency)) {
            throw ErrorCode.RECONCILIATION_DIFFERENCE.of(label + " 币种与快照不一致: " + value);
        }
    }

    public Money zero() {
        return Money.ofMinor(0L, currency);
    }

    /** 订单侧事实。 */
    public record OrderFacts(Money amount, com.feige.v2.money.domain.payment.PaymentState state,
                             String channelTransactionId, boolean expired) {
        public OrderFacts {
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(state, "state");
        }
    }

    /** 账本侧事实：按 businessEventId 聚合后的合计。 */
    public record LedgerFacts(Money captureTotal, Money refundTotal, int captureCount, int reversalCount) {
        public LedgerFacts {
            Objects.requireNonNull(captureTotal, "captureTotal");
            Objects.requireNonNull(refundTotal, "refundTotal");
        }

        public Money netCapture() {
            return captureTotal.subtractOrNegative(refundTotal);
        }
    }

    /** 钱包投影 vs 账本独立重算结果。 */
    public record WalletFacts(Money available, Money frozen,
                              com.feige.v2.money.domain.ledger.LedgerAccount.DerivedBalances ledgerDerived) {
        public WalletFacts {
            Objects.requireNonNull(available, "available");
            Objects.requireNonNull(frozen, "frozen");
            Objects.requireNonNull(ledgerDerived, "ledgerDerived");
        }

        public boolean matchesLedger() {
            return available.equals(ledgerDerived.available()) && frozen.equals(ledgerDerived.frozen());
        }
    }

    /** 渠道账单侧事实；{@code statementLoaded=false} 表示账单尚未导入，不得据此判定差异。 */
    public record ChannelFacts(boolean statementLoaded, boolean reportedPaid, Money billedAmount,
                               String channelTransactionId) {
        public ChannelFacts {
            if (statementLoaded && billedAmount == null) {
                throw ErrorCode.VALIDATION_FAILED.of("已导入渠道账单时必须给出该订单的计费金额（无记录请传零金额）");
            }
        }
    }

    /** 业务结算侧事实。 */
    public record SettlementFacts(Money settledTotal, Money refundSettledTotal) {
        public SettlementFacts {
            Objects.requireNonNull(settledTotal, "settledTotal");
            Objects.requireNonNull(refundSettledTotal, "refundSettledTotal");
        }
    }
}
