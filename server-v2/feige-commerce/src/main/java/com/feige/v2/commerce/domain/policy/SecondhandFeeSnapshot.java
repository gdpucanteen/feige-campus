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
     * 结算放款（V50 语义）：费率在创建时冻结，放款额按<b>未退款比例</b>切冻结的卖家净额——
     * 放款 = 卖家净额 × (担保余额 / 买家实付)，取整口径 HALF_UP 与费率计算器一致。
     *
     * <p>基数刻意不是担保余额：进担保户的是 {@code buyerTotal = 货款 + 买家服务费}，而买家服务费
     * 从设计上就是平台收入，不属于卖家。按余额扣佣（旧口径）会把服务费里按比例的那一份放给卖家
     * ——10000 货款 / 500 服务费 / 1000 佣金放出 9450 而不是 9000，佣金为 0 时更是把整笔服务费
     * 连货款一起放走。退款只减少比例、不改变"谁该拿哪一份"：
     * 例 10000 货款、2% 佣金、无买家服务费、部分退款 3000 → 9800 × 7000/10000 = 6860。
     */
    public Money sellerNetOn(Money heldBalance) {
        if (buyerTotal.minor() <= 0) {
            // 零金额订单：担保户本来就没进钱，余额为 0 时放款也是 0（不能拿 0 做除数）。
            return new Money(0L, heldBalance.currency());
        }
        long payout = java.math.BigDecimal.valueOf(sellerNet.minor())
                .multiply(java.math.BigDecimal.valueOf(heldBalance.minor()))
                .divide(java.math.BigDecimal.valueOf(buyerTotal.minor()), 0, java.math.RoundingMode.HALF_UP)
                .longValueExact();
        return new Money(payout, heldBalance.currency());
    }
}
