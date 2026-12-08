package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.port.LegacyContentOverdueActionPort;
import com.feige.v2.commerce.port.LegacyNoticeHistoryRepository;
import com.feige.v2.commerce.port.NotificationPort;

/** Applies configured overdue actions only after a successful notice and the full response window. */
public final class LegacyContentOverdueDispatcher {
    private static final int MAX_BATCH = 100;
    private final LegacyNoticeHistoryRepository histories;
    private final SecondhandLegacyNoticePolicyService policies;
    private final LegacyContentOverdueActionPort actions;
    private final NotificationPort notifications;
    private final com.feige.v2.kernel.id.PublicId systemOperatorId;

    public LegacyContentOverdueDispatcher(LegacyNoticeHistoryRepository histories,
                                          SecondhandLegacyNoticePolicyService policies,
                                          LegacyContentOverdueActionPort actions,
                                          NotificationPort notifications,
                                          com.feige.v2.kernel.id.PublicId systemOperatorId) {
        this.histories = java.util.Objects.requireNonNull(histories, "histories");
        this.policies = java.util.Objects.requireNonNull(policies, "policies");
        this.actions = java.util.Objects.requireNonNull(actions, "actions");
        this.notifications = java.util.Objects.requireNonNull(notifications, "notifications");
        this.systemOperatorId = java.util.Objects.requireNonNull(systemOperatorId, "systemOperatorId");
    }

    public void dispatch(List<LegacyNoticeHistoryRepository.NoticeTarget> candidates, Instant now) {
        java.util.Objects.requireNonNull(candidates, "candidates");
        java.util.Objects.requireNonNull(now, "now");
        if (candidates.isEmpty()) return;
        if (candidates.size() > MAX_BATCH) throw new IllegalArgumentException("legacy overdue batch exceeds 100");
        var policiesByTenant = new java.util.HashMap<Long, SecondhandLegacyNoticePolicyService.Versioned>();
        var eligible = new java.util.ArrayList<LegacyNoticeHistoryRepository.NoticeTarget>();
        for (var candidate : candidates) {
            var policy = policiesByTenant.computeIfAbsent(candidate.tenantId(), policies::versioned);
            if (!policy.configured() || !policy.policy().enabled() || policy.policy().overdueAction()
                    != com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE) {
                continue;
            }
            if (!policies.hasActiveSoftDeleteApproval(candidate.tenantId(), policy.revision(), now)) continue;
            eligible.add(candidate.withDisposalPolicy(policy.revision()));
        }
        if (eligible.isEmpty()) return;
        var historiesByTarget = histories.findHistory(eligible);
        for (var candidate : eligible) {
            var policy = policiesByTenant.get(candidate.tenantId());
            var history = historiesByTarget.get(candidate);
            if (history == null || history.sentCount() < 1 || history.firstSentAt() == null) {
                Instant deadline = policy.policy().responseDeadline(now).orElseThrow();
                notifications.notify(new NotificationPort.Notice(candidate.tenantId(), candidate.recipientId(),
                        candidate.templateKey(), candidate.targetId(), java.util.Map.of(
                                "responseDeadline", deadline.toString()), now, candidate.targetType())
                        .withDedupeDiscriminator("overdue:" + policy.revision()));
                continue;
            }
            Instant deadline = policy.policy().responseDeadline(history.firstSentAt()).orElseThrow();
            if (now.isBefore(deadline)) continue;
            actions.apply(new LegacyContentOverdueActionPort.Request(familyOf(candidate.targetType()),
                    candidate.tenantId(), candidate.targetId(), history.firstSentAt(), deadline, now,
                    systemOperatorId, policy.revision()));
        }
    }

    private static LegacyContentOverdueActionPort.ContentFamily familyOf(String targetType) {
        return switch (targetType) {
            case com.feige.v2.commerce.port.NotificationPort.TARGET_LEGACY_LISTING ->
                    LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_LISTING;
            case com.feige.v2.commerce.port.NotificationPort.TARGET_LEGACY_COMMENT ->
                    LegacyContentOverdueActionPort.ContentFamily.SECONDHAND_COMMENT;
            case com.feige.v2.commerce.port.NotificationPort.TARGET_LEGACY_FORUM_COMMENT ->
                    LegacyContentOverdueActionPort.ContentFamily.FORUM_COMMENT;
            default -> throw new IllegalArgumentException("unsupported legacy overdue target " + targetType);
        };
    }
}
