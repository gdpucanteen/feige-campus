package com.feige.v2.commerce.domain.policy;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/** Contract cost allocation for one secondhand collection, in CNY minor units. */
public final class SecondhandChannelFeeCalculator {

    private static final BigInteger BPS = BigInteger.valueOf(10_000);

    private SecondhandChannelFeeCalculator() {
    }

    public enum FeeBasis {
        PRE_CHANNEL_CHARGE,
        FINAL_BUYER_CHARGE
    }

    public record Split(int buyerBps, int sellerBps, int platformBps) {
        public Split {
            if (buyerBps < 0 || sellerBps < 0 || platformBps < 0
                    || (long) buyerBps + sellerBps + platformBps != 10_000L) {
                throw ErrorCode.VALIDATION_FAILED.of("渠道费分摊比例之和必须为 10000 基点");
            }
        }
    }

    public record Contract(int rateBps, Money fixedCost, FeeBasis feeBasis,
                           Split split, Money minimumPlatformMargin) {
        public Contract {
            if (rateBps < 0 || rateBps > 10_000) {
                throw ErrorCode.VALIDATION_FAILED.of("渠道合同费率必须在 0 到 10000 基点之间");
            }
            requireCnyNonNegative(fixedCost, "渠道固定费用");
            Objects.requireNonNull(feeBasis, "feeBasis");
            Objects.requireNonNull(split, "split");
            requireCnyNonNegative(minimumPlatformMargin, "平台毛利底线");
        }
    }

    public record Shares(Money buyer, Money seller, Money platform) {
    }

    public record Quote(Money channelCost, Shares shares, Money buyerCharge,
                        Money sellerReceives, Money platformMargin) {
    }

    public static Shares allocate(Money cost, Split split) {
        requireCnyNonNegative(cost, "渠道成本");
        Objects.requireNonNull(split, "split");
        int[] weights = {split.buyerBps(), split.sellerBps(), split.platformBps()};
        long[] parts = new long[3];
        BigInteger[] remainders = new BigInteger[3];
        long allocated = 0;
        for (int i = 0; i < weights.length; i++) {
            BigInteger[] division = BigInteger.valueOf(cost.minor())
                    .multiply(BigInteger.valueOf(weights[i])).divideAndRemainder(BPS);
            parts[i] = division[0].longValueExact();
            remainders[i] = division[1];
            allocated = Math.addExact(allocated, parts[i]);
        }
        long residual = cost.minor() - allocated;
        Integer[] order = {0, 1, 2};
        Arrays.sort(order, Comparator.comparing((Integer index) -> remainders[index]).reversed()
                .thenComparingInt(index -> index));
        for (int i = 0; i < residual; i++) {
            parts[order[i]]++;
        }
        return new Shares(Money.ofCnyMinor(parts[0]), Money.ofCnyMinor(parts[1]),
                Money.ofCnyMinor(parts[2]));
    }

    public static Quote quote(Money preChannelBuyerCharge, Money preChannelSellerReceives,
                              Money preChannelPlatformRevenue, Contract contract) {
        requireCnyNonNegative(preChannelBuyerCharge, "渠道费前买家应付");
        requireCnyNonNegative(preChannelSellerReceives, "渠道费前卖家到手");
        requireCnyNonNegative(preChannelPlatformRevenue, "渠道费前平台收入");
        Objects.requireNonNull(contract, "contract");

        long costMinor = contract.feeBasis() == FeeBasis.PRE_CHANNEL_CHARGE
                ? requireRepresentable(feeOn(BigInteger.valueOf(preChannelBuyerCharge.minor()), contract))
                : costOnFinalCharge(preChannelBuyerCharge.minor(), contract);
        Money channelCost = Money.ofCnyMinor(costMinor);
        Shares shares = allocate(channelCost, contract.split());
        if (shares.seller().isGreaterThan(preChannelSellerReceives)) {
            throw ErrorCode.CONFLICT.of("渠道费超过卖家到手金额，无法报价");
        }
        Money buyerCharge = Money.ofCnyMinor(requireRepresentable(
                BigInteger.valueOf(preChannelBuyerCharge.minor())
                        .add(BigInteger.valueOf(shares.buyer().minor()))));
        Money sellerReceives = preChannelSellerReceives.subtract(shares.seller());
        Money platformMargin = preChannelPlatformRevenue.subtractOrNegative(shares.platform());
        if (platformMargin.isLessThan(contract.minimumPlatformMargin())) {
            throw ErrorCode.CONFLICT.of("渠道费使平台毛利 " + platformMargin.minor()
                    + " 分低于毛利底线 " + contract.minimumPlatformMargin().minor() + " 分，无法报价");
        }
        return new Quote(channelCost, shares, buyerCharge, sellerReceives, platformMargin);
    }

    private static long costOnFinalCharge(long preChannelBuyerCharge, Contract contract) {
        BigInteger base = BigInteger.valueOf(preChannelBuyerCharge);
        if (feeOnFinalCharge(base, Long.MAX_VALUE, contract).compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw ErrorCode.CONFLICT.of("渠道费按最终扣款计费时无法报价");
        }
        // Fee(cost) - cost is non-increasing: adding one cost minor unit adds at most one
        // buyer minor unit, and contract rate never exceeds 100%. Find its first zero.
        long low = 0;
        long high = Long.MAX_VALUE;
        while (low < high) {
            long mid = low + ((high - low) >>> 1);
            if (feeOnFinalCharge(base, mid, contract).compareTo(BigInteger.valueOf(mid)) <= 0) {
                high = mid;
            } else {
                low = mid + 1;
            }
        }
        if (feeOnFinalCharge(base, low, contract).compareTo(BigInteger.valueOf(low)) != 0) {
            throw ErrorCode.CONFLICT.of("渠道费按最终扣款计费时无法报价");
        }
        return low;
    }

    private static BigInteger feeOnFinalCharge(BigInteger base, long channelCost, Contract contract) {
        Shares shares = allocate(Money.ofCnyMinor(channelCost), contract.split());
        return feeOn(base.add(BigInteger.valueOf(shares.buyer().minor())), contract);
    }

    private static BigInteger feeOn(BigInteger charge, Contract contract) {
        return charge.multiply(BigInteger.valueOf(contract.rateBps()))
                .add(BPS.divide(BigInteger.TWO)).divide(BPS)
                .add(BigInteger.valueOf(contract.fixedCost().minor()));
    }

    private static long requireRepresentable(BigInteger minor) {
        if (minor.signum() < 0 || minor.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw ErrorCode.CONFLICT.of("渠道费或买家扣款超出分金额上限，无法报价");
        }
        return minor.longValueExact();
    }

    private static Money requireCnyNonNegative(Money value, String name) {
        requireCny(value, name);
        if (value.isNegative()) throw ErrorCode.VALIDATION_FAILED.of(name + "不能为负数");
        return value;
    }

    private static Money requireCny(Money value, String name) {
        Objects.requireNonNull(value, name);
        if (!Money.CNY.equals(value.currency())) {
            throw ErrorCode.VALIDATION_FAILED.of(name + "必须使用 CNY");
        }
        return value;
    }
}
