package com.feige.v2.bootstrap.observability;

import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.kernel.observability.V2Metrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** Micrometer implementation of the kernel metrics port. */
public final class MicrometerV2Metrics implements V2Metrics {

    private final MeterRegistry registry;
    private final AtomicInteger onlineSessions = new AtomicInteger();
    private final ConcurrentHashMap<String, LatencyWindow> deliveryP99 = new ConcurrentHashMap<>();

    public MicrometerV2Metrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("feige_v2_ws_online_sessions", onlineSessions, AtomicInteger::doubleValue)
                .description("Online WebSocket sessions on this instance")
                .register(registry);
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

    @Override public void secondhandProfileAccessed() {
        registry.counter("feige_v2_secondhand_profile_access_total").increment();
    }

    @Override public void contentPublish(String result) {
        registry.counter("feige_v2_content_publish_total", "result", normalize(result)).increment();
    }

    @Override public void errandOrderCreate(String result) {
        registry.counter("feige_v2_errand_order_create_total", "result", normalize(result)).increment();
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

    @Override public void commentCreate(String result) {
        registry.counter("feige_v2_comment_create_total", "result", normalize(result)).increment();
    }

    @Override public void reaction(String kind, String result) {
        registry.counter("feige_v2_reaction_total", "kind", normalize(kind), "result", normalize(result)).increment();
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
