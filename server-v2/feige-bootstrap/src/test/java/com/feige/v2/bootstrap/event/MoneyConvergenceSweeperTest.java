package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link MoneyConvergenceSweeper}：两条收敛扫描各自执行，单条失败不拖停另一条。 */
@DisplayName("资金收敛扫描")
class MoneyConvergenceSweeperTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    private final RefundApplicationService refunds = mock(RefundApplicationService.class);
    private final PaymentApplicationService payments = mock(PaymentApplicationService.class);
    private final MoneyConvergenceSweeper sweeper = new MoneyConvergenceSweeper(
            refunds, payments, TimeProvider.fixed(NOW), Duration.ofMinutes(10), 50);

    @Test
    @DisplayName("按阈值扫描退款 PROCESSING 与过期支付，各自使用同一批次上限")
    void sweepsBothSurfaces() {
        when(refunds.requeueStuckQueries(NOW.minus(Duration.ofMinutes(10)), 50)).thenReturn(1);
        when(payments.requeueExpiredCloseJobs(NOW, 50)).thenReturn(2);

        sweeper.sweep();

        verify(refunds).requeueStuckQueries(NOW.minus(Duration.ofMinutes(10)), 50);
        verify(payments).requeueExpiredCloseJobs(NOW, 50);
    }

    @Test
    @DisplayName("退款扫描抛异常时，关单扫描仍执行（单条失败不拖停另一条）")
    void refundFailureDoesNotStopPaymentSweep() {
        when(refunds.requeueStuckQueries(any(Instant.class), eq(50)))
                .thenThrow(new IllegalStateException("db down"));

        sweeper.sweep();

        verify(payments).requeueExpiredCloseJobs(NOW, 50);
    }
}
