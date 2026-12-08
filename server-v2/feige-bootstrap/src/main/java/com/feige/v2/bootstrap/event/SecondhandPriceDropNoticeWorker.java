package com.feige.v2.bootstrap.event;

import com.feige.v2.commerce.application.SecondhandPriceDropSubscriptionService;
import com.feige.v2.identity.application.TenantApplicationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

public final class SecondhandPriceDropNoticeWorker {
    private static final Logger log = LoggerFactory.getLogger(SecondhandPriceDropNoticeWorker.class);
    private static final int BATCH_SIZE = 100;
    private final SecondhandPriceDropSubscriptionService subscriptions;
    private final TenantApplicationService tenants;

    public SecondhandPriceDropNoticeWorker(SecondhandPriceDropSubscriptionService subscriptions,
            TenantApplicationService tenants) {
        this.subscriptions = subscriptions;
        this.tenants = tenants;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.price-drop-notice.interval-ms:15000}",
            initialDelayString = "${feige.v2.commerce.price-drop-notice.initial-delay-ms:120000}")
    public void dispatch() {
        for (var candidate : subscriptions.due(BATCH_SIZE)) {
            try {
                subscriptions.dispatch(candidate, tenants::currentMemberForWrite);
            } catch (RuntimeException failure) {
                log.error("secondhand price-drop notice failed for tenant {} subscription {}",
                        candidate.tenantId(), candidate.id(), failure);
                subscriptions.retryLater(candidate);
            }
        }
    }
}
