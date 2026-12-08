package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandPriceDropSubscriptionRepository;
import com.feige.v2.commerce.port.SecondhandPriceDropSubscriptionRepository.Subscription;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.access.SchoolActionDenied;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** School-scoped, one-shot listing price alert subscriptions. */
public final class SecondhandPriceDropSubscriptionService {
    private static final Duration LIFETIME = Duration.ofDays(30);
    private static final Duration RECHECK = Duration.ofSeconds(30);
    private static final SecondhandGlobalSettings.OperationalSettings DEFAULTS =
            SecondhandGlobalSettings.OperationalSettings.defaults();

    private final SecondhandPriceDropSubscriptionRepository subscriptions;
    private final SecondhandListingRepository listings;
    private final SecondhandGlobalSettingRepository settings;
    private final NotificationPort notifications;
    private final IdempotentCommandRepository commands;
    private final ActionDecisionPort actions;
    private final TimeProvider time;
    private final UnitOfWork transactions;
    private final BooleanSupplier enabled;

    public SecondhandPriceDropSubscriptionService(SecondhandPriceDropSubscriptionRepository subscriptions,
            SecondhandListingRepository listings, SecondhandGlobalSettingRepository settings,
            NotificationPort notifications, IdempotentCommandRepository commands, ActionDecisionPort actions, TimeProvider time,
            UnitOfWork transactions, BooleanSupplier enabled) {
        this.subscriptions = Objects.requireNonNull(subscriptions);
        this.listings = Objects.requireNonNull(listings);
        this.settings = Objects.requireNonNull(settings);
        this.notifications = Objects.requireNonNull(notifications);
        this.commands = Objects.requireNonNull(commands);
        this.actions = Objects.requireNonNull(actions);
        this.time = Objects.requireNonNull(time);
        this.transactions = Objects.requireNonNull(transactions);
        this.enabled = Objects.requireNonNull(enabled);
    }

    public record State(boolean subscribed, boolean canSubscribe, long currentPriceMinor, Instant expiresAt) { }

    public State state(ActiveTenant actor, PublicId listingId) {
        var listing = listings.findByIdInTenant(listingId, actor.tenantId()).orElse(null);
        requireVisible(actor, listing);
        var current = subscriptions.find(actor.tenantId(), listingId, actor.actorId())
                .filter(row -> row.expiresAt().isAfter(time.now())).orElse(null);
        return new State(current != null, canSubscribe(actor, listing), listing.price().minor(),
                current == null ? null : current.expiresAt());
    }

    public State set(ActiveTenant actor, PublicId listingId, boolean subscribed,
                     com.feige.v2.contracts.idempotency.IdempotencyKey commandKey) {
        Objects.requireNonNull(commandKey);
        String scope = commandKey.scopedTo(actor.actorId(), "secondhand.price-drop-subscription");
        String fingerprint = fingerprint(actor.tenantId(), listingId, subscribed);
        return transactions.inTransaction(() -> {
            var listing = listings.findByIdInTenantForUpdate(listingId, actor.tenantId()).orElse(null);
            requireVisible(actor, listing);
            if (!commands.tryClaim(new IdempotentCommandRepository.Claim(scope, actor.actorId(), actor.tenantId(),
                    "SECONDHAND_PRICE_DROP_SUBSCRIPTION", listingId, time.now(), null, fingerprint))) {
                var original = commands.lookup(scope).orElseThrow(() -> ErrorCode.CONFLICT.of("订阅变更正在处理"));
                if (!fingerprint.equals(original.requestFingerprint())) {
                    throw ErrorCode.CONFLICT.of("幂等键已用于不同的降价订阅请求");
                }
                if (!original.completed()) throw ErrorCode.CONFLICT.of("订阅变更正在处理");
                var replay = subscriptions.find(actor.tenantId(), listingId, actor.actorId())
                        .filter(row -> row.expiresAt().isAfter(time.now())).orElse(null);
                return new State(replay != null, canSubscribe(actor, listing), listing.price().minor(),
                        replay == null ? null : replay.expiresAt());
            }
            var current = subscriptions.find(actor.tenantId(), listingId, actor.actorId()).orElse(null);
            Instant now = time.now();
            if (subscribed) {
                if (!canSubscribe(actor, listing)) throw ErrorCode.CONFLICT.of("当前商品无法订阅降价提醒");
                if (current == null || !current.expiresAt().isAfter(now)) {
                    if (current != null) subscriptions.delete(current);
                    current = new Subscription(PublicId.random(), actor.tenantId(), listingId, actor.actorId(),
                            listing.price().minor(), now.plus(LIFETIME), now);
                    subscriptions.insert(current);
                }
            } else if (current != null) {
                subscriptions.delete(current);
                current = null;
            }
            commands.complete(scope, listingId, time.now());
            return new State(current != null, canSubscribe(actor, listing), listing.price().minor(),
                    current == null ? null : current.expiresAt());
        });
    }

