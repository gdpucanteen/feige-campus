package com.feige.v2.commerce.application;

import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.BuyerUsage;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.EntryType;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.LedgerEntry;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.Reservation;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyBudget.ReservationState;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.BudgetSummary;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.QuoteBudget;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.RestorationJob;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** Coordinates campaign budget projections, idempotent reservation facts, and internal funding entries. */
public final class SecondhandCampaignSubsidyService {
    private static final String CONFIGURE_ACTION = "secondhand.campaign.subsidy.configure";

    private final SecondhandCampaignSubsidyRepository repository;
    private final SecondhandCampaignSubsidyAccountingPort accounting;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public SecondhandCampaignSubsidyService(SecondhandCampaignSubsidyRepository repository,
            SecondhandCampaignSubsidyAccountingPort accounting, UnitOfWork unitOfWork, TimeProvider time) {
        this.repository = Objects.requireNonNull(repository);
        this.accounting = Objects.requireNonNull(accounting);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
        this.time = Objects.requireNonNull(time);
    }

    /**
     * Allocates a per-campaign limit from confirmed platform revenue. A decrease returns only funds that are
     * neither reserved nor redeemed. This operation shares the caller's settings transaction.
     */
    public BudgetSummary configure(long tenantId, String campaignKey, long settingsRevision, long expectedVersion,
            Money targetAllocated, String businessEventKey) {
        validateKey(tenantId, campaignKey, businessEventKey);
        Objects.requireNonNull(targetAllocated, "targetAllocated");
        if (!Money.CNY.equals(targetAllocated.currency()) || targetAllocated.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴预算须为非负 CNY 金额");
        }
        String fingerprint = RequestFingerprint.of(CONFIGURE_ACTION, tenantId, campaignKey, settingsRevision,
                expectedVersion, targetAllocated);
        return unitOfWork.inTransaction(() -> {
            var current = repository.findBudgetForUpdate(tenantId, campaignKey);
            var duplicate = repository.findEntryByBusinessEvent(tenantId, businessEventKey);
            if (duplicate.isPresent()) {
                requireSameRequest(duplicate.get(), fingerprint);
                return summary(tenantId, campaignKey);
            }

            SecondhandCampaignSubsidyBudget prior = current.orElseGet(() -> emptyBudget(tenantId, campaignKey));
            if (prior.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题补贴预算版本已变化");
            }
            SecondhandCampaignSubsidyBudget next = prior.configure(targetAllocated, settingsRevision, expectedVersion);
            Money difference = targetAllocated.minor() >= prior.allocated().minor()
                    ? targetAllocated.subtract(prior.allocated()) : prior.allocated().subtract(targetAllocated);
            EntryType entryType = targetAllocated.minor() > prior.allocated().minor()
                    ? EntryType.ALLOCATE
                    : targetAllocated.minor() < prior.allocated().minor() ? EntryType.RETURN_ALLOCATION
                    : EntryType.CONFIGURE;
            if (difference.isPositive()) {
                if (entryType == EntryType.ALLOCATE) {
                    accounting.allocate(tenantId, campaignKey, businessEventKey, difference);
                } else {
                    accounting.returnUncommitted(tenantId, campaignKey, businessEventKey, difference);
                }
            }
            Instant now = time.now();
            boolean saved = current.isEmpty()
                    ? repository.insertBudget(next, now)
                    : repository.saveBudget(next, expectedVersion, now);
            if (!saved) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题补贴预算版本已变化");
            repository.appendEntry(entry(next, null, null, null, entryType, difference,
                    businessEventKey, fingerprint, null, now));
            return summary(tenantId, campaignKey);
        });
    }

