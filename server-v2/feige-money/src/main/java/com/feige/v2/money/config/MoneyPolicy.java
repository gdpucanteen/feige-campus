package com.feige.v2.money.config;

import java.time.Duration;
import java.util.Objects;

/**
 * 资金上下文的运行参数（纯值对象，由 feige-bootstrap 绑定到配置后注入）。
 *
 * <p>为什么放在 money.config 而不是 application：这些数字是"资金安全边界"，
 * 必须有默认值且不可被业务代码就地硬编码——散落的 30 分钟过期、3 次重试正是 V1 难以定位
 * 资金差异的原因之一。
 *
 * @param paymentOrderTtl        支付订单有效期，过期由 worker 查询渠道后关单
 * @param gatewayQueryDelay      无回调时主动查询渠道的延迟
 * @param maxRefundAttempts      渠道退款自动重试上限，耗尽后转人工工单
 * @param refundRetryBackoff     退款重试退避基数
 * @param ledgerPageSize         分录游标读取页大小上限
 * @param statementPageSize      渠道账单读取页大小上限
 * @param expiredScanBatchSize   超时关单 worker 单批处理量
 */
public record MoneyPolicy(Duration paymentOrderTtl,
                          Duration gatewayQueryDelay,
                          int maxRefundAttempts,
                          Duration refundRetryBackoff,
                          int ledgerPageSize,
                          int statementPageSize,
                          int expiredScanBatchSize) {

    public MoneyPolicy {
        Objects.requireNonNull(paymentOrderTtl, "paymentOrderTtl");
        Objects.requireNonNull(gatewayQueryDelay, "gatewayQueryDelay");
        Objects.requireNonNull(refundRetryBackoff, "refundRetryBackoff");
        if (paymentOrderTtl.isNegative() || paymentOrderTtl.isZero()) {
            throw new IllegalArgumentException("支付订单有效期必须为正");
        }
        if (maxRefundAttempts < 1) {
            throw new IllegalArgumentException("退款重试上限至少 1 次");
        }
        if (ledgerPageSize < 1 || ledgerPageSize > 500 || statementPageSize < 1 || statementPageSize > 2000) {
            throw new IllegalArgumentException("分页尺寸必须在 1..500 / 1..2000 之间");
        }
        if (expiredScanBatchSize < 1 || expiredScanBatchSize > 1000) {
            throw new IllegalArgumentException("关单批次必须在 1..1000 之间");
        }
    }

    /** 生产默认值；任何调低都必须走变更评审。 */
    public static MoneyPolicy defaults() {
        return new MoneyPolicy(Duration.ofMinutes(30), Duration.ofMinutes(2), 3, Duration.ofSeconds(30), 100, 1000, 200);
    }

    /** 第 n 次重试的退避时长（线性退避，避免渠道抖动时被指数放大打爆）。 */
    public Duration retryBackoff(int attempt) {
        if (attempt < 1) {
            return refundRetryBackoff;
        }
        return refundRetryBackoff.multipliedBy(attempt);
    }
}
