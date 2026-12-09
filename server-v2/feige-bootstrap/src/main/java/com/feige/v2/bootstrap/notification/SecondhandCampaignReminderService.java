package com.feige.v2.bootstrap.notification;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign;
import com.feige.v2.commerce.application.SecondhandCampusService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandCampaignReminderRepository;
import com.feige.v2.commerce.port.SecondhandCampaignReminderPort;
import com.feige.v2.commerce.port.SecondhandCampaignReminderRepository.Delivery;
import com.feige.v2.commerce.port.SecondhandCampaignReminderRepository.Occurrence;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/** Student-facing subscription and durable dispatch for the start of a scheduled campaign. */
public final class SecondhandCampaignReminderService implements SecondhandCampaignReminderPort {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration RETRY_BASE = Duration.ofSeconds(30);
    private static final Duration RETRY_MAX = Duration.ofMinutes(30);
    private static final String IDEMPOTENCY_SCOPE = "secondhand.campaign.subscription";
    private static final String SUBSCRIBE_ACTION = "secondhand.campaign.subscribe";
    private static final String CANCEL_ACTION = "secondhand.campaign.cancel-subscription";
    private static final SecondhandGlobalSettings.OperationalSettings DEFAULTS =
            SecondhandGlobalSettings.OperationalSettings.defaults();

    private final SecondhandCampaignReminderRepository reminders;
    private final SecondhandGlobalSettingRepository settings;
    private final NotificationPort notifications;
    private final IdempotentCommandRepository commands;
    private final UnitOfWork transactions;
    private final TimeProvider time;
    private final SecondhandCampusService campuses;

    public SecondhandCampaignReminderService(SecondhandCampaignReminderRepository reminders,
            SecondhandGlobalSettingRepository settings, NotificationPort notifications,
            IdempotentCommandRepository commands,
            UnitOfWork transactions, TimeProvider time, SecondhandCampusService campuses) {
        this.reminders = Objects.requireNonNull(reminders);
        this.settings = Objects.requireNonNull(settings);
        this.notifications = Objects.requireNonNull(notifications);
        this.commands = Objects.requireNonNull(commands);
        this.transactions = Objects.requireNonNull(transactions);
        this.time = Objects.requireNonNull(time);
        this.campuses = Objects.requireNonNull(campuses);
    }

    @Override
    public SecondhandCampaignReminderPort.State state(ActiveTenant actor, String campaignKey) {
        Campaign campaign = findCampaign(actor.tenantId(), campaignKey, false);
        var subscription = reminders.findSubscription(actor.tenantId(), campaignKey, actor.actorId())
                .filter(SecondhandCampaignReminderRepository.Subscription::active).isPresent();
        Instant now = time.now();
        return new SecondhandCampaignReminderPort.State(subscription, campaign != null && campaign.enabled() && now.isBefore(campaign.startsAt()),
                campaign == null ? null : campaign.startsAt(), campaign == null ? null : campaign.endsAt());
    }

    @Override
    public SecondhandCampaignReminderPort.State subscribe(ActiveTenant actor, String campaignKey,
            IdempotencyKey commandKey) {
        return change(actor, campaignKey, true, commandKey);
    }

    @Override
    public SecondhandCampaignReminderPort.State cancel(ActiveTenant actor, String campaignKey,
            IdempotencyKey commandKey) {
        return change(actor, campaignKey, false, commandKey);
    }

