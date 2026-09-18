package com.feige.v2.money.domain.reconciliation;

import java.util.ArrayList;
import java.util.List;

import com.feige.v2.kernel.money.Money;

/**
 * 四方对账判定器（订单 / 账本 / 钱包投影 / 渠道账单 + 业务结算），纯函数：
 * 只产出差异清单，绝不修改任何余额或状态。
 *
 * <p>渠道账单未导入时跳过渠道侧规则，避免"账单还没下来"被误判成差异。
 */
public final class FourWayReconciliation {

    public static final FourWayReconciliation INSTANCE = new FourWayReconciliation();

    private FourWayReconciliation() {
    }

    public List<ReconciliationDifference> compare(ReconciliationSnapshot snapshot) {
        List<ReconciliationDifference> differences = new ArrayList<>();
        var order = snapshot.order();
        var ledger = snapshot.ledger();
        var wallet = snapshot.wallet();
        var channel = snapshot.channel();
        var settlement = snapshot.settlement();
        String subjectType = "payment_order";

        boolean orderHoldsFunds = order.state().holdsFunds();
        if (orderHoldsFunds && ledger.captureCount() == 0) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.LEDGER_ENTRY_MISSING,
                    snapshot.paymentOrderId(), subjectType, order.amount(), snapshot.zero(),
                    "订单状态 " + order.state() + " 但账本无 capture 分录"));
        }
        if (!orderHoldsFunds && ledger.captureCount() > 0) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.LEDGER_ENTRY_WITHOUT_PAID_ORDER,
                    snapshot.paymentOrderId(), subjectType, snapshot.zero(), ledger.captureTotal(),
                    "订单状态 " + order.state() + " 不持有资金，但账本已记 " + ledger.captureTotal()));
        }
        if (orderHoldsFunds && !ledger.captureTotal().equals(order.amount())) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.LEDGER_AMOUNT_MISMATCH,
                    snapshot.paymentOrderId(), subjectType, order.amount(), ledger.captureTotal(),
                    "账本收款合计与订单金额不一致"));
        }
        if (ledger.captureCount() > 1) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.LEDGER_DUPLICATE_CAPTURE,
                    snapshot.paymentOrderId(), subjectType, Money.ofMinor(1L, snapshot.currency()),
                    Money.ofMinor(ledger.captureCount(), snapshot.currency()),
                    "同一订单出现 " + ledger.captureCount() + " 条 capture 分录"));
        }
        Money captureCeiling = orderHoldsFunds ? ledger.captureTotal() : order.amount();
        if (ledger.refundTotal().isGreaterThan(captureCeiling)) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.REFUND_EXCEEDS_CAPTURE,
                    snapshot.paymentOrderId(), subjectType, captureCeiling, ledger.refundTotal(),
                    "账本退款合计超过可退金额"));
        }
        if (wallet.ledgerDerived().chainBroken()) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.LEDGER_CHAIN_BROKEN,
                    snapshot.paymentOrderId(), subjectType, null, null,
                    "账户分录链校验失败: " + wallet.ledgerDerived().violation()));
        }
        if (!wallet.matchesLedger()) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.WALLET_PROJECTION_DRIFT,
                    snapshot.paymentOrderId(), subjectType, wallet.ledgerDerived().total(),
                    wallet.available().add(wallet.frozen()),
                    "钱包投影 available=" + wallet.available() + " frozen=" + wallet.frozen()
                            + "，账本推导 available=" + wallet.ledgerDerived().available()
                            + " frozen=" + wallet.ledgerDerived().frozen()));
        }
        if (channel.statementLoaded()) {
            if (channel.reportedPaid() && !orderHoldsFunds) {
                differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.CHANNEL_PAID_LOCAL_NOT_PAID,
                        snapshot.paymentOrderId(), subjectType, channel.billedAmount(), order.amount(),
                        "渠道已收款 " + channel.billedAmount() + "，本地订单状态 " + order.state()
                                + (order.expired() ? "（已过期关单）" : "")));
            }
            if (!channel.reportedPaid() && orderHoldsFunds) {
                differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.CHANNEL_BILL_MISSING,
                        snapshot.paymentOrderId(), subjectType, order.amount(), channel.billedAmount(),
                        "本地已收款，渠道账单无对应记录"));
            }
            if (channel.reportedPaid() && !channel.billedAmount().equals(order.amount())) {
                differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.CHANNEL_AMOUNT_MISMATCH,
                        snapshot.paymentOrderId(), subjectType, order.amount(), channel.billedAmount(),
                        "渠道账单金额与订单金额不一致"));
            }
            if (channel.reportedPaid() && order.channelTransactionId() != null
                    && channel.channelTransactionId() != null
                    && !order.channelTransactionId().equals(channel.channelTransactionId())) {
                differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.CHANNEL_TX_MISMATCH,
                        snapshot.paymentOrderId(), subjectType, null, null,
                        "渠道交易号不一致: 本地 " + order.channelTransactionId()
                                + " vs 账单 " + channel.channelTransactionId()));
            }
        }
        if (orderHoldsFunds && settlement.settledTotal().isGreaterThan(ledger.captureTotal())) {
            differences.add(new ReconciliationDifference(ReconciliationDifference.Kind.SETTLEMENT_EXCEEDS_PAID,
                    snapshot.paymentOrderId(), subjectType, ledger.captureTotal(), settlement.settledTotal(),
                    "业务结算合计超过该订单账本收款"));
        }
        return List.copyOf(differences);
    }
}
