package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPolicyPort;
import com.feige.v2.social.port.ImRetentionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * IM retention worker for forum and secondhand conversations.
 *
 * <p>商品会话使用二手全局设置的 {@code imRetention} 组；普通论坛私聊独立沿用 90 天默认策略。
 * 每次运行逐租户从 {@link ImRetentionPolicyPort} 取当前生效策略，
 * 用该策略的 cutoff 扫批次。策略读取失败按租户隔离记 error 并跳过，不回退到 90 天——
 * 回退会让"管理员改小了保留期"在故障窗口里静默不生效（V-63）。
 *
 * <p>商品会话的 {@code destroyEnabled=false} 仅跳过商品范围；普通私聊仍按独立策略处理。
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
                destroyScope(tenantId, ImRetentionPort.Scope.FORUM, now,
                        () -> policies.forumPolicyFor(tenantId));
            } catch (RuntimeException failure) {
                log.error("IM destroy pass failed for tenant {} scope FORUM", tenantId, failure);
            }
            try {
                destroyScope(tenantId, ImRetentionPort.Scope.SECONDHAND, now,
                        () -> policies.policyFor(tenantId));
            } catch (RuntimeException failure) {
                log.error("IM destroy pass failed for tenant {} scope SECONDHAND", tenantId, failure);
            }
        }
    }

    private void destroyScope(long tenantId, ImRetentionPort.Scope scope, Instant now,
                              Supplier<ImRetentionPolicyPort.Policy> policySupplier) {
        int destroyed = 0;
        int retentionDays = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_TENANT; batch++) {
            // Re-read before every batch so an operator disabling destruction or extending retention
            // takes effect at the next batch boundary, not after the full tenant pass.
            ImRetentionPolicyPort.Policy policy = policySupplier.get();
            if (!policy.destroyEnabled()) return;
            retentionDays = policy.retentionDays();
            Instant cutoff = policy.cutoff(now);
            ImRetentionPort.RetentionBatch pending = retention.findExpiredBatch(tenantId, scope, cutoff, now, BATCH_SIZE);
            if (pending.isEmpty()) {
                break;
            }
            String batchNo = "im-destroy-" + now.toEpochMilli() + "-" + tenantId;
            destroyed += retention.destroyBatch(pending, now, batchNo);
        }
        if (destroyed > 0) {
            log.info("IM destroy pass: tenant={} scope={} destroyed={} retentionDays={}", tenantId, scope, destroyed,
                    retentionDays);
        }
    }

    public PublicId systemOperatorId() {
        return systemOperatorId;
    }
}
