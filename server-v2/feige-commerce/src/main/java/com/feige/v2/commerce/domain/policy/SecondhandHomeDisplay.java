package com.feige.v2.commerce.domain.policy;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** School policies affect only the unfiltered recommendation feed. */
public record SecondhandHomeDisplay(int featuredCount, int sellerWindow, int sellerCap, boolean fillFeatured) {
    public static final int MAX_FEATURED = 20;
    public static final int MAX_WINDOW = 50;

    public SecondhandHomeDisplay {
        Invariant.check(featuredCount >= 0 && featuredCount <= MAX_FEATURED,
                ErrorCode.VALIDATION_FAILED, "精选位须为 0～20 个");
        Invariant.check(sellerWindow >= 1 && sellerWindow <= MAX_WINDOW && sellerCap >= 0 && sellerCap <= sellerWindow,
                ErrorCode.VALIDATION_FAILED, "曝光范围须为 1～50 件，卖家限额不得超过曝光范围");
    }

    public static SecondhandHomeDisplay defaults() {
        return new SecondhandHomeDisplay(0, 20, 0, false);
    }

    public boolean active() {
        return featuredCount > 0 || sellerCap > 0;
    }
}
