package com.feige.v2.money.application;

import java.time.Instant;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.reconciliation.CompensationKind;

/**
 * 资金上下文对外事件负载。
 *
 * <p>负载只放"消费者重建状态所需的最小事实 + 幂等键"：
 * <ul>
 *   <li>不下发余额（消费者各自有读模型，下发余额会制造第二个真相）；</li>
 *   <li>不下发原始渠道报文与任何 PII；</li>
 *   <li>每条都带 {@code businessEventId}，让下游以自己的 Inbox 幂等消费，而不是靠事件 ID 去重。</li>
 * </ul>
 * 事件类型只能取 {@code EventKind} 已登记的条目，新增语义必须先扩展事件目录（本模块不擅改契约）。
 */
public final class MoneyEventPayloads {

    private MoneyEventPayloads() {
    }

    /** 对应 {@code payment.succeeded}。 */
    public record PaymentSucceeded(
            PublicId paymentOrderId,
            PublicId userId,
            PaymentChannel channel,
            Money amount,
            PublicId payeeAccountId,
            String channelTransactionId,
            String businessEventId,
            Instant paidAt) {
    }

    /** 对应 {@code payment.failed}。 */
    public record PaymentFailed(
            PublicId paymentOrderId,
            PublicId userId,
            PaymentChannel channel,
            Money amount,
            String reason,
            Instant occurredAt) {
    }

    /** 对应 {@code refund.requested}。 */
    public record RefundRequested(
            PublicId refundId,
            PublicId paymentOrderId,
            PublicId fundingAccountId,
            Money amount,
            String reserveBusinessEventId,
            Instant occurredAt) {
    }

    /** 对应 {@code refund.succeeded}。 */
    public record RefundSucceeded(
            PublicId refundId,
            PublicId paymentOrderId,
            Money amount,
            String channelRefundId,
            String payoutBusinessEventId,
            Instant occurredAt) {
    }

    /** 对应 {@code settlement.requested} / {@code settlement.succeeded}。 */
    public record SettlementEvent(
            PublicId settlementId,
            String businessEventId,
            SettlementCommand.SettlementKind kind,
            PublicId orderId,
            String aggregateType,
            PublicId payerAccountId,
            PublicId payeeAccountId,
            Money amount,
            Instant occurredAt) {
    }

    /** 对应 {@code withdrawal.requested}。 */
    public record WithdrawalRequested(
            PublicId withdrawalId,
            PublicId walletAccountId,
            Money amount,
            String payoutBusinessEventId,
            Instant occurredAt) {
    }

    /** 对应 {@code ledger.compensationRequired}。 */
    public record CompensationRequired(
            PublicId caseId,
            CompensationKind kind,
            String subjectType,
            PublicId subjectId,
            Money discrepancyAmount,
            String detail,
            Instant occurredAt) {
    }
}
