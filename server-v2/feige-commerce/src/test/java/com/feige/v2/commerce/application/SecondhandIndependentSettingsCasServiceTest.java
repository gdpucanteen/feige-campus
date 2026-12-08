package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.commerce.port.SecondhandOrderOpenCasePort;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository;
import com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository;
import com.feige.v2.commerce.port.SecondhandTradeNodeSettingsRepository;
import com.feige.v2.commerce.port.SecondhandTradeTimingRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecondhandIndependentSettingsCasServiceTest {
    private static final Instant AT = Instant.parse("2026-11-25T02:00:00Z");
    private static final PublicId ACTOR = PublicId.random();

    @Test
    @DisplayName("三类设置的仓储 CAS=false 均映射 OPTIMISTIC_LOCK_CONFLICT，成功时透传 expectedVersion")
    void servicesSurfaceCasConflicts() {
        var payoutRepo = mock(SecondhandPayoutHoldSettingsRepository.class);
        when(payoutRepo.saveVersioned(anyLong(), any(), any(), any(), anyLong())).thenReturn(false);
        var payout = new SecondhandPayoutHoldService(payoutRepo, mock(SecondhandPayoutHoldRepository.class),
                mock(SecondhandOrderOpenCasePort.class));
        assertConflict(() -> payout.saveSettings(7, 3, ACTOR, AT, 4));

        var timingRepo = mock(SecondhandTradeTimingRepository.class);
        when(timingRepo.saveVersioned(anyLong(), any(), any(), any(), anyLong())).thenReturn(false);
        assertConflict(() -> new SecondhandTradeTimingService(timingRepo)
                .saveSettings(7, 48, 6, ACTOR, AT, 4));

        var nodeRepo = mock(SecondhandTradeNodeSettingsRepository.class);
        when(nodeRepo.saveVersioned(anyLong(), any(), any(), any(), anyLong())).thenReturn(false);
        assertConflict(() -> new SecondhandTradeNodeSettingsService(nodeRepo)
                .saveSettings(7, 15, 72, ACTOR, AT, 4));

        clearInvocations(payoutRepo, timingRepo, nodeRepo);
        when(payoutRepo.saveVersioned(anyLong(), any(), any(), any(), anyLong())).thenReturn(true);
        payout.saveSettings(7, 3, ACTOR, AT, 4);
        verify(payoutRepo).saveVersioned(eq(7L), eq(SecondhandPayoutHoldSettings.of(3)), eq(ACTOR), eq(AT), eq(4L));
        when(timingRepo.saveVersioned(anyLong(), any(), any(), any(), anyLong())).thenReturn(true);
        new SecondhandTradeTimingService(timingRepo).saveSettings(7, 48, 6, ACTOR, AT, 4);
        verify(timingRepo).saveVersioned(eq(7L), eq(SecondhandTradeTiming.of(48, 6)), eq(ACTOR), eq(AT), eq(4L));
        when(nodeRepo.saveVersioned(anyLong(), any(), any(), any(), anyLong())).thenReturn(true);
        new SecondhandTradeNodeSettingsService(nodeRepo).saveSettings(7, 15, 72, ACTOR, AT, 4);
        verify(nodeRepo).saveVersioned(eq(7L), eq(SecondhandTradeNodeSettings.of(15, 72)), eq(ACTOR), eq(AT), eq(4L));
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }
}
