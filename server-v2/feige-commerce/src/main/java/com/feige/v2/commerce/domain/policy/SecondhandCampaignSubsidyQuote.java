package com.feige.v2.commerce.domain.policy;

import java.math.BigInteger;
import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.QuoteBudget;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/** Computes the signed buyer discount while respecting frozen campaign and buyer limits. */
public final class SecondhandCampaignSubsidyQuote {
    private static final BigInteger BASIS_POINTS = BigInteger.valueOf(10_000);

    private SecondhandCampaignSubsidyQuote() { }

    public static Money calculate(Subsidy rule, Money itemAmount, QuoteBudget budget) {
        return calculate(rule, itemAmount, itemAmount, budget);
    }

    public static Money calculate(Subsidy rule, Money itemAmount, Money sellerNet, QuoteBudget budget) {
        Objects.requireNonNull(rule, "rule");
        requireNonnegativeCny(itemAmount, "商品金额");
        requireNonnegativeCny(sellerNet, "卖家净额");
        if (!rule.enabled() || itemAmount.isZero()) return Money.ZERO_CNY;
        if (budget == null) throw ErrorCode.CONFLICT.of("专题补贴预算事实不存在");
        Money discount = candidateDiscount(rule, itemAmount, sellerNet, budget.buyerUsed());
        if (discount.isPositive() && budget.budget().available().isLessThan(discount)) {
            throw ErrorCode.CONFLICT.of("专题补贴预算不足，请刷新后重试");
        }
        return discount;
    }

    public static Money candidateDiscount(Subsidy rule, Money itemAmount, Money sellerNet, Money buyerUsed) {
        Objects.requireNonNull(rule, "rule");
        requireNonnegativeCny(itemAmount, "商品金额");
        requireNonnegativeCny(sellerNet, "卖家净额");
        requireNonnegativeCny(buyerUsed, "买家已用补贴");
        if (!rule.enabled() || itemAmount.isZero()) return Money.ZERO_CNY;
        long calculatedMinor = switch (rule.discountType()) {
            case FIXED -> rule.discountValue();
            case PERCENT_BPS -> BigInteger.valueOf(itemAmount.minor())
                    .multiply(BigInteger.valueOf(rule.discountValue()))
                    .divide(BASIS_POINTS)
                    .longValueExact();
        };
        Money discount = lesser(Money.ofCnyMinor(calculatedMinor),
                Money.ofCnyMinor(rule.perOrderCapMinor()));
        discount = lesser(discount, itemAmount);
        discount = lesser(discount, sellerNet);
        Money buyerCap = Money.ofCnyMinor(rule.perBuyerCapMinor());
        if (buyerUsed.isGreaterThan(buyerCap)) {
            throw ErrorCode.INTERNAL_ERROR.of("买家专题补贴用量超过配置上限");
        }
        return lesser(discount, buyerCap.subtract(buyerUsed));
    }

    private static void requireNonnegativeCny(Money amount, String name) {
        Objects.requireNonNull(amount, name);
        if (!Money.CNY.equals(amount.currency()) || amount.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of(name + "必须为非负 CNY 金额");
        }
    }

    private static Money lesser(Money left, Money right) {
        return left.isLessThan(right) ? left : right;
    }
}
