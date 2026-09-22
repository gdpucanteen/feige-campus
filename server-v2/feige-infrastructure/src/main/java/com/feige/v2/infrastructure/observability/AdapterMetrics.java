package com.feige.v2.infrastructure.observability;

/**
 * 供应商适配器的指标出口。infrastructure 不依赖 Micrometer（与 platform 的
 * {@code EventBusMetrics} 同一条依赖方向规则）：这里只声明"发生了什么"，
 * 怎么进 Prometheus 由 bootstrap 的组装层（{@code MicrometerAdapterMetrics}）决定；
 * 缺省 {@link #noop()} 让既有装配与测试零改动。
 */
public interface AdapterMetrics {

    /** 一次对供应商的调用结束。{@code outcome}: ok | retry | fail | circuit_open */
    void onCall(String component, String operation, String outcome, long latencyMs);

    static AdapterMetrics noop() {
        return (component, operation, outcome, latencyMs) -> { };
    }
}
