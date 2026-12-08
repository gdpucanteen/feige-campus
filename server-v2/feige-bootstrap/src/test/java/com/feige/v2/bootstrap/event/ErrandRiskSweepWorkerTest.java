package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.feige.v2.commerce.application.ErrandRiskMonitor;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ErrandRiskSweepWorkerTest {
    private final ErrandRiskSignalRepository signals = mock(ErrandRiskSignalRepository.class);
    private final ErrandRiskMonitor monitor = mock(ErrandRiskMonitor.class);
    private final TimeoutFailureLedger ledger = mock(TimeoutFailureLedger.class);
    private final TimeProvider time = TimeProvider.fixed(Instant.EPOCH);
    private final TimeoutFailureLedger.Policy policy = new TimeoutFailureLedger.Policy(3, Duration.ofMinutes(1), Duration.ofHours(1));

    private ErrandRiskSweepWorker worker() {
        return new ErrandRiskSweepWorker(signals, monitor, ledger, policy, time, 3);
    }

    @Test void continuesPastTenPagesResumesFailedPageAndRestartsFromHead() {
        var starts = new ArrayList<Integer>();
        when(signals.candidates(nullable(String.class), eq(3))).thenAnswer(invocation -> {
            String cursor = invocation.getArgument(0);
            int page = cursor == null ? 0 : Integer.parseInt(cursor);
            starts.add(page);
            if (page == 10 && Collections.frequency(starts, 10) == 1) throw new IllegalStateException("read");
            return CursorPage.of(List.of(new Candidate(1, PublicId.random())), page == 12 ? null : String.valueOf(page + 1));
        });
        var worker = worker();
        worker.tick();
        assertThat(starts).containsExactly(0,1,2,3,4,5,6,7,8,9);
        worker.tick();
        worker.tick();
        assertThat(starts).endsWith(10,10,11,12);
        worker.tick();
        worker().tick();
        assertThat(Collections.frequency(starts, 0)).isEqualTo(3);
    }

    @Test void honorsBackoffAndProcessesOtherOrdersEvenIfFailureRecordingBreaks() {
        var waiting = new Candidate(1, PublicId.random());
        var failing = new Candidate(1, PublicId.random());
        var good = new Candidate(1, PublicId.random());
        when(signals.candidates(null, 3)).thenReturn(CursorPage.of(List.of(waiting, failing, good), null));
        when(ledger.notDue(anyString(), any(), any(), any())).thenReturn(Set.of(waiting.orderId()));
        doThrow(new IllegalStateException("read")).when(monitor).reconcile(failing);
        when(ledger.recordFailure(any(), eq(policy))).thenThrow(new IllegalStateException("ledger"));
        worker().tick();
        verify(monitor, never()).reconcile(waiting);
        verify(ledger).recordFailure(argThat(f -> f.aggregateId().equals(failing.orderId())), eq(policy));
        verify(monitor).reconcile(good);
        verify(ledger).clear("ERRAND_RISK_RECONCILE", TimeoutFailureLedger.AggregateType.ERRAND_ORDER, good.orderId());
    }
}