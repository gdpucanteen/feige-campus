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
}
