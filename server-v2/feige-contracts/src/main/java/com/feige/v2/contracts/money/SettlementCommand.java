package com.feige.v2.contracts.money;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 跨上下文结算命令：交易域（二手/跑腿）不得直接改钱包余额，只能投递本命令，
 * 由资金上下文以 {@code businessEventId} 为唯一键落成账本分录。
 *
 * @param businessEventId 幂等键，形如 {@code secondhand-order-id:ESCROW_RELEASE} 或 {@code errand-order-id:RIDER_EARNING}
 */
public record SettlementCommand(
        String businessEventId,
        SettlementKind kind,
        PublicId aggregateId,
        String aggregateType,
        Long tenantId,
        PublicId payerAccountId,
        PublicId payeeAccountId,
        Money amount,
        Instant requestedAt,
        String traceId) {

    public SettlementCommand {
        if (businessEventId == null || businessEventId.isBlank()) {
            throw new IllegalArgumentException("结算命令必须携带幂等键 businessEventId");
        }
        if (amount == null || amount.isNegative()) {
            throw new IllegalArgumentException("结算金额必须非负: " + amount);
        }
        if (kind.requiresPayee() && payeeAccountId == null) {
            throw new IllegalArgumentException(kind + " 必须指定收款账户");
        }
        if (kind.requiresPayer() && payerAccountId == null) {
            throw new IllegalArgumentException(kind + " 必须指定付款账户");
        }
    }

    /** 幂等键重投只允许时间/trace 变化，资金载荷必须完全一致。 */
    public boolean hasSameSettlementPayloadAs(SettlementCommand other) {
        return other != null
                && businessEventId.equals(other.businessEventId)
                && kind == other.kind
                && java.util.Objects.equals(aggregateId, other.aggregateId)
                && java.util.Objects.equals(aggregateType, other.aggregateType)
                && java.util.Objects.equals(tenantId, other.tenantId)
                && java.util.Objects.equals(payerAccountId, other.payerAccountId)
                && java.util.Objects.equals(payeeAccountId, other.payeeAccountId)
                && amount.equals(other.amount);
    }

    public enum SettlementKind {
        /** 二手担保放款给卖家。 */
        ESCROW_RELEASE(true, true),
        /** 二手退款给买家。 */
        ESCROW_REFUND(true, true),
        /**
         * 二手平台佣金确认收入：担保户 → 平台收入（买家服务费 + 卖家佣金）。
         * 单边命令（payer=担保持有账户，payee 由资金侧按 PLATFORM_REVENUE 补对手方）。
         */
        SECONDHAND_PLATFORM_FEE(true, false),
        /** 跑腿骑手收入入账。 */
        RIDER_EARNING(false, true),
        /** 跑腿取消后从骑手扣回。 */
        RIDER_DEBIT(true, false),
        /** 用户充值入账。 */
        TOP_UP(false, true),
        /** 提现出账。 */
        WITHDRAWAL(true, false),
        /** VIP 购买。 */
        VIP_PURCHASE(true, false),
        /** VIP 退款。 */
        VIP_REFUND(false, true),
        /** AI Token 购买。 */
        AI_TOKEN_PURCHASE(true, false),
        /** AI 调用失败回补。 */
        AI_TOKEN_REFUND(false, true),
        /** 赞赏。 */
        TIP(true, true),
        /** 积分兑换扣减。 */
        SCORE_REDEEM(true, false),
        /** 活动报名费。 */
        ACTIVITY_FEE(true, false),
        /** 活动取消退款。 */
        ACTIVITY_REFUND(false, true);

        private final boolean requiresPayer;
        private final boolean requiresPayee;

        SettlementKind(boolean requiresPayer, boolean requiresPayee) {
            this.requiresPayer = requiresPayer;
            this.requiresPayee = requiresPayee;
        }

        public boolean requiresPayer() {
            return requiresPayer;
        }

        public boolean requiresPayee() {
            return requiresPayee;
        }

        /** 结算唯一键粒度：同一订单同一类型只能成功一次。 */
        public String idempotencySuffix() {
            return name();
        }
    }
}
