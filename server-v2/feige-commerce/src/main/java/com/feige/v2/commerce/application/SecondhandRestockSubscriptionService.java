package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.FreeGiftPolicy;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.OperationalSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.commerce.port.SecondhandRestockSubscriptionRepository;
import com.feige.v2.commerce.port.SecondhandRestockSubscriptionRepository.Subscription;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

public final class SecondhandRestockSubscriptionService {
    private static final String ACTION = "secondhand.restock-subscription";
    private static final Duration LIFETIME = Duration.ofDays(7);
    private static final Duration RECHECK = Duration.ofMinutes(1);
    private static final OperationalSettings DEFAULTS = OperationalSettings.defaults();

    private final SecondhandRestockSubscriptionRepository subscriptions;
    private final SecondhandListingRepository listings;
    private final ReservationRepository stock;
    private final SecondhandGlobalSettingRepository settings;
    private final NotificationPort notifications;
    private final IdempotentCommandRepository commands;
    private final ActionDecisionPort actions;
    private final TimeProvider time;
    private final UnitOfWork transactions;
    private final BooleanSupplier orderEnabled;
    private final SecondhandOfferRepository offers;

    public SecondhandRestockSubscriptionService(SecondhandRestockSubscriptionRepository subscriptions,
            SecondhandListingRepository listings, ReservationRepository stock, SecondhandGlobalSettingRepository settings,
            NotificationPort notifications, IdempotentCommandRepository commands, ActionDecisionPort actions,
            TimeProvider time, UnitOfWork transactions, SecondhandOfferRepository offers, BooleanSupplier orderEnabled) {
        this.subscriptions = subscriptions;
        this.listings = listings;
        this.stock = stock;
        this.settings = settings;
        this.notifications = notifications;
        this.commands = commands;
        this.actions = actions;
        this.time = time;
        this.transactions = transactions;
        this.orderEnabled = orderEnabled;
        this.offers = java.util.Objects.requireNonNull(offers);
    }

    public record State(boolean subscribed, boolean canSubscribe, Instant expiresAt, Instant exclusiveUntil) {
    }

    public State state(ActiveTenant actor, PublicId listingId) {
        requireMember(actor);
        var listing = listings.findByIdInTenant(listingId, actor.tenantId()).orElse(null);
        requireReadable(actor, listing);
        return view(actor, listing, time.now(), enabled(actor.tenantId()));
    }

    public State set(ActiveTenant actor, PublicId listingId, boolean subscribed, IdempotencyKey commandKey) {
        requireMember(actor);
        Invariant.requireNonNull(commandKey, ErrorCode.VALIDATION_FAILED, "订阅变更须携带幂等键");
        String scope = commandKey.scopedTo(actor.actorId(), ACTION);
        String fingerprint = RequestFingerprint.of(actor.tenantId(), listingId, subscribed);
        return transactions.inTransaction(() -> {
            long tenant = actor.tenantId();
            var listing = listings.findByIdInTenantForUpdate(listingId, tenant).orElse(null);
            Instant now = time.now();
            boolean enabled = policy(tenant, subscribed).restockNoticeEnabled();
            var current = subscriptions.find(tenant, listingId, actor.actorId()).orElse(null);
            if (commands.tryClaim(new IdempotentCommandRepository.Claim(scope, actor.actorId(), tenant, ACTION,
                    listingId, now, null, fingerprint))) {
                if (subscribed) {
                    requireReadable(actor, listing);
                    actions.require(actor, listingId, listing.sellerId(), BusinessAction.SECONDHAND_ORDER_PLACE);
                    Invariant.check(canSubscribe(actor, listing, enabled, exclusiveUntil(actor.actorId(), listing, now)), ErrorCode.CONFLICT,
                            "商品现在无法订阅恢复在售，请刷新查看状态");
                    if (current == null || !current.expiresAt().isAfter(now)) {
                        if (current != null) subscriptions.delete(current);
                        current = new Subscription(PublicId.random(), tenant, listingId, actor.actorId(),
                                now.plus(LIFETIME), now);
                        subscriptions.insert(current);
                    }
                } else if (current != null) {
                    subscriptions.delete(current);
                    current = null;
                }
                commands.complete(scope, listingId, now);
            } else {
                var original = commands.lookup(scope).orElseThrow(() -> ErrorCode.CONFLICT.of("订阅变更正在处理"));
                RequestFingerprint.requireSame(original, fingerprint);
                Invariant.check(original.completed(), ErrorCode.CONFLICT, "订阅变更正在处理");
            }
            // 撤回与重放只返回本人订阅事实。商品读权限失效后不回显库存等信息。
            return view(actor, listing, current, now, enabled);
        });
    }

    public List<Subscription> due(int limit) {
        return subscriptions.due(time.now(), limit);
    }

    public void retryLater(Subscription candidate) {
        Instant next = time.now().plus(RECHECK);
        subscriptions.defer(candidate, next);
    }

