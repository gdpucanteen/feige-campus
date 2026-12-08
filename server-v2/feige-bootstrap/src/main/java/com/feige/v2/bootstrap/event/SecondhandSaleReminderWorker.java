package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.SaleReminder;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.SaleExpiryAction;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings.SaleReminderRule;
import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository.SaleReminderCursor;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Each reminder and its progress commit together with the seller's inbox notification. */
public final class SecondhandSaleReminderWorker {
    private static final Logger log = LoggerFactory.getLogger(SecondhandSaleReminderWorker.class);
    private static final int TENANTS_PER_SWEEP = 16;
    private static final int LISTINGS_PER_TENANT = 50;
    private static final int MAX_SAVED_CURSORS = 2048;

    private final SecondhandGlobalSettingRepository settings;
    private final SecondhandListingRepository listings;
    private final SecondhandOrderRepository orders;
    private final SecondhandOfferRepository offers;
    private final NotificationPort notifications;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final LinkedHashMap<Long, SaleReminderCursor> listingCursors = new LinkedHashMap<>(64, 0.75f, true);
    private long tenantCursor;

    public SecondhandSaleReminderWorker(SecondhandGlobalSettingRepository settings, SecondhandListingRepository listings,
                                        SecondhandOrderRepository orders, NotificationPort notifications,
                                        TimeProvider time, UnitOfWork unitOfWork, SecondhandOfferRepository offers) {
        this.settings = settings;
        this.listings = listings;
        this.orders = orders;
        this.offers = java.util.Objects.requireNonNull(offers);
        this.notifications = notifications;
        this.time = time;
        this.unitOfWork = unitOfWork;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.sale-reminder.interval-ms:300000}",
            initialDelayString = "${feige.v2.commerce.sale-reminder.initial-delay-ms:120000}")
    public void dispatch() {
        var tenants = settings.findSaleReminderTenantsAfter(tenantCursor, TENANTS_PER_SWEEP);
        for (long tenantId : tenants) {
            try {
                dispatchForTenant(tenantId);
            } catch (RuntimeException failure) {
                log.error("secondhand sale reminder scan failed for tenant {}", tenantId, failure);
            }
        }
        tenantCursor = tenants.size() < TENANTS_PER_SWEEP ? 0 : tenants.getLast();
    }

    private void dispatchForTenant(long tenantId) {
        var rule = settings.find(tenantId).map(SecondhandSaleReminderWorker::rule).orElseGet(SaleReminder::defaults);
        if (!rule.enabled()) {
            listingCursors.remove(tenantId);
            return;
        }
        Instant now = time.now();
        var page = listings.scanSaleReminders(tenantId, now.minus(rule.earliestFirstReminderDays(), ChronoUnit.DAYS),
                listingCursors.get(tenantId), LISTINGS_PER_TENANT);
        for (var item : page) {
            if (due(rule.forCategory(item.category()), now, item.cursor().anchor(), item.sentCount(),
                    item.lastSentAt(), item.expiryWarnedAt(), item.expiryDeadline()) == DueAction.NONE) continue;
            PublicId listingId = item.cursor().listingId();
            try {
                unitOfWork.inTransaction(() -> {
                    sendIfDue(tenantId, listingId);
                    return null;
                });
            } catch (RuntimeException failure) {
                log.error("secondhand sale reminder failed for tenant {} listing {}", tenantId, listingId, failure);
            }
        }
        if (page.size() < LISTINGS_PER_TENANT) {
            listingCursors.remove(tenantId);
        } else {
            listingCursors.put(tenantId, page.getLast().cursor());
            if (listingCursors.size() > MAX_SAVED_CURSORS) listingCursors.pollFirstEntry();
        }
    }

    private void sendIfDue(long tenantId, PublicId listingId) {
        var rule = settings.findForShare(tenantId).map(SecondhandSaleReminderWorker::rule)
                .orElseGet(SaleReminder::defaults);
        if (!rule.enabled()) return;
        var candidate = listings.findSaleReminderForUpdate(tenantId, listingId).orElse(null);
        if (candidate == null) return;
        Instant now = time.now().truncatedTo(ChronoUnit.MICROS);
        var effective = rule.forCategory(candidate.category());
        var action = due(effective, now, candidate.anchor(), candidate.sentCount(), candidate.lastSentAt(),
                candidate.expiryWarnedAt(), candidate.expiryDeadline());
        String template;
        String discriminator;
        Map<String, String> params = Map.of();
        switch (action) {
            case NONE -> { return; }
            case REMIND -> {
                int ordinal = candidate.sentCount() + 1;
                requireUpdated(listings.recordSaleReminder(tenantId, listingId, candidate.anchor(), now, ordinal));
                template = SecondhandNotificationKeys.SALE_REMINDER;
                discriminator = ":" + ordinal;
            }
            case WARN_EXPIRY -> {
                Instant deadline = now.plus(effective.graceDays(), ChronoUnit.DAYS);
                requireUpdated(listings.recordSaleExpiryWarning(tenantId, listingId, candidate.anchor(), now, deadline));
                template = SecondhandNotificationKeys.SALE_EXPIRY_WARNING;
                discriminator = ":warning";
                String localDeadline = deadline.atZone(java.time.ZoneId.of("Asia/Shanghai"))
                        .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'UTC+08:00'"));
                params = Map.of("deadline", localDeadline);
            }
            case HIDE -> {
                if (orders.hasPendingOrderForListing(tenantId, listingId)
                        || offers.activeExclusive(tenantId, listingId, now).isPresent()) return;
                requireUpdated(listings.hideExpiredSale(tenantId, listingId, candidate.anchor(), now));
                template = SecondhandNotificationKeys.SALE_EXPIRED;
                discriminator = ":hidden";
            }
            default -> throw new IllegalStateException("Unhandled sale expiry action");
        }
        notifications.notify(NotificationPort.Notice.listing(tenantId, candidate.sellerId(), template, listingId,
                params, now).withDedupeDiscriminator(candidate.anchor() + discriminator));
    }

    private enum DueAction { NONE, REMIND, WARN_EXPIRY, HIDE }

    private static DueAction due(SaleReminderRule rule, Instant now, Instant anchor, int sentCount,
                                 Instant lastSentAt, Instant expiryWarnedAt, Instant expiryDeadline) {
        if (!rule.enabled() || anchor.isAfter(now.minus(rule.firstAfterDays(), ChronoUnit.DAYS))) return DueAction.NONE;
        if (sentCount < rule.maxReminders()) {
            return lastSentAt == null || !lastSentAt.isAfter(now.minus(rule.repeatEveryDays(), ChronoUnit.DAYS))
                    ? DueAction.REMIND : DueAction.NONE;
        }
        if (rule.expiryAction() == SaleExpiryAction.REMIND_ONLY) return DueAction.NONE;
        if (expiryDeadline == null) return DueAction.WARN_EXPIRY;
        boolean oldDeadlinePassed = !expiryDeadline.isAfter(now);
        boolean currentGracePassed = !expiryWarnedAt.plus(rule.graceDays(), ChronoUnit.DAYS).isAfter(now);
        return oldDeadlinePassed && currentGracePassed ? DueAction.HIDE : DueAction.NONE;
    }

    private static void requireUpdated(boolean updated) {
        if (!updated) throw new IllegalStateException("Sale reminder anchor changed while holding the listing lock");
    }

    private static SaleReminder rule(SecondhandGlobalSettingRepository.Saved settings) {
        return settings.settings().operational().saleReminder();
    }
}
