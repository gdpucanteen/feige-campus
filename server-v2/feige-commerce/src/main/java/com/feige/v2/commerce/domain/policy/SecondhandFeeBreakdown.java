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
        Money platformRevenue) {

    public SecondhandFeeBreakdown {
        itemAmount = requireCnyNonNegative(itemAmount, "商品金额");
        buyerServiceFee = requireCnyNonNegative(buyerServiceFee, "买家服务费");
        sellerCommission = requireCnyNonNegative(sellerCommission, "卖家佣金");
        buyerTotal = requireCnyNonNegative(buyerTotal, "买家实付");
        sellerNet = requireCnyNonNegative(sellerNet, "卖家到账");
        platformRevenue = requireCnyNonNegative(platformRevenue, "平台收入");
        if (buyerTotal.minor() != itemAmount.minor() + buyerServiceFee.minor()) {
            throw ErrorCode.VALIDATION_FAILED.of("买家实付与商品金额/服务费不一致");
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
