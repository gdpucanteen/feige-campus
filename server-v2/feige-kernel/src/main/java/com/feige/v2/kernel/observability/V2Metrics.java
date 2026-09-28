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
        };
    }
}
