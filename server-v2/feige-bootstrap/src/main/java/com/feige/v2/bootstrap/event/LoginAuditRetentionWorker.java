package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.port.LoginAuditPort;
import com.feige.v2.kernel.time.TimeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 登录安全审计（{@code login_audit}）的保留期清理循环（安全 PII 批次）。
 *
 * <p>背景：V86 把 {@code login_audit} 登记为 {@code append_only=1, retention_days=180,
 * pii_columns=identifier,ip_prefix}，但全仓没有任何 worker 按保留期回收——审计表只增不删，
 * 手机号脱敏前的历史行与设备指纹会永久留在库里，同时表按登录失败量线性膨胀无上界。
 *
 * <p>薄壳纪律与 {@code ContentIdempotencyPurgeWorker} 同款：调度在这里，删除在端口实现里
 * （单条 {@code DELETE ... WHERE occurred_at < cutoff LIMIT n}）。多副本幂等：谓词按时间，
 * 谁先删到就谁删，后到者拿到 0 行；不需要分布式锁，也不需要租约。
 *
 * <p>失败降级：单轮 ERROR 日志后下一轮重试，绝不让清理失败影响登录主流程（清理是旁路卫生动作）。
 * 默认保留 180 天（与 V86 的 schema_catalog 登记一致），可用环境变量覆盖。
 */
@Component
public final class LoginAuditRetentionWorker {

    private static final Logger log = LoggerFactory.getLogger(LoginAuditRetentionWorker.class);

    /** 单轮最多清多少行：防止一次大事务锁表；也保证异常情况下不会无限循环。 */
    private static final int MAX_ROWS_PER_ROUND = 50_000;

    private final LoginAuditPort loginAudit;
    private final TimeProvider time;
    private final long retentionDays;
    private final int batchSize;

    public LoginAuditRetentionWorker(
            LoginAuditPort loginAudit,
            TimeProvider time,
            @Value("${feige.v2.identity.login-audit.retention-days:180}") long retentionDays,
            @Value("${feige.v2.identity.login-audit.purge-batch-size:1000}") int batchSize) {
        this.loginAudit = Objects.requireNonNull(loginAudit, "loginAudit");
        this.time = Objects.requireNonNull(time, "time");
        if (retentionDays < 1) {
            throw new IllegalArgumentException("login_audit 保留天数必须 >= 1，收到 " + retentionDays);
        }
        if (batchSize < 1 || batchSize > 10_000) {
            throw new IllegalArgumentException("login_audit 清理批量必须在 1~10000，收到 " + batchSize);
        }
        this.retentionDays = retentionDays;
        this.batchSize = batchSize;
    }

    /** 固定延迟轮询（默认 1 小时一轮，启动后 10 分钟首跑），上一轮完成才开始下一轮。 */
    @Scheduled(fixedDelayString = "${feige.v2.identity.login-audit.purge-interval-ms:3600000}",
            initialDelayString = "${feige.v2.identity.login-audit.purge-initial-delay-ms:600000}")
    public void purgeExpiredLoginAudit() {
        try {
            int purged = purgeExpired(time.now());
            if (purged > 0) {
                log.info("登录审计保留期清理：删除 {} 天前的 {} 行", retentionDays, purged);
            }
        } catch (RuntimeException failure) {
            // 失败不静默：留下可检索的 ERROR（带异常栈），下一轮按同一谓词重试。
            log.error("登录审计保留期清理失败，下一轮重试", failure);
        }
    }

    /**
     * 可直驱的清理入口（测试与运维手动触发）。
     *
     * @return 本轮实际删除行数
     */
    public int purgeExpired(Instant now) {
        Objects.requireNonNull(now, "now");
        Instant cutoff = now.minus(Duration.ofDays(retentionDays));
        int total = 0;
        while (total < MAX_ROWS_PER_ROUND) {
            int deleted = loginAudit.purgeBefore(cutoff, Math.min(batchSize, MAX_ROWS_PER_ROUND - total));
            total += deleted;
            if (deleted < batchSize) {
                break;
            }
        }
        return total;
    }

    /** 只读：当前生效配置（测试/诊断用）。 */
    public long retentionDays() {
        return retentionDays;
    }

    public int batchSize() {
        return batchSize;
    }
}
