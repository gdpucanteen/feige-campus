package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.ai.AiApplicationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Periodically recovers AI turns stranded by a process crash or an uncertain settlement call. */
public final class AiRecoveryDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AiRecoveryDispatcher.class);

    private final AiApplicationService service;
    private final TimeProvider time;
    private final Duration staleAfter;
    private final int batchSize;
    private final String workerId;

    public AiRecoveryDispatcher(AiApplicationService service, TimeProvider time, Duration staleAfter,
                                int batchSize, String workerId) {
        this.service = Objects.requireNonNull(service, "service");
        this.time = Objects.requireNonNull(time, "time");
        if (staleAfter == null || staleAfter.isZero() || staleAfter.isNegative()) {
            throw new IllegalArgumentException("AI recovery stale-after must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("AI recovery batch-size must be >= 1");
        }
        this.staleAfter = staleAfter;
        this.batchSize = batchSize;
        this.workerId = workerId == null || workerId.isBlank() ? "ai-recovery" : workerId.trim();
    }

    @Scheduled(fixedDelayString = "${feige.v2.ai.recovery.poll-interval:30s}")
    public void recover() {
        Instant now = time.now();
        try {
            AiApplicationService.RecoveryResult result = service.recoverStale(now, staleAfter, batchSize);
            if (result.claimed() > 0 || result.pendingLedgerUnknown() > 0) {
                log.info("AI recovery worker={} scanned={} claimed={} refunded={} rejected={} ledgerUnknown={}",
                        workerId, result.scanned(), result.claimed(), result.refunded(), result.rejected(),
                        result.pendingLedgerUnknown());
            }
        } catch (RuntimeException ex) {
            log.error("AI recovery batch failed worker={}; the next lease cycle will retry", workerId, ex);
        }
    }
}
