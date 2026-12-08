package com.feige.v2.commerce.application;

import java.time.Instant;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

final class SecondhandBuyerReservations {
    private SecondhandBuyerReservations() {
    }

    static void requireCapacity(SecondhandOrderRepository orders, SecondhandOfferRepository offers,
            long tenant, PublicId buyer, int additionalUnits, int limit, Instant now) {
        if (limit == 0 || additionalUnits == 0) return;
        int exclusiveUnits = offers == null ? 0 : offers.activeExclusiveUnits(tenant, buyer, now);
        Invariant.check(orders.activeReservationUnits(tenant, buyer) + exclusiveUnits <= (long) limit - additionalUnits,
                ErrorCode.QUOTA_EXCEEDED, "同时占用商品已达本校上限，请先释放已有占用");
    }

    static void requireCooldown(SecondhandOrderRepository orders, SecondhandOfferRepository offers,
            long tenant, PublicId buyer, PublicId listing, int minutes, Instant now) {
        if (minutes == 0) return;
        Instant cutoff = now.minusSeconds(minutes * 60L);
        Invariant.check(!orders.hasBuyerCancellationAfter(tenant, buyer, listing, cutoff)
                        && (offers == null || !offers.cancelledExclusiveAfter(tenant, buyer, listing, cutoff)),
                ErrorCode.CONFLICT, "你刚取消过这件商品的占用，请在本校规定的间隔后再试");
    }
}
