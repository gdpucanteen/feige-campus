package com.feige.v2.commerce.domain.policy;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/** Immutable fee facts frozen when a secondhand order is created. */
public record SecondhandFeeSnapshot(
        long tenantId,
        PublicId orderId,
        Money itemAmount,
        Money buyerServiceFee,
        Money sellerCommission,
        Money buyerTotal,
        Money sellerNet,
        Money platformRevenue,
        Instant createdAt) {
    public SecondhandFeeSnapshot {
        if (tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(createdAt, "createdAt");
        SecondhandFeeBreakdown expected = new SecondhandFeeBreakdown(itemAmount, buyerServiceFee, sellerCommission,
                buyerTotal, sellerNet, platformRevenue);
        itemAmount = expected.itemAmount();
        buyerServiceFee = expected.buyerServiceFee();
        sellerCommission = expected.sellerCommission();
        buyerTotal = expected.buyerTotal();
        sellerNet = expected.sellerNet();
        platformRevenue = expected.platformRevenue();
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
                                           SecondhandFeeBreakdown breakdown, Instant createdAt) {
        Objects.requireNonNull(breakdown, "breakdown");
        return new SecondhandFeeSnapshot(tenantId, orderId, breakdown.itemAmount(), breakdown.buyerServiceFee(),
                breakdown.sellerCommission(), breakdown.buyerTotal(), breakdown.sellerNet(),
                breakdown.platformRevenue(), createdAt);
    }

    /**
     * 结算放款（V50 语义）：费率在创建时冻结，但放款基数按<b>已落账退款之后</b>的担保余额算——
     * 放款 = 余额 − 余额 × (冻结卖家佣金 / 冻结商品额)，佣金取整口径 HALF_UP 与费率计算器一致。
     * 例：10000 分订单、2% 佣金、部分退款 3000 后 → (10000−3000) × 98% = 6860。
     */
    public Money sellerNetOn(Money heldBalance) {
        if (itemAmount.minor() <= 0 || sellerCommission.minor() == 0) {
            return heldBalance;
        }
        long commissionOnBalance = java.math.BigDecimal.valueOf(heldBalance.minor())
                .multiply(java.math.BigDecimal.valueOf(sellerCommission.minor()))
                .divide(java.math.BigDecimal.valueOf(itemAmount.minor()), 0, java.math.RoundingMode.HALF_UP)
                .longValueExact();
        return heldBalance.subtract(new Money(commissionOnBalance, heldBalance.currency()));
    }
}
