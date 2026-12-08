package com.feige.v2.bootstrap.event;

import com.feige.v2.commerce.application.ErrandRiskMonitor;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import static com.feige.v2.commerce.port.TimeoutFailureLedger.AggregateType.ERRAND_ORDER;

public final class ErrandRiskSweepWorker {
    private static final Logger log = LoggerFactory.getLogger(ErrandRiskSweepWorker.class);
    private static final String KIND = "ERRAND_RISK_RECONCILE";
    private final ErrandRiskSignalRepository signals;
    private final ErrandRiskMonitor monitor;
    private final TimeoutFailureLedger ledger;
    private final TimeoutFailureLedger.Policy policy;
    private final TimeProvider time;
    private final int batchSize;
    private String cursor;

    public ErrandRiskSweepWorker(ErrandRiskSignalRepository signals, ErrandRiskMonitor monitor,
            TimeoutFailureLedger ledger, TimeoutFailureLedger.Policy policy, TimeProvider time, int batchSize) {
        this.signals = Objects.requireNonNull(signals);
        this.monitor = Objects.requireNonNull(monitor);
        this.ledger = Objects.requireNonNull(ledger);
        this.policy = Objects.requireNonNull(policy);
        this.time = Objects.requireNonNull(time);
        if (batchSize < 1 || batchSize > 200) throw new IllegalArgumentException("batchSize must be 1..200");
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.timeout.poll-interval:30s}")
    public synchronized void tick() {
        try {
            for (int page = 0; page < 10; page++) {
                var batch = signals.candidates(cursor, batchSize);
                var ids = batch.items().stream().map(Candidate::orderId).toList();
                var waiting = ledger.notDue(KIND, ERRAND_ORDER, ids, time.now());
                for (var order : batch.items()) {
                    if (!waiting.contains(order.orderId())) reconcile(order);
                }
                if (!batch.hasMore()) {
                    cursor = null;
                    return;
                }
                var next = batch.nextCursor();
                if (next == null || next.isBlank() || next.equals(cursor)) throw new IllegalStateException("cursor did not advance");
                cursor = next;
            }
        } catch (RuntimeException failure) {
            log.error("kind={} outcome=page_failed", KIND, failure);
        }
    }

    private void reconcile(Candidate order) {
        try {
            monitor.reconcile(order);
        } catch (RuntimeException failure) {
            log.error("kind={} outcome=reconcile_failed", KIND, failure);
            var code = failure instanceof V2Exception domain ? domain.errorCode().name() : null;
            try {
                ledger.recordFailure(new TimeoutFailureLedger.Failure(KIND, ERRAND_ORDER, order.orderId(),
                        failure.getClass().getSimpleName(), code, failure.getMessage(), time.now()), policy);
            } catch (RuntimeException ledgerFailure) {
                log.error("kind={} outcome=record_failed", KIND, ledgerFailure);
            }
            return;
        }
        try {
            ledger.clear(KIND, ERRAND_ORDER, order.orderId());
        } catch (RuntimeException failure) {
            log.error("kind={} outcome=clear_failed", KIND, failure);
        }
    }
}