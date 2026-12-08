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
        Instant createdAt,
        Integer errandPricingRevision,
        SecondhandPaymentRoute paymentRoute,
        SecondhandChannelFeeEstimate channelFeeEstimate,
        Money subsidyDiscount,
        String subsidyCampaignKey,
        long subsidySettingsRevision) {

    public SecondhandFeeSnapshot(long tenantId, PublicId orderId, Money itemAmount, Money buyerServiceFee,
            Money sellerCommission, Money buyerTotal, Money sellerNet, Money platformRevenue, Money errandFee,
            Instant createdAt, Integer errandPricingRevision, SecondhandPaymentRoute paymentRoute,
            SecondhandChannelFeeEstimate channelFeeEstimate) {
        this(tenantId, orderId, itemAmount, buyerServiceFee, sellerCommission, buyerTotal, sellerNet,
                platformRevenue, errandFee, createdAt, errandPricingRevision, paymentRoute, channelFeeEstimate,
                Money.ZERO_CNY, null, 0);
    }

    public SecondhandFeeSnapshot(long tenantId, PublicId orderId, Money itemAmount, Money buyerServiceFee,
                                 Money sellerCommission, Money buyerTotal, Money sellerNet, Money platformRevenue,
                                 Money errandFee, Instant createdAt, Integer errandPricingRevision) {
        this(tenantId, orderId, itemAmount, buyerServiceFee, sellerCommission, buyerTotal, sellerNet,
                platformRevenue, errandFee, createdAt, errandPricingRevision, null, null);
    }

    /** 历史/旧调用形态没有可追溯的价目版本，revision 保持 NULL。 */
    public SecondhandFeeSnapshot(long tenantId, PublicId orderId, Money itemAmount, Money buyerServiceFee,
                                 Money sellerCommission, Money buyerTotal, Money sellerNet, Money platformRevenue,
                                 Money errandFee, Instant createdAt) {
        this(tenantId, orderId, itemAmount, buyerServiceFee, sellerCommission, buyerTotal, sellerNet,
                platformRevenue, errandFee, createdAt, null);
    }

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
        if (errandPricingRevision != null && errandPricingRevision < 0) {
            throw new IllegalArgumentException("errandPricingRevision must be non-negative");
        }
        if (channelFeeEstimate != null && (paymentRoute == null
                || !channelFeeEstimate.rule().channel().equals(paymentRoute.channel()))) {
            throw new IllegalArgumentException("channel fee estimate must match the frozen payment route");
        }
        Objects.requireNonNull(subsidyDiscount, "subsidyDiscount");
        if (!Money.CNY.equals(subsidyDiscount.currency()) || subsidyDiscount.isNegative()
                || subsidyDiscount.isGreaterThan(sellerNet) || subsidySettingsRevision < 0
                || (subsidyCampaignKey == null) != subsidyDiscount.isZero()
                || (subsidyCampaignKey != null && !subsidyCampaignKey.matches("[a-z][a-z0-9-]{0,31}"))) {
            throw new IllegalArgumentException("invalid frozen campaign subsidy snapshot");
        }
        SecondhandFeeBreakdown expected = new SecondhandFeeBreakdown(itemAmount, buyerServiceFee, sellerCommission,
                buyerTotal, sellerNet, platformRevenue, errandFee, subsidyDiscount);
        itemAmount = expected.itemAmount();
        buyerServiceFee = expected.buyerServiceFee();
        sellerCommission = expected.sellerCommission();
        buyerTotal = expected.buyerTotal();
        sellerNet = expected.sellerNet();
        platformRevenue = expected.platformRevenue();
        errandFee = expected.errandFee();
        subsidyDiscount = expected.subsidyDiscount();
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
                                           SecondhandFeeBreakdown breakdown, Instant createdAt) {
        return of(tenantId, orderId, breakdown, createdAt, null);
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
                                           SecondhandFeeBreakdown breakdown, Instant createdAt,
                                           Integer errandPricingRevision) {
        return of(tenantId, orderId, breakdown, createdAt, errandPricingRevision, null);
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
                                           SecondhandFeeBreakdown breakdown, Instant createdAt,
                                           Integer errandPricingRevision, SecondhandPaymentRoute paymentRoute) {
        return of(tenantId, orderId, breakdown, createdAt, errandPricingRevision, paymentRoute, null);
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
                                           SecondhandFeeBreakdown breakdown, Instant createdAt,
                                           Integer errandPricingRevision, SecondhandPaymentRoute paymentRoute,
                                           SecondhandChannelFeeEstimate channelFeeEstimate) {
        return of(tenantId, orderId, breakdown, createdAt, errandPricingRevision, paymentRoute,
                channelFeeEstimate, null, 0);
    }

    public static SecondhandFeeSnapshot of(long tenantId, PublicId orderId,
            SecondhandFeeBreakdown breakdown, Instant createdAt, Integer errandPricingRevision,
            SecondhandPaymentRoute paymentRoute, SecondhandChannelFeeEstimate channelFeeEstimate,
            String subsidyCampaignKey, long subsidySettingsRevision) {
        Objects.requireNonNull(breakdown, "breakdown");
        return new SecondhandFeeSnapshot(tenantId, orderId, breakdown.itemAmount(), breakdown.buyerServiceFee(),
                breakdown.sellerCommission(), breakdown.buyerTotal(), breakdown.sellerNet(),
                breakdown.platformRevenue(), breakdown.errandFee(), createdAt, errandPricingRevision, paymentRoute,
                channelFeeEstimate, breakdown.subsidyDiscount(), subsidyCampaignKey, subsidySettingsRevision);
    }

    /**
     * 结算放款（V50 语义）：费率在创建时冻结，卖家净额、平台收入和代收跑腿费按<b>未退款比例</b>
     * 做一次最大余数法分配；放款额取其中的卖家净额。三项合计严格等于有效担保余额，
     * 避免分别 HALF_UP 造成超付。全额无退款时保留冻结原值。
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
        return allocate(heldBalance)[2];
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
        return allocate(heldBalance)[1];
    }

    /**
     * 按未退比例一次分配卖家净额、平台收入和代收跑腿费。三项先向下取整，再按余数从大到小
     * 补残差（同余数固定卖家 → 平台 → 跑腿），保证非负且合计严格等于有效担保余额。
     * 全额无退款直接返回冻结原值，保持既有金额口径。
     */
    private Money[] allocate(Money heldBalance) {
        Objects.requireNonNull(heldBalance, "heldBalance");
        String currency = heldBalance.currency();
        long total = buyerTotal.minor();
        long held = Math.max(0L, Math.min(heldBalance.minor(), total));
        if (held == 0L || total <= 0L) {
            return new Money[] {new Money(0L, currency), new Money(0L, currency), new Money(0L, currency)};
        }
        long[] frozen = {sellerNet.subtract(subsidyDiscount).minor(), platformRevenue.minor(), errandFee.minor()};
        long[] parts = new long[3];
        java.math.BigInteger[] remainders = new java.math.BigInteger[3];
        java.math.BigInteger numeratorBase = java.math.BigInteger.valueOf(held);
        java.math.BigInteger denominator = java.math.BigInteger.valueOf(total);
        long allocated = 0L;
        for (int i = 0; i < frozen.length; i++) {
            java.math.BigInteger numerator = java.math.BigInteger.valueOf(frozen[i]).multiply(numeratorBase);
            java.math.BigInteger[] divided = numerator.divideAndRemainder(denominator);
            parts[i] = divided[0].longValueExact();
            remainders[i] = divided[1];
            allocated = Math.addExact(allocated, parts[i]);
        }
        long residual = held - allocated;
        Integer[] order = {0, 1, 2};
        java.util.Arrays.sort(order, java.util.Comparator.comparing(
                        (Integer index) -> remainders[index]).reversed()
                .thenComparingInt(index -> index));
        for (int i = 0; i < residual; i++) {
            parts[order[i]]++;
        }
        return new Money[] {
                new Money(parts[0], currency), new Money(parts[1], currency), new Money(parts[2], currency)
        };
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
        return allocate(heldBalance)[0];
    }

    /** The platform-funded seller portion follows the successfully retained buyer payment proportion. */
    public Money subsidyPayoutOn(Money heldBalance) {
        Objects.requireNonNull(heldBalance, "heldBalance");
        if (subsidyDiscount.isZero()) return Money.ZERO_CNY;
        if (buyerTotal.isZero()) return subsidyDiscount;
        long held = Math.max(0L, Math.min(heldBalance.minor(), buyerTotal.minor()));
        Money refunded = Money.ofCnyMinor(buyerTotal.minor() - held);
        return subsidyDiscount.subtract(subsidyReversalOn(refunded));
    }

    /** Cumulative successful refund share reversed against the frozen promotion, rounded down to cents. */
    public Money subsidyReversalOn(Money cumulativeRefunded) {
        Objects.requireNonNull(cumulativeRefunded, "cumulativeRefunded");
        if (!Money.CNY.equals(cumulativeRefunded.currency()) || cumulativeRefunded.isNegative()) {
            throw new IllegalArgumentException("cumulative refund must be non-negative CNY");
        }
        if (subsidyDiscount.isZero() || cumulativeRefunded.isZero()) return Money.ZERO_CNY;
        if (cumulativeRefunded.isGreaterThan(buyerTotal) || buyerTotal.isZero()) return subsidyDiscount;
        long reversed = java.math.BigInteger.valueOf(subsidyDiscount.minor())
                .multiply(java.math.BigInteger.valueOf(cumulativeRefunded.minor()))
                .divide(java.math.BigInteger.valueOf(buyerTotal.minor()))
                .longValueExact();
        return Money.ofCnyMinor(reversed);
    }
}
