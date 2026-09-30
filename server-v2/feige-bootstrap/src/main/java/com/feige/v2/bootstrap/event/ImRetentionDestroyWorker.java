package com.feige.v2.bootstrap.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ImRetentionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * IM 保留期销毁调度循环（执行文档 §1.4/§6：保留 90 天，期满自动销毁正文与附件，不可恢复）。
 *
 * <p>与 {@code CommerceTimeoutDispatcher} 同款刻意薄壳：保留天数与开关读二手全局设置
 * （每租户各自的配置版本），扫描/清空/审计全部在 {@link ImRetentionPort} 的事务里。
 * 纪律：
 * <ul>
 *   <li>单租户失败不影响其它租户，降级为 ERROR 日志后下一轮重扫；</li>
 *   <li>{@code destroyEnabled=false} 的租户整轮跳过（配置关闭 = 显式不销毁，不是忘记销毁）；</li>
 *   <li>批次号由"调度时钟 + 时间戳"生成，审计里能回答"这一批是谁、何时、按哪条配置执行的"。</li>
 * </ul>
 */
public final class ImRetentionDestroyWorker {

    private static final Logger log = LoggerFactory.getLogger(ImRetentionDestroyWorker.class);

    /** 单租户单轮最多销毁的批次数：防御"游标一直有货"的异常数据占死调度线程。 */
    private static final int MAX_BATCHES_PER_TENANT = 20;

    private static final int BATCH_SIZE = 200;

    private final ImRetentionPort retention;
    private final SecondhandPolicyApplicationService policy;
    private final PublicId systemOperatorId;

    public ImRetentionDestroyWorker(ImRetentionPort retention, SecondhandPolicyApplicationService policy,
                                    PublicId systemOperatorId) {
        this.retention = Objects.requireNonNull(retention, "retention");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.systemOperatorId = Objects.requireNonNull(systemOperatorId, "systemOperatorId");
    }

    /** 固定延迟轮询：与超时分发循环同款 {@code fixedDelay}，单进程内上一轮完成才开始下一轮。 */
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
        SecondhandGlobalSettings.ImRetention retentionSettings;
        try {
            retentionSettings = policy.settings(tenantId).imRetention();
        } catch (RuntimeException failure) {
            // 配置读取失败 fail-closed：销毁是删除类操作，拿不到口径就不动手，等下一轮
            log.error("IM destroy skipped: settings unreadable for tenant {}", tenantId, failure);
            return;
        }
        if (!retentionSettings.destroyEnabled()) {
            return;
        }
        Instant cutoff = now.minusSeconds(retentionSettings.retentionDays() * 24L * 3600L);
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
                    retentionSettings.retentionDays());
        }
    }

    /** 审计署名：销毁任务以系统执行者身份留痕（批次号带时间戳，操作者口径与超时任务一致）。 */
    public PublicId systemOperatorId() {
        return systemOperatorId;
    }
}
