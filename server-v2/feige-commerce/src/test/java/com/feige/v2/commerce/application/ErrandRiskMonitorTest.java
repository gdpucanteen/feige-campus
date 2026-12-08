package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ErrandRiskMonitorTest {
    private final ErrandOrderRepository orders = mock(ErrandOrderRepository.class);
    private final ErrandRiskSignalRepository signals = mock(ErrandRiskSignalRepository.class);
    private final ErrandSlaTaskService tasks = mock(ErrandSlaTaskService.class);
    private final Candidate candidate = new Candidate(81, PublicId.random());
    private final ErrandRiskMonitor monitor = new ErrandRiskMonitor(orders, signals, tasks,
            PublicId.random(), TimeProvider.fixed(Instant.EPOCH), UnitOfWork.passthrough());

    @Test void missingOrderSkipsAllProjectionAndTaskWork() {
        when(orders.findByIdInTenantForUpdate(candidate.orderId(), 81)).thenReturn(Optional.empty());
        monitor.reconcile(candidate);
        verify(orders).findByIdInTenantForUpdate(candidate.orderId(), 81);
        verifyNoInteractions(signals, tasks);
    }

    @Test void projectionFailureAfterLockNeverCancelsTasks() {
        when(orders.findByIdInTenantForUpdate(candidate.orderId(), 81)).thenReturn(Optional.of(mock(ErrandOrder.class)));
        when(signals.signals(81, candidate.orderId(), Instant.EPOCH)).thenThrow(new IllegalStateException("query failed"));
        assertThatThrownBy(() -> monitor.reconcile(candidate)).isInstanceOf(IllegalStateException.class);
        var order = inOrder(orders, signals);
        order.verify(orders).findByIdInTenantForUpdate(candidate.orderId(), 81);
        order.verify(signals).signals(81, candidate.orderId(), Instant.EPOCH);
        verifyNoInteractions(tasks);
    }
}