    public List<Subscription> due(int limit) {
        return subscriptions.due(time.now(), limit);
    }

    public void retryLater(Subscription candidate) {
        subscriptions.defer(candidate, time.now().plus(RECHECK));
    }

    public void dispatch(Subscription candidate, java.util.function.BiFunction<PublicId, Long, ActiveTenant> memberLookup) {
        transactions.inTransaction(() -> {
            var listing = listings.findByIdInTenantForUpdate(candidate.listingId(), candidate.tenantId()).orElse(null);
            var current = subscriptions.find(candidate.tenantId(), candidate.listingId(), candidate.subscriberId())
                    .filter(row -> row.id().equals(candidate.id())).orElse(null);
            Instant now = time.now();
            if (current == null || current.nextCheckAt().isAfter(now)) return null;
            if (!current.expiresAt().isAfter(now) || permanentlyUnavailable(listing)) {
                subscriptions.delete(current);
                return null;
            }
            if (!settings(candidate.tenantId()).priceDropNoticeEnabled()) {
                subscriptions.defer(current, nextAt(current, now));
                return null;
            }
            if (!publiclyVisible(listing) || listing.state() != SecondhandListing.State.ON_SALE) {
                subscriptions.defer(current, nextAt(current, now));
                return null;
            }
            if (listing.price().minor() < current.subscribedPriceMinor()
                    && eligibleAtDelivery(current, listing, memberLookup)) {
                var params = java.util.Map.of("title", listing.title(),
                        "priceLabel", "¥" + java.math.BigDecimal.valueOf(listing.price().minor(), 2).stripTrailingZeros().toPlainString());
                notifications.notify(NotificationPort.Notice.listing(candidate.tenantId(), candidate.subscriberId(),
                        SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED, listing.listingId(), params, now)
                        .withDedupeDiscriminator(current.id().value()));
                subscriptions.delete(current);
            } else {
                subscriptions.defer(current, nextAt(current, now));
            }
            return null;
        });
    }

    private boolean canSubscribe(ActiveTenant actor, SecondhandListing listing) {
        if (!enabled.getAsBoolean() || !settings(actor.tenantId()).priceDropNoticeEnabled()
                || !publiclyVisible(listing) || listing.state() != SecondhandListing.State.ON_SALE
                || listing.price().minor() <= 0 || listing.sellerId().equals(actor.actorId())) return false;
        try {
            actions.require(actor, listing.listingId(), listing.sellerId(), BusinessAction.SECONDHAND_LISTING_DETAIL,
                    BusinessAction.SECONDHAND_LISTING_WANT);
            return true;
        } catch (SchoolActionDenied denied) {
            return false;
        }
    }

    private void requireVisible(ActiveTenant actor, SecondhandListing listing) {
        if (!publiclyVisible(listing)) throw ErrorCode.RESOURCE_NOT_FOUND.of("商品不存在或不可浏览");
        actions.require(actor, listing.listingId(), listing.sellerId(), BusinessAction.SECONDHAND_LISTING_DETAIL);
    }

    private boolean eligibleAtDelivery(Subscription subscription, SecondhandListing listing,
            java.util.function.BiFunction<PublicId, Long, ActiveTenant> memberLookup) {
        try {
            var member = memberLookup.apply(subscription.subscriberId(), subscription.tenantId());
            return member.tenantId() == subscription.tenantId() && member.actorId().equals(subscription.subscriberId())
                    && canSubscribe(member, listing);
        } catch (com.feige.v2.kernel.error.V2Exception denied) {
            return switch (denied.errorCode()) {
                case ACCOUNT_DISABLED, TENANT_SWITCH_NOT_ALLOWED, ACCESS_DENIED, RESOURCE_NOT_FOUND -> false;
                default -> throw denied;
            };
        }
    }

    private SecondhandGlobalSettings.OperationalSettings settings(long tenantId) {
        return settings.find(tenantId).map(row -> row.settings().operational()).orElse(DEFAULTS);
    }

    private boolean publiclyVisible(SecondhandListing listing) {
        return listing != null && listing.state().publiclyVisible() && !listing.anonymous()
                && listing.takedownAt() == null;
    }

    private boolean permanentlyUnavailable(SecondhandListing listing) {
        return listing == null || listing.anonymous() || listing.state() == SecondhandListing.State.SOLD
                || listing.state() == SecondhandListing.State.REMOVED || listing.takedownAt() != null;
    }

    private Instant nextAt(Subscription subscription, Instant now) {
        Instant retry = now.plus(RECHECK);
        return retry.isBefore(subscription.expiresAt()) ? retry : subscription.expiresAt();
    }

    private String fingerprint(long tenant, PublicId listingId, boolean subscribed) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256").digest(
                    (tenant + ":" + listingId.value() + ":" + subscribed)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