    public void dispatch(Subscription candidate, BiFunction<PublicId, Long, ActiveTenant> currentMember) {
        transactions.inTransaction(() -> {
            long tenant = candidate.tenantId();
            var listing = listings.findByIdInTenantForUpdate(candidate.listingId(), tenant).orElse(null);
            var present = subscriptions.find(tenant, candidate.listingId(), candidate.subscriberId()).orElse(null);
            Instant now = time.now();
            if (present == null || !present.id().equals(candidate.id()) || present.nextCheckAt().isAfter(now)) {
                return null;
            }
            if (!present.expiresAt().isAfter(now) || !publiclyReadable(listing)
                    || listing.state() == SecondhandListing.State.SOLD) {
                subscriptions.delete(present);
                return null;
            }
            var policy = policy(tenant, true);
            if (policy.restockNoticeEnabled() && orderEnabled.getAsBoolean() && listing.purchasable()
                    && stock.availableStock(listing.listingId(), tenant) > 0
                    && exclusiveUntil(present.subscriberId(), listing, now) == null
                    && giftAllowed(listing, policy.freeGiftPolicy()) && canNotify(present, listing, currentMember)) {
                notifications.notify(NotificationPort.Notice.listing(tenant, present.subscriberId(),
                        SecondhandNotificationKeys.STOCK_RESTORED, listing.listingId(), Map.of(), now)
                        .withDedupeDiscriminator(present.id().value()));
                subscriptions.delete(present);
            } else {
                Instant next = now.plus(RECHECK);
                subscriptions.defer(present, next.isBefore(present.expiresAt()) ? next : present.expiresAt());
            }
            return null;
        });
    }

    private State view(ActiveTenant actor, SecondhandListing listing, Instant now, boolean enabled) {
        return view(actor, listing, subscriptions.find(actor.tenantId(), listing.listingId(), actor.actorId()).orElse(null),
                now, enabled);
    }

    private State view(ActiveTenant actor, SecondhandListing listing, Subscription subscription, Instant now,
                       boolean enabled) {
        boolean permitted = publiclyReadable(listing) && permitted(actor, listing);
        Instant exclusiveUntil = permitted ? exclusiveUntil(actor.actorId(), listing, now) : null;
        boolean active = subscription != null && subscription.expiresAt().isAfter(now);
        return new State(active, permitted && canSubscribe(actor, listing, enabled, exclusiveUntil),
                active ? subscription.expiresAt() : null, exclusiveUntil);
    }

    private boolean enabled(long tenant) {
        return policy(tenant, false).restockNoticeEnabled();
    }

    private OperationalSettings policy(long tenant, boolean lock) {
        var configured = lock ? settings.findForShare(tenant) : settings.find(tenant);
        return configured.map(row -> row.settings().operational()).orElse(DEFAULTS);
    }

    private static boolean giftAllowed(SecondhandListing listing, FreeGiftPolicy policy) {
        return !listing.price().isZero() || policy.enabled()
                && (listing.category() == null || !policy.disabledCategories().contains(listing.category()));
    }

    private Instant exclusiveUntil(PublicId viewer, SecondhandListing listing, Instant now) {
        if (!listing.purchasable() || listing.sellerId().equals(viewer)
                || stock.availableStock(listing.listingId(), listing.tenantId()) != 1) return null;
        return offers.activeExclusive(listing.tenantId(), listing.listingId(), now)
                .filter(offer -> !offer.buyerId().equals(viewer)).map(offer -> offer.expiresAt()).orElse(null);
    }

    private boolean canSubscribe(ActiveTenant actor, SecondhandListing listing, boolean enabled, Instant exclusiveUntil) {
        return enabled && orderEnabled.getAsBoolean() && !listing.sellerId().equals(actor.actorId())
                && (exclusiveUntil != null || listing.state() == SecondhandListing.State.LOCKED
                    && stock.availableStock(listing.listingId(), actor.tenantId()) == 0);
    }

    private void requireReadable(ActiveTenant actor, SecondhandListing listing) {
        Invariant.check(publiclyReadable(listing), ErrorCode.RESOURCE_NOT_FOUND, "商品不可浏览");
        actions.require(actor, listing.listingId(), listing.sellerId(), BusinessAction.SECONDHAND_LISTING_DETAIL);
    }

    private boolean permitted(ActiveTenant actor, SecondhandListing listing) {
        try {
            actions.require(actor, listing.listingId(), listing.sellerId(), BusinessAction.SECONDHAND_LISTING_DETAIL,
                    BusinessAction.SECONDHAND_ORDER_PLACE);
            return true;
        } catch (com.feige.v2.contracts.access.SchoolActionDenied denied) {
            return false;
        }
    }

    private boolean canNotify(Subscription subscription, SecondhandListing listing,
            BiFunction<PublicId, Long, ActiveTenant> currentMember) {
        try {
            ActiveTenant member = currentMember.apply(subscription.subscriberId(), subscription.tenantId());
            return member.tenantId() == subscription.tenantId() && subscription.subscriberId().equals(member.actorId())
                    && !member.actorId().equals(listing.sellerId()) && permitted(member, listing);
        } catch (V2Exception denial) {
            return switch (denial.errorCode()) {
                case ACCOUNT_DISABLED, TENANT_SWITCH_NOT_ALLOWED, ACCESS_DENIED, RESOURCE_NOT_FOUND -> false;
                default -> throw denial;
            };
        }
    }

    private static boolean publiclyReadable(SecondhandListing listing) {
        return listing != null && listing.state().publiclyVisible() && !listing.anonymous() && listing.takedownAt() == null;
    }

    private static void requireMember(ActiveTenant actor) {
        Invariant.check(actor.actorId() != null, ErrorCode.TENANT_CONTEXT_MISSING, "订阅需要登录");
    }
}
