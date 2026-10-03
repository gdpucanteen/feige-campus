package com.feige.v2.commerce.domain.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/** 纯函数费用计算器，禁止使用浮点金额。 */
public final class SecondhandFeeCalculator {

    private static final BigDecimal BPS = BigDecimal.valueOf(10_000);

    private SecondhandFeeCalculator() {
    }

    public static SecondhandFeeBreakdown calculate(Money itemAmount, boolean member,
                                                   SecondhandGlobalSettings.FeePolicy policy) {
        Objects.requireNonNull(itemAmount, "itemAmount");
        Objects.requireNonNull(policy, "policy");
        policy.validate();
        if (!Money.CNY.equals(itemAmount.currency()) || itemAmount.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("商品金额必须是非负 CNY 金额");
        }
        int buyerRate = effectiveRate(policy.buyerServiceFeeBps(),
                member ? policy.memberServiceFeeDiscountBps() : 0);
        int sellerRate = effectiveRate(policy.sellerCommissionBps(),
                member ? policy.memberCommissionDiscountBps() : 0);
        Money buyerFee = Money.ofCnyMinor(feeMinor(itemAmount.minor(), buyerRate));
        Money sellerCommission = Money.ofCnyMinor(feeMinor(itemAmount.minor(), sellerRate));
        Money buyerTotal = itemAmount.add(buyerFee);
        Money sellerNet = itemAmount.subtract(sellerCommission);
        Money platformRevenue = buyerFee.add(sellerCommission);
        return new SecondhandFeeBreakdown(itemAmount, buyerFee, sellerCommission,
                buyerTotal, sellerNet, platformRevenue);
    }

    private static int effectiveRate(int baseRate, int discountBps) {
        return BigDecimal.valueOf(baseRate)
                .multiply(BPS.subtract(BigDecimal.valueOf(discountBps)))
                .divide(BPS, 0, RoundingMode.HALF_UP)
                .intValueExact();
    }

    private static long feeMinor(long amountMinor, int rateBps) {
        return BigDecimal.valueOf(amountMinor)
                .multiply(BigDecimal.valueOf(rateBps))
                .divide(BPS, 0, RoundingMode.HALF_UP)
                .longValueExact();
    }
}
