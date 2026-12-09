package com.feige.v2.commerce.port;

import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.BuyerUsage;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.LedgerEntry;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.Reservation;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/** Transactional persistence boundary for campaign subsidy budget projections and append-only entries. */
public interface SecondhandCampaignSubsidyRepository {

    /** Must be read with FOR UPDATE and before buyer usage or reservation rows. */
    Optional<SecondhandCampaignSubsidyBudget> findBudgetForUpdate(long tenantId, String campaignKey);

    boolean insertBudget(SecondhandCampaignSubsidyBudget initial, Instant at);

    /** Inserts the first row or CAS-updates an existing budget projection under its row lock. */
    boolean saveBudget(SecondhandCampaignSubsidyBudget next, Long expectedVersion, Instant at);

    /** Inserts a zero usage row if absent and returns it locked for update. */
    BuyerUsage findBuyerUsageForUpdate(long tenantId, String campaignKey, PublicId buyerId, Instant at);

    Optional<BuyerUsage> findBuyerUsage(long tenantId, String campaignKey, PublicId buyerId);

    /** CAS-updates a buyer usage projection already locked by findBuyerUsageForUpdate. */
    boolean saveBuyerUsage(BuyerUsage next, long expectedVersion, Instant at);

    /** Must be queried after budget and buyer usage locks during a reserve operation. */
    Optional<Reservation> findReservationByOrderForUpdate(long tenantId, PublicId orderId);

    Optional<Reservation> findReservation(long tenantId, PublicId reservationId);

    Optional<Reservation> findReservationByOrder(long tenantId, PublicId orderId);

    Optional<OrderSummary> orderSummary(long tenantId, PublicId orderId);

    record OrderSummary(String campaignKey, Money netConsumed, Money sellerDisbursed, Money refundReversed,
                        Money pendingRestoration, Money restored) { }

    Optional<Reservation> findReservationForUpdate(long tenantId, PublicId reservationId);

    void insertReservation(Reservation reservation, String businessEventKey, String requestFingerprint, Instant at);

    boolean updateReservation(Reservation next, long expectedVersion, String businessEventKey,
                              String requestFingerprint, Instant at);

    Optional<LedgerEntry> findEntryByBusinessEvent(long tenantId, String businessEventKey);

    void appendEntry(LedgerEntry entry);

    void enqueueRestoration(long tenantId, String campaignKey, PublicId reservationId, Money amount,
            String businessEventKey, Instant now);

    List<RestorationJob> claimDueRestorations(String workerId, int limit, Duration lease, Instant now);

    boolean retryRestoration(PublicId jobId, String workerId, Instant runAfter, String errorCode, Instant now);

    boolean completeRestoration(PublicId jobId, String workerId, Instant now);

    /** School-scoped summary for PC preview and audit pages. */
    Optional<BudgetSummary> summary(long tenantId, String campaignKey);

    record RestorationJob(PublicId id, long tenantId, String campaignKey, PublicId reservationId,
            Money amount, String businessEventKey, int attempts, String leaseOwner) { }

    record BudgetSummary(long tenantId, String campaignKey, long settingsRevision, Money allocated,
                         Money reserved, Money redeemed, Money disbursed, Money pendingRestoration, long version) {
        public BudgetSummary(long tenantId, String campaignKey, long settingsRevision, Money allocated,
                Money reserved, Money redeemed, long version) {
            this(tenantId, campaignKey, settingsRevision, allocated, reserved, redeemed, Money.ZERO_CNY,
                    Money.ZERO_CNY, version);
        }

        public Money available() {
            return allocated.subtract(reserved.add(redeemed).add(disbursed).add(pendingRestoration));
        }
    }

    record QuoteBudget(BudgetSummary budget, Money buyerReserved, Money buyerRedeemed, Money buyerDisbursed,
            long buyerVersion) {
        public Money buyerUsed() {
            return buyerReserved.add(buyerRedeemed).add(buyerDisbursed);
        }
    }

    Optional<QuoteBudget> quoteBudget(long tenantId, String campaignKey, PublicId buyerId);
}
