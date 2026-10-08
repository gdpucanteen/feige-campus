package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.OutboxRepository;

/**
 * {@link OutboxPurgeWorker} 的循环与止损契约（fullaudit-20261006 D-FA-034）：
 * 截止时刻 = now - 保留期；整批返回才继续循环，短批即停；单轮封顶防失控；
 * 回收失败只记日志、下一轮重试（薄壳纪律，与 ContentIdempotencyPurgeWorker 同款）。
 */
class OutboxPurgeWorkerTest {

    private static final Instant NOW = Instant.parse("2026-10-06T08:00:00Z");
    private static final Instant CUTOFF = NOW.minus(Duration.ofDays(14));

    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final TimeProvider time = mock(TimeProvider.class);

    @Test
    @DisplayName("整批返回继续循环、短批即停：两整批 + 一短批 = 恰 3 次调用，截止时刻统一为 now-14d")
    void loopsUntilShortBatch() {
        when(time.now()).thenReturn(NOW);
        when(outbox.purgePublished(any(), anyInt()))
                .thenReturn(OutboxPurgeWorker.BATCH, OutboxPurgeWorker.BATCH, 137);

        new OutboxPurgeWorker(outbox, time, Duration.ofDays(14)).purgePublishedEvents();

        verify(outbox, times(3)).purgePublished(CUTOFF, OutboxPurgeWorker.BATCH);
    }

    @Test
    @DisplayName("单轮封顶：持续整批返回时，调用次数恰为上限/批大小，不无界吞磁盘")
    void capsPerRound() {
        when(time.now()).thenReturn(NOW);
        when(outbox.purgePublished(any(), anyInt())).thenReturn(OutboxPurgeWorker.BATCH);

        new OutboxPurgeWorker(outbox, time, Duration.ofDays(14)).purgePublishedEvents();

        verify(outbox, times(OutboxPurgeWorker.MAX_PER_ROUND / OutboxPurgeWorker.BATCH))
                .purgePublished(any(), anyInt());
    }

    @Test
    @DisplayName("回收失败只记日志不外溢：薄壳失败下一轮重试，绝不打断调度线程")
    void failureIsContained() {
        when(time.now()).thenReturn(NOW);
        doThrow(new IllegalStateException("db down")).when(outbox).purgePublished(any(), anyInt());

        assertThatCode(() -> new OutboxPurgeWorker(outbox, time, Duration.ofDays(14)).purgePublishedEvents())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("保留期必须为正：0 或负数的配置等于立即删刚投递的事件，构造期拒绝")
    void rejectsNonPositiveRetention() {
        assertThatThrownBy(() -> new OutboxPurgeWorker(outbox, time, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxPurgeWorker(outbox, time, Duration.ofDays(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
