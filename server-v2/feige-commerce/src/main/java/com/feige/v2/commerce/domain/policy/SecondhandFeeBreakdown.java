package com.feige.v2.commerce.domain.policy;

import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/** 二手订单的不可变费用事实，所有金额均为 CNY 分。 */
public record SecondhandFeeBreakdown(
        Money itemAmount,
        Money buyerServiceFee,
        Money sellerCommission,
        Money buyerTotal,
        Money sellerNet,
        Money platformRevenue,
        Money errandFee,
        Money subsidyDiscount) {

    /**
     * 不含跑腿费的旧口径（老调用点零改动）：errandFee = 0 时两者完全等价。
     */
    public SecondhandFeeBreakdown(Money itemAmount, Money buyerServiceFee, Money sellerCommission,
                                  Money buyerTotal, Money sellerNet, Money platformRevenue) {
        this(itemAmount, buyerServiceFee, sellerCommission, buyerTotal, sellerNet, platformRevenue,
                Money.ZERO_CNY, Money.ZERO_CNY);
    }

    public SecondhandFeeBreakdown(Money itemAmount, Money buyerServiceFee, Money sellerCommission,
            Money buyerTotal, Money sellerNet, Money platformRevenue, Money errandFee) {
        this(itemAmount, buyerServiceFee, sellerCommission, buyerTotal, sellerNet, platformRevenue,
                errandFee, Money.ZERO_CNY);
    }

    /**
     * 把"买家承担的这一趟跑腿费"并进买家实付（合票，owner 2026-11-09）：
     * 商品款与服务费不变，买家实付 = 商品款 + 买家服务费 + 跑腿费；
     * <b>跑腿费不进平台收入</b>——它是替骑手代收的钱，平台收入仍只是"买家服务费 + 卖家佣金"。
     * 谁最后拿到这笔代收款由跑腿单结算决定，本记录只负责"买家该付多少、卖家该拿多少"。
     */
    public SecondhandFeeBreakdown withErrandFee(Money fee) {
        Objects.requireNonNull(fee, "errandFee");
        if (fee.isZero()) return this;
        return new SecondhandFeeBreakdown(itemAmount, buyerServiceFee, sellerCommission,
                buyerTotal.add(fee), sellerNet, platformRevenue, fee, subsidyDiscount);
    }

    /** Buyer-only campaign funding reduces the payable while preserving frozen seller and platform amounts. */
    public SecondhandFeeBreakdown withSubsidyDiscount(Money discount) {
        Objects.requireNonNull(discount, "subsidyDiscount");
        if (!Money.CNY.equals(discount.currency()) || discount.isNegative()
                || discount.isGreaterThan(itemAmount) || discount.isGreaterThan(sellerNet)) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴优惠须为不超过商品金额和卖家净额的非负 CNY 金额");
        }
        if (discount.isZero()) return this;
        return new SecondhandFeeBreakdown(itemAmount, buyerServiceFee, sellerCommission,
                buyerTotal.subtract(discount), sellerNet, platformRevenue, errandFee, discount);
    }

    public SecondhandFeeBreakdown {
        itemAmount = requireCnyNonNegative(itemAmount, "商品金额");
        buyerServiceFee = requireCnyNonNegative(buyerServiceFee, "买家服务费");
        sellerCommission = requireCnyNonNegative(sellerCommission, "卖家佣金");
        buyerTotal = requireCnyNonNegative(buyerTotal, "买家实付");
        sellerNet = requireCnyNonNegative(sellerNet, "卖家到账");
        platformRevenue = requireCnyNonNegative(platformRevenue, "平台收入");
        errandFee = requireCnyNonNegative(errandFee, "跑腿费");
        subsidyDiscount = requireCnyNonNegative(subsidyDiscount, "专题补贴优惠");
        if (subsidyDiscount.isGreaterThan(itemAmount) || subsidyDiscount.isGreaterThan(sellerNet)
                || buyerTotal.minor() != Math.addExact(itemAmount.minor(),
                        Math.addExact(buyerServiceFee.minor(), errandFee.minor())) - subsidyDiscount.minor()) {
            throw ErrorCode.VALIDATION_FAILED.of("买家实付与商品金额/服务费/跑腿费不一致");
        }
        if (sellerNet.minor() + sellerCommission.minor() != itemAmount.minor()) {
            throw ErrorCode.VALIDATION_FAILED.of("卖家到账与商品金额/佣金不一致");
        }
        if (platformRevenue.minor() != buyerServiceFee.minor() + sellerCommission.minor()) {
            throw ErrorCode.VALIDATION_FAILED.of("平台收入与费用明细不一致");
        }
    }

    private static Money requireCnyNonNegative(Money value, String name) {
        Objects.requireNonNull(value, name);
        if (!Money.CNY.equals(value.currency()) || value.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of(name + "必须是非负 CNY 金额");
        }
        return value;
    }
}
