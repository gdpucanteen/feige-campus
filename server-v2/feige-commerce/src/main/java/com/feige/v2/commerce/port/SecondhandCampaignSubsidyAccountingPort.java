package com.feige.v2.commerce.port;

import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.id.PublicId;

/** Internal double-entry funding boundary for campaign subsidy budget changes. */
public interface SecondhandCampaignSubsidyAccountingPort {

    /** Current confirmed platform-income amount available to fund additional subsidy allocations. */
    default Money confirmedPlatformRevenueAvailable(long tenantId) {
        return Money.ZERO_CNY;
    }

    /** Transfers confirmed platform revenue into the platform subsidy liability pool, in the caller's transaction. */
    void allocate(long tenantId, String campaignKey, String businessEventKey, Money amount);

    /** Restores budget after a post-settlement refund once platform revenue is available again. */
    default void restoreFromPlatformRevenue(long tenantId, String campaignKey, String businessEventKey, Money amount) {
        allocate(tenantId, campaignKey, businessEventKey, amount);
    }

    /** Transfers a redeemed subsidy from the platform liability pool into the order seller wallet. */
    default void disburseToSeller(long tenantId, String campaignKey, PublicId orderId,
            PublicId sellerWalletId, String businessEventKey, Money amount) {
        throw new UnsupportedOperationException("order-bound seller subsidy disbursement is not configured");
    }

    /** @deprecated Seller subsidy disbursements must carry the order ID as a ledger source fact. */
    @Deprecated(forRemoval = true)
    default void disburseToSeller(long tenantId, String campaignKey, String businessEventKey,
            PublicId sellerWalletId, Money amount) {
        throw new UnsupportedOperationException("order-bound seller subsidy disbursement is required");
    }

    /** Returns only uncommitted budget from the subsidy pool to platform revenue. */
    void returnUncommitted(long tenantId, String campaignKey, String businessEventKey, Money amount);
}