    private SecondhandCampaignReminderPort.State change(ActiveTenant actor, String campaignKey, boolean subscribed,
            IdempotencyKey commandKey) {
        requireCampaignKey(campaignKey);
        if (commandKey == null) throw ErrorCode.VALIDATION_FAILED.of("专题提醒变更须携带幂等键");
        if (subscribed && actor.role() != ActorRole.STUDENT) {
            throw ErrorCode.ACCESS_DENIED.of("只有学生账号可以订阅校园专题提醒");
        }
        return transactions.inTransaction(() -> {
            String scopedKey = commandKey.scopedTo(actor.actorId(), IDEMPOTENCY_SCOPE);
            String action = subscribed ? SUBSCRIBE_ACTION : CANCEL_ACTION;
            String fingerprint = fingerprint(actor.tenantId(), campaignKey, subscribed);
            Instant now = time.now();
            PublicId commandId = PublicId.random();
            if (!commands.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, actor.actorId(),
                    actor.tenantId(), action, commandId, now, null, fingerprint))) {
                var original = commands.lookup(scopedKey)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("专题提醒变更正在处理"));
                if (!original.action().equals(action)) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键不能跨订阅和取消操作复用");
                }
                if (original.requestFingerprint() != null
                        && !original.requestFingerprint().equals(fingerprint)) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同校园专题提醒请求复用");
                }
                if (!original.completed()) throw ErrorCode.CONFLICT.of("专题提醒变更正在处理");
                return currentState(actor, campaignKey, subscribed, now);
            }
            Campaign campaign = findCampaign(actor.tenantId(), campaignKey, true);
            if (subscribed) {
                if (campaign == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("校园专题不存在或已下线");
                if (!campaign.enabled() || !now.isBefore(campaign.startsAt())) {
                    throw ErrorCode.CONFLICT.of("仅可订阅尚未开始的校园专题");
                }
                reminders.subscribe(actor.tenantId(), campaignKey, actor.actorId(), now);
            } else {
                reminders.cancel(actor.tenantId(), campaignKey, actor.actorId(), now);
            }
            boolean active = reminders.findSubscription(actor.tenantId(), campaignKey, actor.actorId())
                    .filter(SecondhandCampaignReminderRepository.Subscription::active).isPresent();
            commands.complete(scopedKey, commandId, now);
            return new SecondhandCampaignReminderPort.State(active,
                    campaign != null && campaign.enabled() && now.isBefore(campaign.startsAt()),
                    campaign == null ? null : campaign.startsAt(), campaign == null ? null : campaign.endsAt());
        });
    }

    private SecondhandCampaignReminderPort.State currentState(ActiveTenant actor, String campaignKey,
            boolean subscribed, Instant now) {
        Campaign campaign = findCampaign(actor.tenantId(), campaignKey, !subscribed);
        boolean active = reminders.findSubscription(actor.tenantId(), campaignKey, actor.actorId())
                .filter(SecondhandCampaignReminderRepository.Subscription::active).isPresent();
        return new SecondhandCampaignReminderPort.State(active,
                campaign != null && campaign.enabled() && now.isBefore(campaign.startsAt()),
                campaign == null ? null : campaign.startsAt(), campaign == null ? null : campaign.endsAt());
    }

    private static String fingerprint(long tenantId, String campaignKey, boolean subscribed) {
        return java.util.UUID.nameUUIDFromBytes(
                (tenantId + "\n" + campaignKey + "\n" + subscribed)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    public void dispatchDue(int batchSize) {
        Instant now = time.now();
        for (Occurrence occurrence : reminders.claimOccurrences(now, now.plus(LEASE), batchSize)) {
            dispatchOccurrence(occurrence, now);
        }
        for (Delivery delivery : reminders.claimDeliveries(now, now.plus(LEASE), batchSize)) {
            dispatchDelivery(delivery, now);
        }
    }

    private void dispatchOccurrence(Occurrence occurrence, Instant now) {
        transactions.inTransaction(() -> {
            Campaign campaign = findCampaign(occurrence.tenantId(), occurrence.campaignKey(), false);
            if (!sameActiveWindow(campaign, occurrence, now)) {
                reminders.skipOccurrence(occurrence);
                return null;
            }
            reminders.expandOccurrence(occurrence, now);
            return null;
        });
    }

    private void dispatchDelivery(Delivery delivery, Instant now) {
        try {
            transactions.inTransaction(() -> {
                var occurrence = loadOccurrence(delivery.occurrenceId());
                Campaign campaign = findCampaign(delivery.tenantId(), delivery.campaignKey(), true);
                var subscription = reminders.findSubscriptionForShare(delivery.tenantId(), delivery.campaignKey(),
                        delivery.recipientId()).orElse(null);
                if (subscription == null || !subscription.active() || !sameActiveWindow(campaign, occurrence, now)) {
                    reminders.skipped(delivery);
                    return null;
                }
                notifications.notify(new NotificationPort.Notice(delivery.tenantId(), delivery.recipientId(),
                        SecondhandNotificationKeys.CAMPAIGN_START, occurrence.id(),
                        java.util.Map.of("title", occurrence.title(), "campaignKey", occurrence.campaignKey()), now,
                        NotificationPort.TARGET_CAMPAIGN)
                        .withDedupeDiscriminator(occurrence.id().value()));
                reminders.sent(delivery);
                return null;
            });
        } catch (RuntimeException failure) {
            long factor = 1L << Math.min(delivery.attempts(), 6);
            Duration delay = RETRY_BASE.multipliedBy(factor);
            if (delay.compareTo(RETRY_MAX) > 0) delay = RETRY_MAX;
            reminders.retry(delivery, now.plus(delay));
        }
    }

    private Occurrence loadOccurrence(PublicId occurrenceId) {
        return reminders.findOccurrence(occurrenceId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("专题开始事件不存在"));
    }

    private boolean sameActiveWindow(Campaign campaign, Occurrence occurrence, Instant now) {
        return campaign != null && campaign.enabled() && campaign.startsAt().equals(occurrence.startsAt())
                && !now.isBefore(campaign.startsAt()) && now.isBefore(campaign.endsAt())
                && now.isBefore(occurrence.endsAt());
    }

    private Campaign findCampaign(long tenantId, String campaignKey, boolean forShare) {
        requireCampaignKey(campaignKey);
        var saved = (forShare ? settings.findForShare(tenantId) : settings.find(tenantId)).orElse(null);
        if (saved == null) return null;
        return saved.settings().campaignSchedule().campaigns().stream()
                .filter(row -> row.key().equals(campaignKey))
                .filter(row -> row.campusId() == null || campuses.isEnabled(tenantId, row.campusId(), forShare))
                .findFirst().orElse(null);
    }

    private static void requireCampaignKey(String key) {
        if (key == null || !key.matches("[a-z][a-z0-9-]{0,31}")) {
            throw ErrorCode.VALIDATION_FAILED.of("专题编码无效");
        }
    }
}
