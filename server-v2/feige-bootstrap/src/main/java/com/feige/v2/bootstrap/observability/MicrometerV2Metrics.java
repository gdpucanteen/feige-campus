package com.feige.v2.bootstrap.observability;

import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.money.domain.payment.PaymentChannel;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/** Micrometer implementation of the kernel metrics port. */
public final class MicrometerV2Metrics implements V2Metrics {

    private final MeterRegistry registry;
    private final AtomicInteger onlineSessions = new AtomicInteger();
    private final ConcurrentHashMap<String, LatencyWindow> deliveryP99 = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> circuitOpen = new ConcurrentHashMap<>();

    public MicrometerV2Metrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("feige_v2_ws_online_sessions", onlineSessions, AtomicInteger::doubleValue)
                .description("Online WebSocket sessions on this instance")
                .register(registry);
        // 把只在异常时递增的计数器在启动时预注册为零值样本。否则 Prometheus 在第一次异常
        // 事件之前没有该序列，观察窗口的 increase()/rate() 只能得到空向量（NODATA），
        // 无法用“0 增量/0 命中率”证明当前健康（见 2026-12-19 120 分钟观察窗口记录）。
        registry.counter("feige_v2_ledger_imbalance_total");
        registry.counter("feige_v2_tenant_mismatch_total");
        registry.counter("feige_v2_cursor_decode_failure_total");
        for (PaymentChannel channel : PaymentChannel.values()) {
            String label = channel.name();
            registry.counter("feige_v2_payment_callback_received_total", "channel", label);
            registry.counter("feige_v2_payment_callback_signature_failure_total", "channel", label);
        }
    }

    @Override public void contentRead(String surface) {
        registry.counter("feige_v2_content_reads_total", "surface", normalize(surface)).increment();
    }

    @Override public void contentVisibilityDenied() {
        registry.counter("feige_v2_content_visibility_denied_total").increment();
    }

    @Override public void cursorDecodeFailure() {
        registry.counter("feige_v2_cursor_decode_failure_total").increment();
    }

    @Override public void ledgerImbalance() {
        registry.counter("feige_v2_ledger_imbalance_total").increment();
    }

    @Override public void paymentCallbackReceived(String channel) {
        registry.counter("feige_v2_payment_callback_received_total", "channel", normalize(channel)).increment();
    }

    @Override public void paymentCallbackSignatureFailure(String channel) {
        registry.counter("feige_v2_payment_callback_signature_failure_total", "channel", normalize(channel)).increment();
    }

    @Override public void tenantMismatch() {
        registry.counter("feige_v2_tenant_mismatch_total").increment();
    }

    @Override public void wsDelivery(String kind, Duration latency) {
        LatencyWindow gauge = deliveryP99.computeIfAbsent(normalize(kind), key -> {
            LatencyWindow value = new LatencyWindow(256);
            Gauge.builder("feige_v2_ws_delivery_p99_seconds", value, LatencyWindow::p99)
                    .tag("kind", key)
                    .description("Recent high percentile realtime delivery latency")
                    .register(registry);
            return value;
        });
        double seconds = Math.max(0d, latency.toNanos() / 1_000_000_000d);
        gauge.add(seconds);
    }

    @Override public void wsOnlineSessions(int count) {
        onlineSessions.set(Math.max(0, count));
    }

    @Override public void secondhandListingPublish(String outcome) {
        registry.counter("feige_v2_secondhand_listing_publish_total", "outcome", normalize(outcome)).increment();
    }

    @Override public void secondhandQuotaGuardDelist(long count) {
        if (count > 0) {
            registry.counter("feige_v2_secondhand_quota_guard_delist_total").increment(count);
        }
    }

    @Override public void secondhandQuotaGuardFailure() {
        registry.counter("feige_v2_secondhand_quota_guard_failure_total").increment();
    }

    @Override public void secondhandQuotaGuardTruncated() {
        registry.counter("feige_v2_secondhand_quota_guard_truncated_total").increment();
    }

    @Override public void secondhandProfileAccessed() {
        registry.counter("feige_v2_secondhand_profile_access_total").increment();
    }

    @Override public void contentPublish(String result, boolean anonymous) {
        registry.counter("feige_v2_content_publish_total", "result", normalize(result),
                "anonymous", anonymous ? "true" : "false").increment();
    }

    @Override public void errandOrderCreate(String result) {
        registry.counter("feige_v2_errand_order_create_total", "result", normalize(result)).increment();
    }

    @Override public void errandSourceOrder(String sourceKind) {
        registry.counter("feige_v2_errand_source_order_total", "source_kind", normalize(sourceKind)).increment();
    }

    @Override public void errandSourceDuplicateBlocked() {
        registry.counter("feige_v2_errand_source_duplicate_blocked_total").increment();
    }

    @Override public void errandSourceCounterpartyRejected() {
        registry.counter("feige_v2_errand_source_counterparty_rejected_total").increment();
    }

    @Override public void authLogin(String method, String result) {
        registry.counter("feige_v2_auth_login_total", "method", normalize(method), "result", normalize(result)).increment();
    }

    @Override public void riderApproval(String result) {
        registry.counter("feige_v2_rider_approval_total", "result", normalize(result)).increment();
    }

    @Override public void paymentCallbackResult(String channel, String result) {
        registry.counter("feige_v2_payment_callback_total", "channel", normalize(channel), "result", normalize(result)).increment();
    }

    @Override public void contentReview(String result) {
        registry.counter("feige_v2_content_review_total", "result", normalize(result)).increment();
    }

    @Override public void commentCreate(String result, boolean anonymous) {
        registry.counter("feige_v2_comment_create_total", "result", normalize(result),
                "anonymous", anonymous ? "true" : "false").increment();
    }

    @Override public void reaction(String kind, String result) {
        registry.counter("feige_v2_reaction_total", "kind", normalize(kind), "result", normalize(result)).increment();
    }

    @Override public void reactionDisplayAdjustment(String targetType, String outcome) {
        registry.counter("feige_v2_reaction_display_adjustment_total", "target_type", normalize(targetType),
                "outcome", normalize(outcome)).increment();
    }

    @Override public void commentPin(String source, String action, String outcome) {
        registry.counter("feige_v2_comment_pin_total", "source", normalize(source), "action", normalize(action),
                "outcome", normalize(outcome)).increment();
    }

    @Override public void refundRequest(String result) {
        registry.counter("feige_v2_refund_request_total", "result", normalize(result)).increment();
    }

    @Override public void notificationSend(String type, String result) {
        registry.counter("feige_v2_notification_send_total", "type", normalize(type), "result", normalize(result)).increment();
    }

    @Override public void followAction(String action, String result) {
        registry.counter("feige_v2_follow_total", "action", normalize(action), "result", normalize(result)).increment();
    }

    @Override public void search(String scope) {
        registry.counter("feige_v2_search_total", "scope", normalize(scope)).increment();
    }

    @Override public void ledgerEntry(String sourceType, String direction) {
        registry.counter("feige_v2_ledger_entry_total",
                "source_type", normalize(sourceType), "direction", normalize(direction)).increment();
    }

    @Override public void ledgerBalanceNegative(String kind) {
        registry.counter("feige_v2_ledger_balance_negative_total", "kind", normalize(kind)).increment();
    }

    @Override public void reconciliationDifference(String kind) {
        registry.counter("feige_v2_reconciliation_difference_total", "kind", normalize(kind)).increment();
    }

    @Override public void idempotentReplay(String scope) {
        registry.counter("feige_v2_idempotent_replay_total", "scope", normalize(scope)).increment();
    }

    @Override public void quotaExceeded(String kind) {
        registry.counter("feige_v2_quota_exceeded_total", "kind", normalize(kind)).increment();
    }

    @Override public void durableJobDuration(String jobType, Duration duration) {
        Timer.builder("feige_v2_durable_job_duration_seconds")
                .tag("job_type", normalize(jobType))
                .publishPercentileHistogram()
                .description("durable_job 单次执行耗时，口径与 job_run_history.duration_ms 对齐")
                .register(registry)
                .record(duration == null ? Duration.ZERO : duration);
    }

    @Override public void durableJobRevived(String jobType) {
        registry.counter("feige_v2_durable_job_revive_total",
                "job_type", normalize(jobType)).increment();
    }

    @Override public void outboxAttempt(String queueName, int attempts) {
        DistributionSummary.builder("feige_v2_outbox_attempts")
                .tag("queue_name", normalize(queueName))
                .publishPercentileHistogram()
                .description("outbox 单条事件投递尝试次数分布（含首次成功与重试后成功）")
                .register(registry)
                .record(Math.max(0, attempts));
    }

    @Override public void accessPolicyCache(String outcome) {
        registry.counter("feige_v2_access_policy_cache_hit_total", "outcome", normalize(outcome)).increment();
    }

    @Override public void externalCall(String provider, String outcome, Duration duration) {
        Timer.builder("feige_v2_external_call_duration_seconds")
                .tag("provider", normalize(provider))
                .tag("outcome", normalize(outcome))
                .publishPercentileHistogram()
                .description("外部依赖调用耗时（按 provider/outcome 分组）")
                .register(registry)
                .record(duration == null ? Duration.ZERO : duration);
    }

    @Override public void externalCallCircuitOpen(String provider, boolean open) {
        String key = normalize(provider);
        AtomicInteger value = circuitOpen.computeIfAbsent(key, k -> {
            AtomicInteger state = new AtomicInteger();
            Gauge.builder("feige_v2_external_call_circuit_open", state, AtomicInteger::doubleValue)
                    .tag("provider", k)
                    .description("外部依赖熔断器状态：1=OPEN，0=CLOSED/HALF_OPEN")
                    .register(registry);
            return state;
        });
        value.set(open ? 1 : 0);
    }

    @Override public void aiUsageCharged(String outcome) {
        registry.counter("feige_v2_ai_usage_charged_total", "outcome", normalize(outcome)).increment();
    }

    @Override public void wsDeliveryDropped(String reason) {
        registry.counter("feige_v2_ws_delivery_dropped_total", "reason", normalize(reason)).increment();
    }

    @Override public void wsRelayCrossInstance(String outcome) {
        registry.counter("feige_v2_ws_relay_cross_instance_total", "outcome", normalize(outcome)).increment();
    }

    @Override public void mediaMachineReview(String outcome) {
        registry.counter("feige_v2_media_machine_review_total", "outcome", normalize(outcome)).increment();
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }

    /** Fixed-size recent-sample reservoir; the exported gauge is a real p99, not a max mislabeled as p99. */
    private static final class LatencyWindow {
        private final double[] values;
        private int size;
        private int next;

        private LatencyWindow(int capacity) {
            this.values = new double[capacity];
        }

        synchronized void add(double value) {
            values[next] = value;
            next = (next + 1) % values.length;
            if (size < values.length) {
                size++;
            }
        }

        synchronized double p99() {
            if (size == 0) {
                return 0d;
            }
            double[] snapshot = Arrays.copyOf(values, size);
            Arrays.sort(snapshot);
            int rank = Math.max(0, (int) Math.ceil(size * 0.99d) - 1);
            return snapshot[rank];
        }
    }
}
