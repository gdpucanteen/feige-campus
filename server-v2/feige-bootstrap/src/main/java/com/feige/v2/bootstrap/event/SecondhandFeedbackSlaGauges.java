package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.platform.port.SecondhandFeedbackSlaProbe;
import com.feige.v2.platform.port.SecondhandFeedbackSlaProbe.OverdueCounts;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SecondhandFeedbackSlaGauges {
    private static final Logger log = LoggerFactory.getLogger(SecondhandFeedbackSlaGauges.class);

    private final SecondhandFeedbackSlaProbe probe;
    private final AtomicReference<OverdueCounts> counts = new AtomicReference<>(new OverdueCounts(0, 0));

    public SecondhandFeedbackSlaGauges(SecondhandFeedbackSlaProbe probe, MeterRegistry registry) {
        this.probe = Objects.requireNonNull(probe, "probe");
        Gauge.builder("feige_v2_secondhand_feedback_response_overdue_count", counts, snapshot -> snapshot.get().response())
                .description("跨学校的二手客服首次响应逾期工单数").register(registry);
        Gauge.builder("feige_v2_secondhand_feedback_resolution_overdue_count", counts, snapshot -> snapshot.get().resolution())
                .description("跨学校的二手客服结案逾期工单数").register(registry);
    }

    public void refresh() {
        try {
            counts.set(probe.countOverdue());
        } catch (RuntimeException failure) {
            log.error("二手客服逾期探针失败，保留上次快照", failure);
        }
    }
}
