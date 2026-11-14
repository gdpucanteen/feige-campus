package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPolicyPort;
import com.feige.v2.social.port.ImRetentionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * IM retention worker for the shared forum/secondhand chat.
 *
 * <p>保留天数与"到期是否销毁"是<b>按学校可配</b>的（二手全局设置的 {@code imRetention} 组，
 * 1~365 天，默认 90 天 + 销毁）：每次运行逐租户从 {@link ImRetentionPolicyPort} 取当前生效策略，
 * 用该策略的 cutoff 扫批次。策略读取失败按租户隔离记 error 并跳过，不回退到 90 天——
 * 回退会让"管理员改小了保留期"在故障窗口里静默不生效（V-63）。
 *
 * <p>{@code destroyEnabled=false} 的租户整轮零动作：到期消息继续保留，不停在该校的扫描上。
 */
public final class ImRetentionDestroyWorker {

    private static final Logger log = LoggerFactory.getLogger(ImRetentionDestroyWorker.class);
    private static final int MAX_BATCHES_PER_TENANT = 20;
    private static final int BATCH_SIZE = 200;

    private final ImRetentionPort retention;
    private final ImRetentionPolicyPort policies;
    private final PublicId systemOperatorId;

    public ImRetentionDestroyWorker(ImRetentionPort retention, ImRetentionPolicyPort policies,
                                    PublicId systemOperatorId) {
        this.retention = Objects.requireNonNull(retention, "retention");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.systemOperatorId = Objects.requireNonNull(systemOperatorId, "systemOperatorId");
    }

    @Scheduled(fixedDelayString = "${feige.v2.social.im-destroy.interval-ms:600000}",
            initialDelayString = "${feige.v2.social.im-destroy.initial-delay-ms:120000}")
    public void destroyExpiredMessages() {
        Instant now = Instant.now();
        for (Long tenantId : retention.tenantsWithExpired(now)) {
            try {
                ImRetentionPolicyPort.Policy policy = policies.policyFor(tenantId);
                if (!policy.destroyEnabled()) {
                    log.debug("IM destroy skipped for tenant {}: destroy disabled, retentionDays={}",
                            tenantId, policy.retentionDays());
                    continue;
                }
                destroyTenant(tenantId, now, policy);
            } catch (RuntimeException failure) {
                log.error("IM destroy pass failed for tenant {}", tenantId, failure);
            }
        }
    }

    private void destroyTenant(long tenantId, Instant now, ImRetentionPolicyPort.Policy policy) {
        Instant cutoff = policy.cutoff(now);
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
                    policy.retentionDays());
        }
    }

    public PublicId systemOperatorId() {
        return systemOperatorId;
    }
}
