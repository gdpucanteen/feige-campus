package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.port.LegacyNoticeHistoryRepository;
import com.feige.v2.commerce.port.NotificationPort;

/** 跨三类历史匿名内容共用的逐校策略应用器；只统计已落库提醒，失败重试复用同一序号。 */
public final class LegacyNoticeDispatcher {

    private final LegacyNoticeHistoryRepository histories;
    private final SecondhandLegacyNoticePolicyService policies;
    private final NotificationPort notifications;
    private final LegacyContentOverdueDispatcher overdue;

    public LegacyNoticeDispatcher(LegacyNoticeHistoryRepository histories,
                                  SecondhandLegacyNoticePolicyService policies,
                                  NotificationPort notifications) {
        this(histories, policies, notifications, null);
    }

    public LegacyNoticeDispatcher(LegacyNoticeHistoryRepository histories,
                                  SecondhandLegacyNoticePolicyService policies,
                                  NotificationPort notifications, LegacyContentOverdueDispatcher overdue) {
        this.histories = Objects.requireNonNull(histories, "histories");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.overdue = overdue;
    }

    public void dispatch(List<LegacyNoticeHistoryRepository.NoticeTarget> candidates, Instant now) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(now, "now");
        if (candidates.isEmpty()) return;
        if (candidates.size() > 100) throw new IllegalArgumentException("legacy notice dispatch batch exceeds 100");
        var historiesByTarget = histories.findHistory(candidates);
        var policiesByTenant = new java.util.HashMap<Long, com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy>();
        for (var candidate : candidates) {
            var policy = policiesByTenant.computeIfAbsent(candidate.tenantId(), policies::settings);
            if (!policy.enabled()) continue;
            var previous = historiesByTarget.get(candidate);
            int sent = previous == null ? 0 : previous.sentCount();
            if (!policy.reminderDue(sent, previous == null ? null : previous.firstSentAt(),
                    previous == null ? null : previous.lastSentAt(), now)) continue;
            int ordinal = sent + 1;
            notifications.notify(notice(candidate, ordinal, now));
        }
        if (overdue != null) overdue.dispatch(candidates, now);
    }

    private static NotificationPort.Notice notice(LegacyNoticeHistoryRepository.NoticeTarget target,
                                                  int ordinal, Instant now) {
        return switch (target.targetType()) {
            case NotificationPort.TARGET_LEGACY_COMMENT -> NotificationPort.Notice.legacyComment(
                    target.tenantId(), target.recipientId(), target.targetId(), ordinal, now);
            case NotificationPort.TARGET_LEGACY_LISTING -> NotificationPort.Notice.legacyListing(
                    target.tenantId(), target.recipientId(), target.targetId(), ordinal, now);
            case NotificationPort.TARGET_LEGACY_FORUM_COMMENT -> NotificationPort.Notice.legacyForumComment(
                    target.tenantId(), target.recipientId(), target.targetId(), ordinal, now);
            default -> throw new IllegalArgumentException("unsupported legacy notice target " + target.targetType());
        };
    }
}
