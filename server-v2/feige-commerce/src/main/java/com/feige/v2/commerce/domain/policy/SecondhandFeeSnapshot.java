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
        Money errandFee,
        Instant createdAt) {

    /** 不含跑腿费的旧口径（errandFee = 0）。 */
    public SecondhandFeeSnapshot(long tenantId, PublicId orderId, Money itemAmount, Money buyerServiceFee,
                                 Money sellerCommission, Money buyerTotal, Money sellerNet, Money platformRevenue,
                                 Instant createdAt) {
        this(tenantId, orderId, itemAmount, buyerServiceFee, sellerCommission, buyerTotal, sellerNet,
                platformRevenue, Money.ZERO_CNY, createdAt);
    }

    public SecondhandFeeSnapshot {
        if (tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(createdAt, "createdAt");
        SecondhandFeeBreakdown expected = new SecondhandFeeBreakdown(itemAmount, buyerServiceFee, sellerCommission,
                buyerTotal, sellerNet, platformRevenue, errandFee);
        itemAmount = expected.itemAmount();
        buyerServiceFee = expected.buyerServiceFee();
        sellerCommission = expected.sellerCommission();
        buyerTotal = expected.buyerTotal();
        sellerNet = expected.sellerNet();
        platformRevenue = expected.platformRevenue();
        errandFee = expected.errandFee();
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
                                           SecondhandFeeBreakdown breakdown, Instant createdAt) {
        Objects.requireNonNull(breakdown, "breakdown");
        return new SecondhandFeeSnapshot(tenantId, orderId, breakdown.itemAmount(), breakdown.buyerServiceFee(),
                breakdown.sellerCommission(), breakdown.buyerTotal(), breakdown.sellerNet(),
                breakdown.platformRevenue(), breakdown.errandFee(), createdAt);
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
    /**
     * 担保余额里"替骑手代收的那一段"：跑腿费 × (担保余额 / 买家实付)，取整口径与
     * {@link #sellerNetOn(Money)} 一致。买家全额付款时就是原值；部分退款按未退比例收缩
     * （退款退的是买家实付，跑腿费那一段也按比例回到买家手里）。
     */
    public Money errandFeeOn(Money heldBalance) {
        return prorated(errandFee, heldBalance);
    }

    /**
     * 结算时该转成平台收入的那一段：{@code 担保余额 − 卖家放款 − 代收跑腿费}。
     *
     * <p><b>为什么不能沿用 {@code held − payout}</b>：合票后担保余额含跑腿费（V170），
     * 用差额当平台收入会把代收的骑手钱记成平台佣金收入——日报表虚高、骑手结算时再出账就对不上。
     * 跑腿费这一段刻意留在担保护里当负债（下一批由骑手结算从担保持有转出），
     * 转出之前它既不是平台收入、也不该放给卖家。
     */
    public Money platformFeeOn(Money heldBalance) {
        Money fee = prorated(platformRevenue, heldBalance);
        if (fee.isNegative()) {
            return new Money(0L, heldBalance.currency());
        }
        return fee;
    }

    /** 按"未退比例"切一个冻结金额；零金额订单不做除法。 */
    private Money prorated(Money frozen, Money heldBalance) {
        if (buyerTotal.minor() <= 0) {
            return new Money(0L, heldBalance.currency());
        }
        long part = java.math.BigDecimal.valueOf(frozen.minor())
                .multiply(java.math.BigDecimal.valueOf(heldBalance.minor()))
                .divide(java.math.BigDecimal.valueOf(buyerTotal.minor()), 0, java.math.RoundingMode.HALF_UP)
                .longValueExact();
        return new Money(part, heldBalance.currency());
    }

    /**
     * 放款额（V172）：冻结净额按未退比例切片后，再扣掉平台替卖家垫付的那趟跑腿费。
     *
     * <p>扣到 0 为止：卖家净额连运费都不够时，剩下的差额是平台售后成本（不能让放款变负数，
     * 负放款在资金上下文里会被当成反向指令）。佣金腿不受影响——垫付的钱不是平台收入。
     */
    public Money payoutOn(Money heldBalance, Money sellerAdvance) {
        Money net = sellerNetOn(heldBalance);
        if (sellerAdvance == null || !sellerAdvance.isPositive()) {
            return net;
        }
        // Money.subtract 对"负数结果"直接抛（余额不足），所以要显式比大小，而不是减完再判负。
        if (sellerAdvance.isGreaterThan(net)) {
            return new Money(0L, net.currency());
        }
        return net.subtract(sellerAdvance);
    }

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
