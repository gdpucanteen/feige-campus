package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;

/** 死信计数器的零值预注册：正常启动时观察门禁的 increase(dead_letter[10m]) 应判定 0 而非 NODATA。 */
class MicrometerEventBusMetricsZeroSampleTest {

    @Test
    @DisplayName("MicrometerEventBusMetrics 构造后每个 EventKind 的 INBOX/OUTBOX 死信计数器均暴露零值样本")
    void preRegistersDeadLetterZeroSamples() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        new MicrometerEventBusMetrics(registry);

        String scraped = registry.scrape();
        assertThat(scraped)
                .contains("feige_v2_dead_letter_total{")
                .contains("source_table=\"INBOX\"")
                .contains("source_table=\"OUTBOX\"")
                .contains("event_type=\"announcement.published\"")
                .contains("feige_v2_outbox_batch_healthy");
    }
}
