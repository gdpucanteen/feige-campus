package com.feige.v2.bootstrap.event;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 资金任务的低频收敛扫描。
 *
 * <p>退款查询（{@code CHANNEL_QUERY_REFUND}）与关单（{@code CLOSE_EXPIRED_PAYMENT}）都用固定业务键，
 * 且各自只在"首次受理/建单"时排一次。任务预算耗尽转 FAILED 后，固定键会一直占着唯一索引，
 * 业务侧再想重排一律撞键——渠道抖动超过一个预算窗口（约 16 分钟）后，退款永久停在 PROCESSING、
 * 过期订单永久停在可支付态。这里按固定节拍把"确实停在中间态"的事实重新排进队列：
 * 同键任务仍在 READY/RUNNING/RETRY 时仓储返回 false，不会叠加执行。
 *
 * <p>退款扫描阈值取 {@code gatewayQueryDelay} 的若干倍，避免和正在退避的任务抢跑道；
 * 关单扫描直接按 {@code expires_at <= now} 取集，关单本身先查渠道再关，不会误关已付款订单。
 */
@Component
public final class MoneyConvergenceSweeper {

    private static final Logger log = LoggerFactory.getLogger(MoneyConvergenceSweeper.class);

    private final RefundApplicationService refunds;
    private final PaymentApplicationService payments;
    private final TimeProvider time;
    private final Duration refundStuckAfter;
    private final int batchSize;

    public MoneyConvergenceSweeper(RefundApplicationService refunds,
                                   PaymentApplicationService payments,
                                   TimeProvider time,
                                   @Value("${feige.v2.money.convergence.refund-stuck-after:10m}")
                                   Duration refundStuckAfter,
                                   @Value("${feige.v2.money.convergence.batch-size:50}") int batchSize) {
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.time = Objects.requireNonNull(time, "time");
        this.refundStuckAfter = Objects.requireNonNull(refundStuckAfter, "refundStuckAfter");
        if (batchSize < 1) {
            throw new IllegalArgumentException("资金收敛扫描 batch-size 必须 >= 1");
        }
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.money.convergence.interval-ms:300000}",
            initialDelayString = "${feige.v2.money.convergence.initial-delay-ms:60000}")
    public void sweep() {
        Instant now = time.now();
        try {
            int requeued = refunds.requeueStuckQueries(now.minus(refundStuckAfter), batchSize);
            if (requeued > 0) {
                log.warn("退款收敛扫描：重排 {} 笔停在 PROCESSING 的渠道查询任务", requeued);
            }
        } catch (RuntimeException ex) {
            log.error("退款收敛扫描失败：本轮跳过，下一轮重试", ex);
        }
        try {
            int requeued = payments.requeueExpiredCloseJobs(now, batchSize);
            if (requeued > 0) {
                log.warn("关单收敛扫描：重排 {} 笔过期未决订单的关单任务", requeued);
            }
        } catch (RuntimeException ex) {
            log.error("关单收敛扫描失败：本轮跳过，下一轮重试", ex);
        }
    }
}
