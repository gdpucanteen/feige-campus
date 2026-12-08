package com.feige.v2.commerce.domain.policy;

import java.util.Objects;
import java.time.Instant;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/** Immutable projections and transitions for a school-scoped campaign subsidy budget. */
public record SecondhandCampaignSubsidyBudget(long tenantId, String campaignKey, long settingsRevision,
        Money allocated, Money reserved, Money redeemed, Money disbursed, Money pendingRestoration, long version) {

    public SecondhandCampaignSubsidyBudget(long tenantId, String campaignKey, long settingsRevision,
            Money allocated, Money reserved, Money redeemed, long version) {
        this(tenantId, campaignKey, settingsRevision, allocated, reserved, redeemed, Money.ZERO_CNY,
                Money.ZERO_CNY, version);
    }

    public SecondhandCampaignSubsidyBudget {
        if (tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
        Objects.requireNonNull(campaignKey, "campaignKey");
        if (!campaignKey.matches("[a-z][a-z0-9-]{0,31}")) {
            throw ErrorCode.VALIDATION_FAILED.of("专题编码无效");
        }
        if (settingsRevision < 0 || version < 0) throw new IllegalArgumentException("revision/version must be nonnegative");
        requireNonnegativeCny(allocated, "allocated");
        requireNonnegativeCny(reserved, "reserved");
        requireNonnegativeCny(redeemed, "redeemed");
        requireNonnegativeCny(disbursed, "disbursed");
        requireNonnegativeCny(pendingRestoration, "pendingRestoration");
        Invariant.check(!reserved.add(redeemed).add(disbursed).add(pendingRestoration).isGreaterThan(allocated), ErrorCode.INTERNAL_ERROR,
                "专题预算余额投影超出已拨预算");
    }

    public Money available() {
        return allocated.subtract(reserved.add(redeemed).add(disbursed).add(pendingRestoration));
    }

    public SecondhandCampaignSubsidyBudget configure(Money target, long nextSettingsRevision,
            long expectedVersion) {
        requireVersion(expectedVersion);
        requireNonnegativeCny(target, "target");
        Invariant.check(nextSettingsRevision > settingsRevision, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "专题补贴设置版本未前进");
        Invariant.check(!reserved.add(redeemed).add(disbursed).add(pendingRestoration).isGreaterThan(target), ErrorCode.CONFLICT,
                "已预占或核销补贴高于新预算");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, nextSettingsRevision, target,
                reserved, redeemed, disbursed, pendingRestoration, Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget reserve(Money amount, long expectedSettingsRevision) {
        requirePositiveCny(amount, "reserve amount");
        Invariant.check(settingsRevision == expectedSettingsRevision, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "专题预算版本已变化");
        Invariant.check(!amount.isGreaterThan(available()), ErrorCode.CONFLICT, "专题补贴预算不足");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated,
                reserved.add(amount), redeemed, disbursed, pendingRestoration, Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget release(Money amount) {
        requirePositiveCny(amount, "release amount");
        Invariant.check(!amount.isGreaterThan(reserved), ErrorCode.CONFLICT, "释放金额超过专题预占补贴");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated,
                reserved.subtract(amount), redeemed, disbursed, pendingRestoration, Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget redeem(Money amount) {
        requirePositiveCny(amount, "redeem amount");
        Invariant.check(!amount.isGreaterThan(reserved), ErrorCode.CONFLICT, "核销金额超过专题预占补贴");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated,
                reserved.subtract(amount), redeemed.add(amount), disbursed, pendingRestoration, Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget settle(Money amount) {
        requirePositiveCny(amount, "settled subsidy amount");
        Invariant.check(!amount.isGreaterThan(redeemed), ErrorCode.CONFLICT, "结算金额超过已核销专题补贴");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated, reserved,
                redeemed.subtract(amount), disbursed.add(amount), pendingRestoration, Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget reversePreSettlementRefund(Money amount) {
        requirePositiveCny(amount, "refund reversal amount");
        Invariant.check(!amount.isGreaterThan(redeemed), ErrorCode.CONFLICT, "退款冲回补贴超过已核销金额");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated,
                reserved, redeemed.subtract(amount), disbursed, pendingRestoration, Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget reverseRefund(Money amount) {
        return reversePreSettlementRefund(amount);
    }

    public SecondhandCampaignSubsidyBudget reversePostSettlementRefund(Money amount) {
        requirePositiveCny(amount, "post-settlement refund reversal amount");
        Invariant.check(!amount.isGreaterThan(disbursed), ErrorCode.CONFLICT,
                "结算后退款冲回补贴超过已拨付金额");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated, reserved,
                redeemed, disbursed.subtract(amount), pendingRestoration.add(amount), Math.addExact(version, 1));
    }

    public SecondhandCampaignSubsidyBudget restorePending(Money amount) {
        requirePositiveCny(amount, "restored subsidy amount");
        Invariant.check(!amount.isGreaterThan(pendingRestoration), ErrorCode.CONFLICT,
                "补贴恢复金额超过待拨恢复余额");
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, settingsRevision, allocated, reserved,
                redeemed, disbursed, pendingRestoration.subtract(amount), Math.addExact(version, 1));
    }

    public record BuyerUsage(long tenantId, String campaignKey, PublicId buyerId, Money reserved, Money redeemed,
                             Money disbursed, long version) {
        public BuyerUsage(long tenantId, String campaignKey, PublicId buyerId, Money reserved, Money redeemed,
                long version) {
            this(tenantId, campaignKey, buyerId, reserved, redeemed, Money.ZERO_CNY, version);
        }

        public BuyerUsage {
            if (tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
            Objects.requireNonNull(campaignKey, "campaignKey");
            Objects.requireNonNull(buyerId, "buyerId");
            if (!campaignKey.matches("[a-z][a-z0-9-]{0,31}")) {
                throw ErrorCode.VALIDATION_FAILED.of("专题编码无效");
            }
            if (version < 0) throw new IllegalArgumentException("version must be nonnegative");
            requireNonnegativeCny(reserved, "buyer reserved");
            requireNonnegativeCny(redeemed, "buyer redeemed");
            requireNonnegativeCny(disbursed, "buyer disbursed");
        }

        public Money used() {
            return reserved.add(redeemed).add(disbursed);
        }

        public BuyerUsage reserve(Money amount, Money cap) {
            requirePositiveCny(amount, "buyer reserve amount");
            requirePositiveCny(cap, "per-buyer cap");
            Invariant.check(!used().add(amount).isGreaterThan(cap), ErrorCode.CONFLICT,
                    "专题单人补贴上限不足");
            return new BuyerUsage(tenantId, campaignKey, buyerId, reserved.add(amount), redeemed, disbursed,
                    Math.addExact(version, 1));
        }

        public BuyerUsage release(Money amount) {
            requirePositiveCny(amount, "buyer release amount");
            Invariant.check(!amount.isGreaterThan(reserved), ErrorCode.CONFLICT, "释放金额超过买家预占补贴");
            return new BuyerUsage(tenantId, campaignKey, buyerId, reserved.subtract(amount), redeemed, disbursed,
                    Math.addExact(version, 1));
        }

        public BuyerUsage redeem(Money amount) {
            requirePositiveCny(amount, "buyer redeem amount");
            Invariant.check(!amount.isGreaterThan(reserved), ErrorCode.CONFLICT, "核销金额超过买家预占补贴");
            return new BuyerUsage(tenantId, campaignKey, buyerId, reserved.subtract(amount), redeemed.add(amount),
                    disbursed, Math.addExact(version, 1));
        }

        public BuyerUsage settle(Money amount) {
            requirePositiveCny(amount, "buyer settled subsidy amount");
            Invariant.check(!amount.isGreaterThan(redeemed), ErrorCode.CONFLICT, "结算金额超过买家已核销补贴");
            return new BuyerUsage(tenantId, campaignKey, buyerId, reserved, redeemed.subtract(amount),
                    disbursed.add(amount), Math.addExact(version, 1));
        }

        public BuyerUsage reversePreSettlementRefund(Money amount) {
            requirePositiveCny(amount, "buyer pre-settlement refund reversal amount");
            Invariant.check(!amount.isGreaterThan(redeemed), ErrorCode.CONFLICT, "退款冲回超过买家已核销补贴");
            return new BuyerUsage(tenantId, campaignKey, buyerId, reserved, redeemed.subtract(amount), disbursed,
                    Math.addExact(version, 1));
        }

        public BuyerUsage reverseRefund(Money amount) {
            return reversePreSettlementRefund(amount);
        }

        public BuyerUsage reversePostSettlementRefund(Money amount) {
            requirePositiveCny(amount, "buyer post-settlement refund reversal amount");
            Invariant.check(!amount.isGreaterThan(disbursed), ErrorCode.CONFLICT, "退款冲回超过买家已拨付补贴");
            return new BuyerUsage(tenantId, campaignKey, buyerId, reserved, redeemed, disbursed.subtract(amount),
                    Math.addExact(version, 1));
        }

        public BuyerUsage restorePostSettlementRefund(Money amount) {
            return reversePostSettlementRefund(amount);
        }
    }

    public enum ReservationState { RESERVED, REDEEMED, SETTLED, RESTORATION_PENDING, RELEASED, REVERSED }

    public enum EntryType { ALLOCATE, RETURN_ALLOCATION, CONFIGURE, RESERVE, RELEASE, REDEEM, SETTLE,
        REFUND_PRE_SETTLEMENT, REFUND_POST_SETTLEMENT, RESTORE_PENDING, REFUND_REVERSAL }

    /** Append-only monetary and reservation history, including resulting projection checkpoints. */
    public record LedgerEntry(PublicId entryId, long tenantId, String campaignKey, PublicId reservationId,
            PublicId orderId, PublicId buyerId, EntryType type, Money amount, String businessEventKey,
            String requestFingerprint, long settingsRevision, Money allocatedAfter, Money reservedAfter,
            Money redeemedAfter, Money disbursedAfter, Money pendingRestorationAfter, Money buyerReservedAfter,
            Money buyerRedeemedAfter, Money buyerDisbursedAfter, Instant occurredAt) {
        public LedgerEntry {
            Objects.requireNonNull(entryId, "entryId");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(businessEventKey, "businessEventKey");
            Objects.requireNonNull(requestFingerprint, "requestFingerprint");
            Objects.requireNonNull(occurredAt, "occurredAt");
            if (tenantId <= 0 || settingsRevision < 0 || businessEventKey.isBlank()
                    || businessEventKey.length() > 192) {
                throw new IllegalArgumentException("invalid subsidy ledger entry identity");
            }
            requireNonnegativeCny(allocatedAfter, "allocatedAfter");
            requireNonnegativeCny(reservedAfter, "reservedAfter");
            requireNonnegativeCny(redeemedAfter, "redeemedAfter");
            requireNonnegativeCny(disbursedAfter, "disbursedAfter");
            requireNonnegativeCny(pendingRestorationAfter, "pendingRestorationAfter");
            Invariant.check(!reservedAfter.add(redeemedAfter).add(disbursedAfter).add(pendingRestorationAfter)
                    .isGreaterThan(allocatedAfter),
                    ErrorCode.INTERNAL_ERROR, "专题补贴分录检查点不守恒");
            if (buyerReservedAfter != null) requireNonnegativeCny(buyerReservedAfter, "buyerReservedAfter");
            if (buyerRedeemedAfter != null) requireNonnegativeCny(buyerRedeemedAfter, "buyerRedeemedAfter");
            if (buyerDisbursedAfter != null) requireNonnegativeCny(buyerDisbursedAfter, "buyerDisbursedAfter");
            if (amount != null) requireNonnegativeCny(amount, "entry amount");
        }
    }

    /** Mutable state is represented as a new immutable snapshot; the repository appends every transition. */
    public record Reservation(PublicId id, long tenantId, String campaignKey, PublicId orderId, PublicId buyerId,
            long settingsRevision, Money amount, Money reversedAmount, Money pendingRestoration,
            ReservationState state, long version) {
        public Reservation(PublicId id, long tenantId, String campaignKey, PublicId orderId, PublicId buyerId,
                long settingsRevision, Money amount, Money reversedAmount, ReservationState state, long version) {
            this(id, tenantId, campaignKey, orderId, buyerId, settingsRevision, amount, reversedAmount,
                    Money.ZERO_CNY, state, version);
        }

        public Reservation {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(orderId, "orderId");
            Objects.requireNonNull(buyerId, "buyerId");
            Objects.requireNonNull(state, "state");
            if (tenantId <= 0 || settingsRevision < 0 || version < 0) {
                throw new IllegalArgumentException("reservation identifiers and versions must be valid");
            }
            requirePositiveCny(amount, "reservation amount");
            requireNonnegativeCny(reversedAmount, "reservation reversed amount");
            requireNonnegativeCny(pendingRestoration, "reservation pending restoration");
            Invariant.check(!reversedAmount.isGreaterThan(amount), ErrorCode.INTERNAL_ERROR,
                    "补贴退款冲回累计值超过原预占");
            Invariant.check(!pendingRestoration.isGreaterThan(reversedAmount), ErrorCode.INTERNAL_ERROR,
                    "待恢复补贴超过累计退款冲回金额");
        }

        public Reservation redeem() {
            Invariant.check(state == ReservationState.RESERVED, ErrorCode.CONFLICT, "只有预占中的补贴可以核销");
            return with(ReservationState.REDEEMED, reversedAmount);
        }

        public Reservation settle() {
            Invariant.check(state == ReservationState.REDEEMED, ErrorCode.CONFLICT, "只有已核销补贴可以结算");
            return with(ReservationState.SETTLED, reversedAmount, pendingRestoration);
        }

        public Reservation release() {
            Invariant.check(state == ReservationState.RESERVED, ErrorCode.CONFLICT, "只有预占中的补贴可以释放");
            return with(ReservationState.RELEASED, reversedAmount);
        }

        public Reservation reverseRefund(Money cumulativeRefundReversal) {
            requirePositiveCny(cumulativeRefundReversal, "cumulative refund reversal");
            Invariant.check(state == ReservationState.REDEEMED || state == ReservationState.SETTLED
                    || state == ReservationState.RESTORATION_PENDING, ErrorCode.CONFLICT,
                    "只有已核销或已结算补贴可以冲回退款");
            Invariant.check(cumulativeRefundReversal.isGreaterThan(reversedAmount), ErrorCode.CONFLICT,
                    "累计退款冲回金额必须增加");
            Invariant.check(!cumulativeRefundReversal.isGreaterThan(amount), ErrorCode.CONFLICT,
                    "退款冲回补贴超过原订单优惠");
            boolean settled = state == ReservationState.SETTLED || state == ReservationState.RESTORATION_PENDING;
            ReservationState next = settled ? ReservationState.RESTORATION_PENDING
                    : cumulativeRefundReversal.equals(amount) ? ReservationState.REVERSED : ReservationState.REDEEMED;
            Money pending = settled ? pendingRestoration.add(cumulativeRefundReversal.subtract(reversedAmount))
                    : pendingRestoration;
            return with(next, cumulativeRefundReversal, pending);
        }

        public Reservation restorePending(Money amount) {
            requirePositiveCny(amount, "reservation restoration amount");
            Invariant.check(!amount.isGreaterThan(pendingRestoration), ErrorCode.CONFLICT,
                    "补贴恢复金额超过该订单待恢复余额");
            Money remaining = pendingRestoration.subtract(amount);
            ReservationState next = remaining.isPositive() ? ReservationState.RESTORATION_PENDING
                    : reversedAmount.equals(this.amount) ? ReservationState.REVERSED : ReservationState.SETTLED;
            return with(next, reversedAmount, remaining);
        }

        public Money refundReversalDelta(Money cumulativeRefundReversal) {
            Invariant.check(cumulativeRefundReversal.isGreaterThan(reversedAmount), ErrorCode.CONFLICT,
                    "累计退款冲回金额必须增加");
            return cumulativeRefundReversal.subtract(reversedAmount);
        }

        private Reservation with(ReservationState next, Money nextReversedAmount) {
            return with(next, nextReversedAmount, pendingRestoration);
        }

        private Reservation with(ReservationState next, Money nextReversedAmount, Money nextPendingRestoration) {
            return new Reservation(id, tenantId, campaignKey, orderId, buyerId, settingsRevision, amount,
                    nextReversedAmount, nextPendingRestoration, next, Math.addExact(version, 1));
        }
    }

    private void requireVersion(long expectedVersion) {
        Invariant.check(version == expectedVersion, ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "专题补贴预算版本已变化");
    }

    private static void requirePositiveCny(Money amount, String name) {
        Objects.requireNonNull(amount, name);
        Invariant.check(Money.CNY.equals(amount.currency()) && amount.isPositive(), ErrorCode.VALIDATION_FAILED,
                name + "须为正 CNY 金额");
    }

    private static void requireNonnegativeCny(Money amount, String name) {
        Objects.requireNonNull(amount, name);
        Invariant.check(Money.CNY.equals(amount.currency()) && !amount.isNegative(), ErrorCode.VALIDATION_FAILED,
                name + "须为非负 CNY 金额");
    }
}
