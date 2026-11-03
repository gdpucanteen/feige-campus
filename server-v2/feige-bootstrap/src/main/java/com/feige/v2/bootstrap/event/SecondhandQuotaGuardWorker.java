package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandQuotaGuardApplicationService;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 到期超额处理调度循环（V46，执行文档 §8.8）：轮询有在线商品的租户，按二手全局设置的
 * {@code expiryHandling} 策略执行超额处理。
 *
 * <p>与 {@code ImRetentionDestroyWorker} 同款薄壳纪律：
 * <ul>
 *   <li>{@code KEEP_ALL}（默认）整轮零动作——"不静默删除"是默认态，只有管理员显式配置
 *       {@code DELIST_OLDEST} 才会动商品；</li>
 *   <li>单租户失败降级为 ERROR 日志后继续，下一轮重扫；</li>
 *   <li>处理动作（下架 + 卖家通知 + 审批引用）全部在
 *       {@link SecondhandQuotaGuardApplicationService}，这里不复制规则。</li>
 * </ul>
 */
public final class SecondhandQuotaGuardWorker {

    private static final Logger log = LoggerFactory.getLogger(SecondhandQuotaGuardWorker.class);

    private final SecondhandQuotaGuardApplicationService guard;
    private final SecondhandListingRepository listings;
    private final com.feige.v2.kernel.observability.V2Metrics metrics;

    public SecondhandQuotaGuardWorker(SecondhandQuotaGuardApplicationService guard,
                                      SecondhandListingRepository listings,
                                      com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.guard = Objects.requireNonNull(guard, "guard");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.quota-guard.interval-ms:3600000}",
            initialDelayString = "${feige.v2.commerce.quota-guard.initial-delay-ms:300000}")
    public void enforceQuotaPolicies() {
        for (Long tenantId : listings.tenantsWithOnline()) {
            try {
                var summary = guard.enforceTenant(tenantId);
                if (summary.truncated()) {
                    // 单轮 200 卖家上限触顶：超出的卖家本轮不处理，必须显式暴露——此前只有 log.info，
                    // 没有任何告警面（台账 O-04 同族条）。持续触顶 = 尾部卖家长期饥饿。
                    metrics.secondhandQuotaGuardTruncated();
                }
                if (summary.listingsDelisted() > 0 || summary.truncated()) {
                    log.info("quota guard: tenant={} scanned={} overQuota={} delisted={} truncated={}",
                            tenantId, summary.sellersScanned(), summary.sellersOverQuota(),
                            summary.listingsDelisted(), summary.truncated());
                }
            } catch (RuntimeException failure) {
                // 失败计数指标：原先异常只落日志，没有任何告警面可挂（P3-15）。
                metrics.secondhandQuotaGuardFailure();
                log.error("quota guard pass failed for tenant {}", tenantId, failure);
            }
        }
    }
}
