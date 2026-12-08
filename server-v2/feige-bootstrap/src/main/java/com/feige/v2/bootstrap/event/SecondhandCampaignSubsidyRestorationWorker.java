package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.util.UUID;

import com.feige.v2.commerce.application.SecondhandCampaignSubsidyService;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs durable post-settlement subsidy restorations across application replicas. */
public final class SecondhandCampaignSubsidyRestorationWorker {
    private static final Duration LEASE = Duration.ofMinutes(2);

    private final SecondhandCampaignSubsidyService subsidies;
    private final String workerId = "subsidy-restore-" + UUID.randomUUID();
    private final int batchSize;

    public SecondhandCampaignSubsidyRestorationWorker(SecondhandCampaignSubsidyService subsidies, int batchSize) {
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("batchSize must be in [1, 100]");
        this.subsidies = subsidies;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.subsidy-restoration.interval-ms:5000}",
            initialDelayString = "${feige.v2.commerce.subsidy-restoration.initial-delay-ms:5000}")
    public void drain() {
        subsidies.drainRestorations(workerId, batchSize, LEASE);
    }
}
