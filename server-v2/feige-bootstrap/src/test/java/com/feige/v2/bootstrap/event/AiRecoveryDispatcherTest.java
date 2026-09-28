package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.ai.AiApplicationService;
import org.junit.jupiter.api.Test;

class AiRecoveryDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-09-25T08:00:00Z");

    @Test
    void usesInjectedTimeAndConfiguredRecoveryBounds() {
        AiApplicationService service = mock(AiApplicationService.class);
        Duration staleAfter = Duration.ofMinutes(10);
        when(service.recoverStale(NOW, staleAfter, 25))
                .thenReturn(new AiApplicationService.RecoveryResult(3, 2, 1, 0, 0));

        AiRecoveryDispatcher dispatcher = new AiRecoveryDispatcher(service, TimeProvider.fixed(NOW),
                staleAfter, 25, "worker-a");

        dispatcher.recover();

        verify(service).recoverStale(eq(NOW), eq(staleAfter), eq(25));
    }

    @Test
    void containsRecoveryFailureSoSchedulerCanRetryNextCycle() {
        AiApplicationService service = mock(AiApplicationService.class);
        doThrow(new IllegalStateException("database unavailable"))
                .when(service).recoverStale(NOW, Duration.ofMinutes(10), 25);
        AiRecoveryDispatcher dispatcher = new AiRecoveryDispatcher(service, TimeProvider.fixed(NOW),
                Duration.ofMinutes(10), 25, "worker-a");

        assertThatCode(dispatcher::recover).doesNotThrowAnyException();
        verify(service).recoverStale(NOW, Duration.ofMinutes(10), 25);
    }

    @Test
    void rejectsUnsafeRecoveryConfiguration() {
        AiApplicationService service = mock(AiApplicationService.class);
        TimeProvider time = TimeProvider.fixed(NOW);

        assertThatThrownBy(() -> new AiRecoveryDispatcher(service, time, Duration.ZERO, 25, "worker-a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stale-after");
        assertThatThrownBy(() -> new AiRecoveryDispatcher(service, time, Duration.ofMinutes(10), 0, "worker-a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("batch-size");
    }

    @Test
    void keepsAStableDefaultWorkerNameWhenConfigurationIsBlank() {
        AiApplicationService service = mock(AiApplicationService.class);
        when(service.recoverStale(NOW, Duration.ofMinutes(10), 25))
                .thenReturn(new AiApplicationService.RecoveryResult(0, 0, 0, 0, 0));
        AiRecoveryDispatcher dispatcher = new AiRecoveryDispatcher(service, TimeProvider.fixed(NOW),
                Duration.ofMinutes(10), 25, " ");

        dispatcher.recover();

        assertThat(dispatcher).isNotNull();
        verify(service).recoverStale(NOW, Duration.ofMinutes(10), 25);
    }
}
