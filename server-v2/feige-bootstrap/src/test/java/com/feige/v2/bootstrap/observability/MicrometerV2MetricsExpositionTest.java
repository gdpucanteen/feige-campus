package com.feige.v2.bootstrap.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;

/**
 * 新增指标在 Prometheus 侧的<b>实际暴露名</b>：告警/看板/门禁引用的是导出后的名字，
 * 注册名多一个 {@code _total}、直方图有没有 {@code _bucket}，都由导出器决定。
 * 这里用真导出器抓一次文本，钉住每条契约名都真的能匹配上。
 */
class MicrometerV2MetricsExpositionTest {

    private final PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    private final MicrometerV2Metrics metrics = new MicrometerV2Metrics(registry);

    @Test
    @DisplayName("资金/幂等/配额/outbox/job/策略/外部调用/AI/WS 指标按契约名暴露")
    void exposesEveryContractName() {
        metrics.ledgerEntry("PAYMENT", "DEBIT");
        metrics.ledgerBalanceNegative("WALLET");
        metrics.reconciliationDifference("AMOUNT");
        metrics.idempotentReplay("money");
        metrics.quotaExceeded("media_owner");
        metrics.durableJobDuration("notification.channelRetry", Duration.ofMillis(25));
        metrics.outboxAttempt("feige.v2.search.queue", 2);
        metrics.accessPolicyCache("hit");
        metrics.externalCall("wechat", "success", Duration.ofMillis(12));
        metrics.externalCallCircuitOpen("wechat", true);
        metrics.aiUsageCharged("CHARGED");
        metrics.wsDeliveryDropped("queue_full");
        metrics.wsRelayCrossInstance("delivered");

        String scraped = registry.scrape();
        assertThat(scraped)
                .contains("feige_v2_ledger_entry_total{")
                .contains("source_type=\"PAYMENT\"")
                .contains("direction=\"DEBIT\"")
                .contains("feige_v2_ledger_balance_negative_total{")
                .contains("kind=\"WALLET\"")
                .contains("feige_v2_reconciliation_difference_total{")
                .contains("feige_v2_idempotent_replay_total{")
                .contains("scope=\"money\"")
                .contains("feige_v2_quota_exceeded_total{")
                .contains("kind=\"media_owner\"")
                .contains("feige_v2_durable_job_duration_seconds_count{")
                .contains("job_type=\"notification.channelRetry\"")
                .contains("feige_v2_outbox_attempts_count{")
                .contains("queue_name=\"feige.v2.search.queue\"")
                .contains("feige_v2_access_policy_cache_hit_total{")
                .contains("outcome=\"hit\"")
                .contains("feige_v2_external_call_duration_seconds_count{")
                .contains("provider=\"wechat\"")
                .contains("feige_v2_external_call_circuit_open{")
                .contains("feige_v2_ai_usage_charged_total{")
                .contains("outcome=\"CHARGED\"")
                .contains("feige_v2_ws_delivery_dropped_total{")
                .contains("reason=\"queue_full\"")
                .contains("feige_v2_ws_relay_cross_instance_total{")
                .contains("outcome=\"delivered\"");
    }

    @Test
    @DisplayName("来源三指标按契约名暴露：渗透率的分子分母都在（NONE 与 SECONDHAND_ORDER）")
    void exposesErrandSourceCounters() {
        // 分母与分子：直发记 NONE、二手来源记来源类型本身。缺了 NONE，渗透率在真 Prometheus 上
        // 永远只有分子——分子除以自己等于 1，看板会长期显示"100% 渗透"，这是最坏的读法。
        metrics.errandSourceOrder("NONE");
        metrics.errandSourceOrder("SECONDHAND_ORDER");
        metrics.errandSourceDuplicateBlocked();
        metrics.errandSourceCounterpartyRejected();

        String scraped = registry.scrape();
        assertThat(scraped)
                .contains("feige_v2_errand_source_order_total{")
                .contains("source_kind=\"NONE\"")
                .contains("source_kind=\"SECONDHAND_ORDER\"")
                .contains("feige_v2_errand_source_duplicate_blocked_total")
                .contains("feige_v2_errand_source_counterparty_rejected_total");
    }

    @Test
    @DisplayName("论坛互动治理按低基数目标/来源/动作标签暴露")
    void exposesForumEngagementGovernanceCounters() {
        metrics.reactionDisplayAdjustment("CONTENT", "success");
        metrics.reactionDisplayAdjustment("COMMENT", "conflict");
        metrics.commentPin("AUTHOR", "PIN", "success");
        metrics.commentPin("ADMIN", "UNPIN", "conflict");

        String scraped = registry.scrape();
        assertThat(scraped)
                .contains("feige_v2_reaction_display_adjustment_total{")
                .contains("target_type=\"CONTENT\"")
                .contains("outcome=\"success\"")
                .contains("target_type=\"COMMENT\"")
                .contains("outcome=\"conflict\"")
                .contains("feige_v2_comment_pin_total{")
                .contains("source=\"AUTHOR\"")
                .contains("action=\"PIN\"")
                .contains("source=\"ADMIN\"")
                .contains("action=\"UNPIN\"");
    }

    @Test
    @DisplayName("熔断 Gauge 是 0/1 状态而非累加计数")
    void circuitGaugeReflectsOpenAndClosed() {
        metrics.externalCallCircuitOpen("wechat", true);
        assertThat(gaugeValue("feige_v2_external_call_circuit_open")).isEqualTo(1d);

        metrics.externalCallCircuitOpen("wechat", false);
        assertThat(gaugeValue("feige_v2_external_call_circuit_open")).isZero();
    }

    @Test
    @DisplayName("异常与支付回调计数器在启动时预注册零值样本（观察窗口 PromQL 可判定 0 而非 NODATA）")
    void preRegistersObservationZeroSamples() {
        String scraped = registry.scrape();
        assertThat(scraped)
                .contains("feige_v2_ledger_imbalance_total 0.0")
                .contains("feige_v2_tenant_mismatch_total 0.0")
                .contains("feige_v2_cursor_decode_failure_total 0.0")
                .contains("feige_v2_payment_callback_received_total{")
                .contains("channel=\"WECHAT\"")
                .contains("feige_v2_payment_callback_signature_failure_total{");
    }

    private double gaugeValue(String name) {
        for (String line : registry.scrape().split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith(name + " ") || trimmed.startsWith(name + "{")) {
                return Double.parseDouble(trimmed.substring(trimmed.lastIndexOf(' ') + 1));
            }
        }
        throw new AssertionError("暴露文本里没有 " + name + "。实际输出：\n" + registry.scrape());
    }
}