    /** Synchronizes budget from the exact settings revision while preserving a settings-write transaction. */
    public BudgetSummary configureForSettings(long tenantId, String campaignKey, long settingsRevision,
            Money targetAllocated, String businessEventKey) {
        validateKey(tenantId, campaignKey, businessEventKey);
        Objects.requireNonNull(targetAllocated, "targetAllocated");
        if (settingsRevision < 1 || !Money.CNY.equals(targetAllocated.currency()) || targetAllocated.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("专题预算设置范围无效");
        }
        String fingerprint = RequestFingerprint.of("secondhand.campaign.subsidy.settings-sync", tenantId,
                campaignKey, settingsRevision, targetAllocated);
        return unitOfWork.inTransaction(() -> {
            var current = repository.findBudgetForUpdate(tenantId, campaignKey);
            var duplicate = repository.findEntryByBusinessEvent(tenantId, businessEventKey);
            if (duplicate.isPresent()) {
                requireSameRequest(duplicate.get(), fingerprint);
                return summary(tenantId, campaignKey);
            }
            SecondhandCampaignSubsidyBudget prior = current.orElseGet(() -> emptyBudget(tenantId, campaignKey));
            if (settingsRevision < prior.settingsRevision()) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题预算设置版本不能回退");
            }
            if (settingsRevision == prior.settingsRevision()) {
                Invariant.check(prior.allocated().equals(targetAllocated), ErrorCode.CONFLICT,
                        "同一专题设置版本的预算目标不一致");
                return repository.summary(tenantId, campaignKey)
                        .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("专题补贴预算投影不存在"));
            }
            SecondhandCampaignSubsidyBudget next = prior.configure(targetAllocated, settingsRevision, prior.version());
            Money difference = targetAllocated.minor() >= prior.allocated().minor()
                    ? targetAllocated.subtract(prior.allocated()) : prior.allocated().subtract(targetAllocated);
            EntryType entryType = targetAllocated.minor() > prior.allocated().minor() ? EntryType.ALLOCATE
                    : targetAllocated.minor() < prior.allocated().minor() ? EntryType.RETURN_ALLOCATION : EntryType.CONFIGURE;
            if (difference.isPositive()) {
                if (entryType == EntryType.ALLOCATE) accounting.allocate(tenantId, campaignKey, businessEventKey, difference);
                else accounting.returnUncommitted(tenantId, campaignKey, businessEventKey, difference);
            }
            Instant now = time.now();
            boolean saved = current.isEmpty() ? repository.insertBudget(next, now)
                    : repository.saveBudget(next, prior.version(), now);
            if (!saved) throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题预算并发变化");
            repository.appendEntry(entry(next, null, null, null, entryType, difference, businessEventKey,
                    fingerprint, null, now));
            return summary(tenantId, campaignKey);
        });
    }

    /** Read-only point-in-time inputs for checkout quote calculation. */
    public QuoteBudget quoteBudget(long tenantId, String campaignKey, PublicId buyerId) {
        if (tenantId <= 0 || campaignKey == null || !campaignKey.matches("[a-z][a-z0-9-]{0,31}")
                || buyerId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴报价范围无效");
        }
        return repository.quoteBudget(tenantId, campaignKey, buyerId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预算不存在"));
    }

    public BudgetSummary budgetSummary(long tenantId, String campaignKey) {
        validateKey(tenantId, campaignKey, "summary:" + campaignKey);
        return repository.summary(tenantId, campaignKey)
                .orElseGet(() -> new BudgetSummary(tenantId, campaignKey, 0, Money.ZERO_CNY,
                        Money.ZERO_CNY, Money.ZERO_CNY, Money.ZERO_CNY, Money.ZERO_CNY, 0));
    }

    public Money confirmedPlatformRevenueAvailable(long tenantId) {
        if (tenantId <= 0) throw ErrorCode.VALIDATION_FAILED.of("平台收入余额租户无效");
        return accounting.confirmedPlatformRevenueAvailable(tenantId);
    }

    /** Draft projection for one new buyer. Existing encumbrances are kept when replacing the campaign budget. */
    public record DraftBudgetPreview(Money discount, Money confirmedRevenueAvailable, Money confirmedRevenueShortfall,
            Money remainingBudget, Money orderBudgetShortfall, Money committedBudgetShortfall) { }

    public DraftBudgetPreview previewDraft(long tenantId, String campaignKey,
            com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy subsidy, Money itemAmount,
            Money sellerNet) {
        var existing = budgetSummary(tenantId, campaignKey);
        Money confirmedRevenue = confirmedPlatformRevenueAvailable(tenantId);
        Money committed = existing.allocated().subtract(existing.available());
        Money target = Money.ofCnyMinor(subsidy.totalBudgetMinor());
        Money discount = com.feige.v2.commerce.domain.policy.SecondhandCampaignSubsidyQuote.candidateDiscount(
                subsidy, itemAmount, sellerNet, Money.ZERO_CNY);
        Money increase = positiveDifference(target, existing.allocated());
        Money available = positiveDifference(target, committed);
        Money availableRevenue = confirmedRevenue.isPositive() ? confirmedRevenue : Money.ZERO_CNY;
        return new DraftBudgetPreview(discount, confirmedRevenue, positiveDifference(increase, availableRevenue),
                positiveDifference(available, discount), positiveDifference(discount, available),
                positiveDifference(committed, target));
    }

    private static Money positiveDifference(Money first, Money second) {
        return first.isGreaterThan(second) ? first.subtract(second) : Money.ZERO_CNY;
    }

    /** Called inside the same transaction that creates the order after validating its signed checkout quote. */
    public Reservation reserve(long tenantId, String campaignKey, long settingsRevision, PublicId orderId,
            PublicId buyerId, Money amount, Money perBuyerCap, String businessEventKey) {
        validateIdentity(tenantId, campaignKey, orderId, buyerId, businessEventKey);
        requirePositiveCny(amount, "专题优惠额");
        requirePositiveCny(perBuyerCap, "专题单人补贴上限");
        String fingerprint = RequestFingerprint.of("secondhand.subsidy.reserve", tenantId, campaignKey,
                settingsRevision, orderId, buyerId, amount, perBuyerCap);
        return unitOfWork.inTransaction(() -> {
            SecondhandCampaignSubsidyBudget budget = lockBudget(tenantId, campaignKey);
            Instant now = time.now();
            BuyerUsage usage = repository.findBuyerUsageForUpdate(tenantId, campaignKey, buyerId, now);
            Reservation existing = repository.findReservationByOrderForUpdate(tenantId, orderId).orElse(null);
            var duplicate = repository.findEntryByBusinessEvent(tenantId, businessEventKey);
            if (duplicate.isPresent()) {
                requireSameRequest(duplicate.get(), fingerprint);
                if (existing == null) throw ErrorCode.INTERNAL_ERROR.of("补贴预占重放缺少订单预占事实");
                return existing;
            }
            if (existing != null) {
                if (existing.campaignKey().equals(campaignKey) && existing.buyerId().equals(buyerId)
                        && existing.settingsRevision() == settingsRevision && existing.amount().equals(amount)) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("订单补贴预占已由不同业务事件键创建");
                }
                throw ErrorCode.CONFLICT.of("该订单已存在不同的专题补贴预占");
            }
            Invariant.check(budget.settingsRevision() == settingsRevision, ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "专题预算版本已变化，请重新获取报价");
            Invariant.check(!amount.isGreaterThan(budget.available()), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "专题补贴预算在报价后发生竞争，请刷新报价");
            Invariant.check(!usage.used().add(amount).isGreaterThan(perBuyerCap),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "专题单人补贴额度在报价后发生竞争，请刷新报价");
            SecondhandCampaignSubsidyBudget nextBudget = budget.reserve(amount, settingsRevision);
            BuyerUsage nextUsage = usage.reserve(amount, perBuyerCap);
            Reservation reservation = new Reservation(PublicId.random(), tenantId, campaignKey, orderId, buyerId,
                    settingsRevision, amount, Money.ZERO_CNY, ReservationState.RESERVED, 0);
            if (!repository.saveBudget(nextBudget, budget.version(), now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题预算并发变化，请重新获取报价");
            }
            if (!repository.saveBuyerUsage(nextUsage, usage.version(), now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("买家专题补贴额度并发变化，请重新获取报价");
            }
            repository.insertReservation(reservation, businessEventKey, fingerprint, now);
            repository.appendEntry(entry(nextBudget, nextUsage, reservation, orderId, EntryType.RESERVE, amount,
                    businessEventKey, fingerprint, buyerId, now));
            return reservation;
        });
    }

    /** Releases an unpaid order reservation. Calling again with the same event key replays the original result. */
    public Reservation release(long tenantId, PublicId reservationId, String businessEventKey) {
        return transition(tenantId, reservationId, EntryType.RELEASE, null, businessEventKey);
    }

    /** Marks the reserved subsidy as consumed after an internally confirmed payment. */
    public Reservation redeem(long tenantId, PublicId reservationId, String businessEventKey) {
        return transition(tenantId, reservationId, EntryType.REDEEM, null, businessEventKey);
    }

    /** Moves a fully redeemed reservation to the seller-disbursed projection. */
    public Reservation settle(long tenantId, PublicId reservationId, String businessEventKey) {
        return transition(tenantId, reservationId, EntryType.SETTLE, null, businessEventKey);
    }

    /** Read-only order lookup used by settlement receipt processing. */
    public java.util.Optional<SecondhandCampaignSubsidyRepository.OrderSummary> orderSummary(long tenantId,
            PublicId orderId) {
        return repository.orderSummary(tenantId, orderId);
    }

    public Reservation reservationForOrder(long tenantId, PublicId orderId) {
        if (tenantId <= 0 || orderId == null) throw ErrorCode.VALIDATION_FAILED.of("专题补贴订单范围无效");
        return repository.findReservationByOrder(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("订单没有专题补贴预占"));
    }

    /** Disburses the exact still-effective subsidy into the seller wallet in the same ledger transaction. */
    public Reservation disburseToSeller(long tenantId, PublicId reservationId, PublicId sellerWalletId,
            Money amount, String businessEventKey) {
        if (tenantId <= 0 || reservationId == null || sellerWalletId == null || amount == null
                || businessEventKey == null || businessEventKey.isBlank() || businessEventKey.length() > 192) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴卖家拨付范围无效");
        }
        if (!Money.CNY.equals(amount.currency()) || amount.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("卖家补贴拨付金额须为非负 CNY");
        }
        String fingerprint = RequestFingerprint.of("secondhand.subsidy.seller-disburse", tenantId,
                reservationId, sellerWalletId, amount);
        return unitOfWork.inTransaction(() -> {
            Reservation unLocked = repository.findReservation(tenantId, reservationId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预占不存在"));
            SecondhandCampaignSubsidyBudget budget = lockBudget(tenantId, unLocked.campaignKey());
            Instant now = time.now();
            BuyerUsage usage = repository.findBuyerUsageForUpdate(tenantId, unLocked.campaignKey(),
                    unLocked.buyerId(), now);
            Reservation reservation = repository.findReservationForUpdate(tenantId, reservationId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预占不存在"));
            var duplicate = repository.findEntryByBusinessEvent(tenantId, businessEventKey);
            if (duplicate.isPresent()) {
                requireSameRequest(duplicate.get(), fingerprint);
                return reservation;
            }
            Money expected = reservation.amount().subtract(reservation.reversedAmount());
            if (expected.isZero() && amount.isZero()) return reservation;
            Invariant.check(amount.equals(expected), ErrorCode.CONFLICT,
                    "卖家补贴拨付金额必须等于原优惠减去已退款冲回");
            Invariant.check(reservation.state() == ReservationState.REDEEMED, ErrorCode.CONFLICT,
                    "只有已核销且未结算的订单补贴可以拨付");
            accounting.disburseToSeller(tenantId, reservation.campaignKey(), reservation.orderId(),
                    sellerWalletId, businessEventKey, amount);
            SecondhandCampaignSubsidyBudget nextBudget = budget.settle(amount);
            BuyerUsage nextUsage = usage.settle(amount);
            Reservation nextReservation = reservation.settle();
            if (!repository.saveBudget(nextBudget, budget.version(), now)
                    || !repository.saveBuyerUsage(nextUsage, usage.version(), now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题补贴预算并发变化，请重试");
            }
            if (!repository.updateReservation(nextReservation, reservation.version(), businessEventKey,
                    fingerprint, now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("订单补贴拨付状态并发变化，请重试");
            }
            repository.appendEntry(entry(nextBudget, nextUsage, nextReservation, reservation.orderId(),
                    EntryType.SETTLE, amount, businessEventKey, fingerprint, reservation.buyerId(), now));
            return nextReservation;
        });
    }

    /** Reverses a cumulative subsidy amount only after a successful refund receipt. */
    public Reservation reverseRefund(long tenantId, PublicId reservationId, Money cumulativeReversal,
            String businessEventKey) {
        Objects.requireNonNull(cumulativeReversal, "cumulativeReversal");
        requirePositiveCny(cumulativeReversal, "累计退款冲回补贴");
        return transition(tenantId, reservationId, EntryType.REFUND_PRE_SETTLEMENT, cumulativeReversal,
                businessEventKey);
    }

    private Reservation transition(long tenantId, PublicId reservationId, EntryType type, Money cumulativeReversal,
            String businessEventKey) {
        if (tenantId <= 0 || reservationId == null) throw ErrorCode.VALIDATION_FAILED.of("补贴预占范围无效");
        Objects.requireNonNull(businessEventKey, "businessEventKey");
        if (businessEventKey.isBlank() || businessEventKey.length() > 192) {
            throw ErrorCode.VALIDATION_FAILED.of("补贴业务事件键无效");
        }
        String fingerprint = RequestFingerprint.of("secondhand.subsidy." + type.name(), tenantId, reservationId,
                cumulativeReversal);
        return unitOfWork.inTransaction(() -> {
            EntryType appliedType = type;
            Reservation unLocked = repository.findReservation(tenantId, reservationId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预占不存在"));
            SecondhandCampaignSubsidyBudget budget = lockBudget(tenantId, unLocked.campaignKey());
            Instant now = time.now();
            BuyerUsage usage = repository.findBuyerUsageForUpdate(tenantId, unLocked.campaignKey(),
                    unLocked.buyerId(), now);
            Reservation reservation = repository.findReservationForUpdate(tenantId, reservationId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预占不存在"));
            var duplicate = repository.findEntryByBusinessEvent(tenantId, businessEventKey);
            if (duplicate.isPresent()) {
                requireSameRequest(duplicate.get(), fingerprint);
                return reservation;
            }

            Money delta;
            Reservation nextReservation;
            SecondhandCampaignSubsidyBudget nextBudget;
            BuyerUsage nextUsage;
            switch (type) {
                case RELEASE -> {
                    delta = reservation.amount();
                    nextReservation = reservation.release();
                    nextBudget = budget.release(delta);
                    nextUsage = usage.release(delta);
                }
                case REDEEM -> {
                    delta = reservation.amount();
                    nextReservation = reservation.redeem();
                    nextBudget = budget.redeem(delta);
                    nextUsage = usage.redeem(delta);
                }
                case SETTLE -> {
                    delta = reservation.amount().subtract(reservation.reversedAmount());
                    nextReservation = reservation.settle();
                    nextBudget = budget.settle(delta);
                    nextUsage = usage.settle(delta);
                }
                case REFUND_PRE_SETTLEMENT, REFUND_POST_SETTLEMENT -> {
                    nextReservation = reservation.reverseRefund(cumulativeReversal);
                    delta = reservation.refundReversalDelta(cumulativeReversal);
                    boolean postSettlement = reservation.state() == ReservationState.SETTLED
                            || reservation.state() == ReservationState.RESTORATION_PENDING;
                    if (postSettlement) {
                        nextBudget = budget.reversePostSettlementRefund(delta);
                        nextUsage = usage.reversePostSettlementRefund(delta);
                    } else {
                        nextBudget = budget.reversePreSettlementRefund(delta);
                        nextUsage = usage.reversePreSettlementRefund(delta);
                    }
                    appliedType = postSettlement ? EntryType.REFUND_POST_SETTLEMENT : EntryType.REFUND_PRE_SETTLEMENT;
                }
                case RESTORE_PENDING -> throw new IllegalStateException("restoration requires a durable job claim");
                default -> throw new IllegalArgumentException("unsupported reservation transition " + type);
            }
            if (!repository.saveBudget(nextBudget, budget.version(), now)
                    || !repository.saveBuyerUsage(nextUsage, usage.version(), now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题补贴预算并发变化，请重试");
            }
            if (!repository.updateReservation(nextReservation, reservation.version(), businessEventKey,
                    fingerprint, now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("订单补贴预占并发变化，请重试");
            }
            repository.appendEntry(entry(nextBudget, nextUsage, nextReservation, reservation.orderId(), appliedType, delta,
                    businessEventKey, fingerprint, reservation.buyerId(), now));
            if (appliedType == EntryType.REFUND_POST_SETTLEMENT) {
                repository.enqueueRestoration(tenantId, reservation.campaignKey(), reservation.id(), delta,
                        restorationEventKey(businessEventKey), now);
            }
            return nextReservation;
        });
    }

    /** Claims one durable restoration fact by applying the revenue transfer and all projections atomically. */
    public void processRestoration(RestorationJob job, Instant now) {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(now, "now");
        unitOfWork.inTransaction(() -> {
            Reservation unlocked = repository.findReservation(job.tenantId(), job.reservationId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预占不存在"));
            SecondhandCampaignSubsidyBudget budget = lockBudget(job.tenantId(), job.campaignKey());
            BuyerUsage usage = repository.findBuyerUsageForUpdate(job.tenantId(), job.campaignKey(),
                    unlocked.buyerId(), now);
            Reservation reservation = repository.findReservationForUpdate(job.tenantId(), job.reservationId())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预占不存在"));
            String eventKey = "restored:" + job.businessEventKey();
            String fingerprint = RequestFingerprint.of("secondhand.subsidy.restore", job.tenantId(),
                    job.campaignKey(), job.reservationId(), job.amount());
            var duplicate = repository.findEntryByBusinessEvent(job.tenantId(), eventKey);
            if (duplicate.isPresent()) {
                requireSameRequest(duplicate.get(), fingerprint);
                if (!repository.completeRestoration(job.id(), job.leaseOwner(), now)) {
                    throw ErrorCode.CONFLICT.of("专题补贴恢复任务租约已失效");
                }
                return null;
            }
            Invariant.check(!job.amount().isGreaterThan(reservation.pendingRestoration()), ErrorCode.CONFLICT,
                    "恢复金额超过该订单待恢复补贴");
            accounting.restoreFromPlatformRevenue(job.tenantId(), job.campaignKey(), eventKey, job.amount());
            SecondhandCampaignSubsidyBudget nextBudget = budget.restorePending(job.amount());
            Reservation nextReservation = reservation.restorePending(job.amount());
            if (!repository.saveBudget(nextBudget, budget.version(), now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("专题补贴预算并发变化，请重试");
            }
            if (!repository.updateReservation(nextReservation, reservation.version(), eventKey, fingerprint, now)) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("订单补贴恢复状态并发变化，请重试");
            }
            repository.appendEntry(entry(nextBudget, usage, nextReservation, reservation.orderId(),
                    EntryType.RESTORE_PENDING, job.amount(), eventKey, fingerprint, reservation.buyerId(), now));
            if (!repository.completeRestoration(job.id(), job.leaseOwner(), now)) {
                throw ErrorCode.CONFLICT.of("专题补贴恢复任务租约已失效");
            }
            return null;
        });
    }

    public void retryRestoration(RestorationJob job, Throwable failure, Instant now) {
        long delaySeconds = Math.min(3600, 5L << Math.min(job.attempts(), 9));
        String errorCode = failure == null ? "UNKNOWN" : failure.getClass().getSimpleName();
        if (!repository.retryRestoration(job.id(), job.leaseOwner(), now.plusSeconds(delaySeconds), errorCode, now)) {
            throw ErrorCode.CONFLICT.of("专题补贴恢复任务租约已失效");
        }
    }

    /** Claims due jobs with row locks, then processes each in its own atomic ledger/projection transaction. */
    public RestorationBatch drainRestorations(String workerId, int limit, Duration lease) {
        Instant claimedAt = time.now();
        List<RestorationJob> jobs = unitOfWork.inTransaction(() ->
                repository.claimDueRestorations(workerId, limit, lease, claimedAt));
        int completed = 0;
        int retried = 0;
        for (RestorationJob job : jobs) {
            try {
                processRestoration(job, time.now());
                completed++;
            } catch (RuntimeException failure) {
                retryRestoration(job, failure, time.now());
                retried++;
            }
        }
        return new RestorationBatch(jobs.size(), completed, retried);
    }

    public record RestorationBatch(int claimed, int completed, int retried) { }

    private SecondhandCampaignSubsidyBudget lockBudget(long tenantId, String campaignKey) {
        return repository.findBudgetForUpdate(tenantId, campaignKey)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题补贴预算不存在"));
    }

    private BudgetSummary summary(long tenantId, String campaignKey) {
        return repository.summary(tenantId, campaignKey)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("专题补贴预算保存后不可读取"));
    }

    private static void validateIdentity(long tenantId, String campaignKey, PublicId orderId,
            PublicId buyerId, String businessEventKey) {
        if (tenantId <= 0 || orderId == null || buyerId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴订单身份无效");
        }
        validateKey(tenantId, campaignKey, businessEventKey);
    }

    private static void validateKey(long tenantId, String campaignKey, String businessEventKey) {
        if (tenantId <= 0 || campaignKey == null || !campaignKey.matches("[a-z][a-z0-9-]{0,31}")) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴范围无效");
        }
        if (businessEventKey == null || businessEventKey.isBlank() || businessEventKey.length() > 192) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴业务事件键无效");
        }
    }

    private static void requirePositiveCny(Money amount, String field) {
        if (!Money.CNY.equals(amount.currency()) || !amount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "须为正 CNY 金额");
        }
    }

    private static void requireSameRequest(LedgerEntry entry, String expectedFingerprint) {
        if (!entry.requestFingerprint().equals(expectedFingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("补贴业务事件键被不同请求复用");
        }
    }

    private LedgerEntry entry(SecondhandCampaignSubsidyBudget budget, BuyerUsage usage, Reservation reservation,
            PublicId orderId, EntryType type, Money amount, String businessEventKey, String fingerprint,
            PublicId buyerId, Instant at) {
        return new LedgerEntry(PublicId.random(), budget.tenantId(), budget.campaignKey(),
                reservation == null ? null : reservation.id(), orderId, buyerId, type, amount, businessEventKey,
                fingerprint, budget.settingsRevision(), budget.allocated(), budget.reserved(), budget.redeemed(),
                budget.disbursed(), budget.pendingRestoration(), usage == null ? null : usage.reserved(),
                usage == null ? null : usage.redeemed(), usage == null ? null : usage.disbursed(), at);
    }

    private static SecondhandCampaignSubsidyBudget emptyBudget(long tenantId, String campaignKey) {
        return new SecondhandCampaignSubsidyBudget(tenantId, campaignKey, 0, Money.ZERO_CNY,
                Money.ZERO_CNY, Money.ZERO_CNY, 0);
    }

    private static String restorationEventKey(String refundEventKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(refundEventKey.getBytes(StandardCharsets.UTF_8));
            return "subsidy-restore:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JDK must provide SHA-256", ex);
        }
    }

}
