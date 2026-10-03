package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * IM retention worker for the shared forum/secondhand chat.
 * The platform rule is fixed at 90 days with automatic destruction and is not configurable.
 */
public final class ImRetentionDestroyWorker {

    private static final Logger log = LoggerFactory.getLogger(ImRetentionDestroyWorker.class);
    private static final int RETENTION_DAYS = 90;
    private static final int MAX_BATCHES_PER_TENANT = 20;
    private static final int BATCH_SIZE = 200;

    private final ImRetentionPort retention;
    private final PublicId systemOperatorId;

    public ImRetentionDestroyWorker(ImRetentionPort retention, PublicId systemOperatorId) {
        this.retention = Objects.requireNonNull(retention, "retention");
        this.systemOperatorId = Objects.requireNonNull(systemOperatorId, "systemOperatorId");
    }

    @Scheduled(fixedDelayString = "${feige.v2.social.im-destroy.interval-ms:600000}",
            initialDelayString = "${feige.v2.social.im-destroy.initial-delay-ms:120000}")
    public void destroyExpiredMessages() {
        Instant now = Instant.now();
        for (Long tenantId : retention.tenantsWithExpired(now)) {
            try {
                destroyTenant(tenantId, now);
            } catch (RuntimeException failure) {
                log.error("IM destroy pass failed for tenant {}", tenantId, failure);
            }
        }
    }

    private void destroyTenant(long tenantId, Instant now) {
        Instant cutoff = now.minusSeconds(RETENTION_DAYS * 24L * 3600L);
        int destroyed = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_TENANT; batch++) {
            ImRetentionPort.RetentionBatch pending = retention.findExpiredBatch(tenantId, cutoff, BATCH_SIZE);
            if (pending.isEmpty()) {
                break;
            }
            String batchNo = "im-destroy-" + now.toEpochMilli() + "-" + tenantId;
            destroyed += retention.destroyBatch(pending, now, batchNo);
        }
        if (destroyed > 0) {
            log.info("IM destroy pass: tenant={} destroyed={} retentionDays={}", tenantId, destroyed,
                    RETENTION_DAYS);
        }
    }

    public PublicId systemOperatorId() {
        return systemOperatorId;
    }
}