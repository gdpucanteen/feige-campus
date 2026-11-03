package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.feige.v2.commerce.port.SecondhandTransactionRatingRepository;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 存量明文评价积压 Gauge 的发射面（OBSERVABILITY.md §3.3.1，台账 O-04 第③件）。
 *
 * <p>「仍有 N 行明文」此前只是 V110 迁移注释里的声称：没有读数、没有告警面，跑完与卡死
 * 在日志之外同形。这里钉名字（契约）、整表口径与"探针失败保留上次快照"两条纪律。
 */
class SecondhandCommentPlaintextGaugesTest {

    private static final String GAUGE = "feige_v2_secondhand_comment_plaintext_backlog";

    private SimpleMeterRegistry registry;
    private SecondhandTransactionRatingRepository ratings;
    private SecondhandCommentPlaintextGauges gauges;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        ratings = mock(SecondhandTransactionRatingRepository.class);
        gauges = new SecondhandCommentPlaintextGauges(ratings, registry);
    }

    @Test
    @DisplayName("Gauge 在构造期就注册（刷新前的 0 含义是'还没测过'），refresh 把 COUNT 写进序列")
    void gaugeRegisteredAtConstructionAndRefreshedFromCount() {
        assertThat(registry.find(GAUGE).gauge()).isNotNull();
        assertThat(registry.get(GAUGE).gauge().value()).isZero();

        when(ratings.pendingCommentEncryptionCount()).thenReturn(12L);
        gauges.refresh();

        assertThat(registry.get(GAUGE).gauge().value()).isEqualTo(12.0);
        assertThat(gauges.plaintextBacklogSnapshot()).isEqualTo(12L);
    }

    @Test
    @DisplayName("探针失败保留上次快照并 ERROR：显示旧值比读数消失更利于告警连续性")
    void probeFailureKeepsLastSnapshot() {
        when(ratings.pendingCommentEncryptionCount()).thenReturn(5L);
        gauges.refresh();
        assertThat(registry.get(GAUGE).gauge().value()).isEqualTo(5.0);

        when(ratings.pendingCommentEncryptionCount())
                .thenThrow(new IllegalStateException("连接中断"));
        gauges.refresh();

        assertThat(registry.get(GAUGE).gauge().value()).isEqualTo(5.0);
        assertThat(gauges.plaintextBacklogSnapshot()).isEqualTo(5L);
    }

    @Test
    @DisplayName("积压清零（含跳过行被人工处置后重放完成）读数归零：声称可被证伪")
    void clearedBacklogDropsToZero() {
        when(ratings.pendingCommentEncryptionCount()).thenReturn(5L, 0L);
        gauges.refresh();
        gauges.refresh();

        assertThat(registry.get(GAUGE).gauge().value()).isZero();
    }
}
