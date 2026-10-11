package com.feige.v2.kernel.observability;

import java.time.Duration;

/**
 * V2 业务指标端口。领域模块只依赖这些语义事件，不依赖 Micrometer 或 Spring。
 */
public interface V2Metrics {

    void contentRead(String surface);

    void contentVisibilityDenied();

    void cursorDecodeFailure();

    void ledgerImbalance();

    void paymentCallbackReceived(String channel);

    void paymentCallbackSignatureFailure(String channel);

    void tenantMismatch();

    void wsDelivery(String kind, Duration latency);

    void wsOnlineSessions(int count);

    /** 二手商品发布结果（outcome：ok / not_certified / quota_exceeded）。 */
    void secondhandListingPublish(String outcome);

    /** 到期超额处理自动下架件数（DELIST_OLDEST 策略，KEEP_ALL 恒不发）。 */
    void secondhandQuotaGuardDelist(long count);

    /** 到期超额处理单租户处理失败计数（原先异常只落日志、无告警面）。 */
    void secondhandQuotaGuardFailure();

    /** 二手 360° 档案查看（查看即审计的观测面，与访问审计表同源）。 */
    void secondhandProfileAccessed();

    static V2Metrics noop() {
        return new V2Metrics() {
            @Override public void contentRead(String surface) { }
            @Override public void contentVisibilityDenied() { }
            @Override public void cursorDecodeFailure() { }
            @Override public void ledgerImbalance() { }
            @Override public void paymentCallbackReceived(String channel) { }
            @Override public void paymentCallbackSignatureFailure(String channel) { }
            @Override public void tenantMismatch() { }
            @Override public void wsDelivery(String kind, Duration latency) { }
            @Override public void wsOnlineSessions(int count) { }
            @Override public void secondhandListingPublish(String outcome) { }
            @Override public void secondhandQuotaGuardDelist(long count) { }
            @Override public void secondhandQuotaGuardFailure() { }
            @Override public void secondhandProfileAccessed() { }
        };
    }
}
