package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.platform.port.SecondhandFeedbackSlaProbe.OverdueCounts;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class SecondhandFeedbackSlaGaugesTest {
    private static final String RESPONSE = "feige_v2_secondhand_feedback_response_overdue_count";
    private static final String RESOLUTION = "feige_v2_secondhand_feedback_resolution_overdue_count";

    @Test
    void publishesUntaggedCountsAndKeepsBothOnProbeFailure() {
        var probe = new AtomicReference<>(new OverdueCounts(3, 7));
        var registry = new SimpleMeterRegistry();
        try {
            var gauges = new SecondhandFeedbackSlaGauges(() -> {
                OverdueCounts counts = probe.get();
                if (counts == null) throw new IllegalStateException("test probe outage");
                return counts;
            }, registry);
            assertSnapshot(registry, 0, 0);
            gauges.refresh();
            assertSnapshot(registry, 3, 7);
            probe.set(null);
            gauges.refresh();
            assertSnapshot(registry, 3, 7);
            probe.set(new OverdueCounts(0, 0));
            gauges.refresh();
            assertSnapshot(registry, 0, 0);
        } finally {
            registry.close();
        }
    }

    private static void assertSnapshot(SimpleMeterRegistry registry, long response, long resolution) {
        var responseGauge = registry.get(RESPONSE).gauge();
        var resolutionGauge = registry.get(RESOLUTION).gauge();
        assertThat(responseGauge.getId().getTags()).isEmpty();
        assertThat(resolutionGauge.getId().getTags()).isEmpty();
        assertThat(responseGauge.value()).isEqualTo(response);
        assertThat(resolutionGauge.value()).isEqualTo(resolution);
    }
}
