package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.identity.port.AccountAnonymizationPort;
import com.feige.v2.kernel.time.TimeProvider;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 「到期未匿名化」积压 Gauge 的发射面（OBSERVABILITY.md §3.3，CP-03 收口）。
 *
 * <p>注销承诺的兑现面必须有读数：worker 停摆、跳过堆积、谓词写错在日志之外同形
 * （读数不降）。这里钉名字（契约）、整表口径与"探针失败保留上次快照"两条纪律。
 */
class AccountAnonymizationGaugesTest {

    private static final String GAUGE = "feige_v2_account_anonymization_backlog";
    private static final Instant NOW = Instant.parse("2026-11-04T08:00:00Z");

    private SimpleMeterRegistry registry;
    private AccountAnonymizationPort anonymization;
    private AccountAnonymizationGauges gauges;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        anonymization = mock(AccountAnonymizationPort.class);
        gauges = new AccountAnonymizationGauges(anonymization, TimeProvider.fixed(NOW), registry);
    }

    @Test
    @DisplayName("Gauge 在构造期就注册（刷新前的 0 含义是'还没测过'），refresh 把积压数写进序列")
    void gaugeRegisteredAtConstructionAndRefreshedFromBacklog() {
        assertThat(registry.find(GAUGE).gauge()).isNotNull();
        assertThat(registry.get(GAUGE).gauge().value()).isZero();

        when(anonymization.dueBacklog(NOW)).thenReturn(12L);
        gauges.refresh();

        assertThat(registry.get(GAUGE).gauge().value()).isEqualTo(12.0);
        assertThat(gauges.backlogSnapshot()).isEqualTo(12L);
    }

    @Test
    @DisplayName("探针失败保留上次快照并 ERROR：显示旧值比读数消失更利于连续性")
    void probeFailureKeepsLastSnapshot() {
        when(anonymization.dueBacklog(NOW)).thenReturn(5L);
        gauges.refresh();
        assertThat(registry.get(GAUGE).gauge().value()).isEqualTo(5.0);

        when(anonymization.dueBacklog(NOW)).thenThrow(new IllegalStateException("连接中断"));
        gauges.refresh();

        assertThat(registry.get(GAUGE).gauge().value()).isEqualTo(5.0);
        assertThat(gauges.backlogSnapshot()).isEqualTo(5L);
    }

    @Test
    @DisplayName("积压清零（跳过行被人工处置后重放完成）读数归零：承诺可被证伪也可被证实")
    void clearedBacklogDropsToZero() {
        when(anonymization.dueBacklog(NOW)).thenReturn(5L, 0L);
        gauges.refresh();
        gauges.refresh();

        assertThat(registry.get(GAUGE).gauge().value()).isZero();
    }
}
