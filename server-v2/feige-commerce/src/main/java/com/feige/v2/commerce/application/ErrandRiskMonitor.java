package com.feige.v2.commerce.application;

import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.RiskType;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ErrandRiskMonitor {
    private static final Set<ErrandSlaTaskKind> MONITORED = monitoredKinds();
    private final ErrandOrderRepository orders;
    private final ErrandRiskSignalRepository signals;
    private final ErrandSlaTaskService tasks;
    private final PublicId systemOperator;
    private final TimeProvider time;
    private final UnitOfWork transactions;

    public ErrandRiskMonitor(ErrandOrderRepository orders, ErrandRiskSignalRepository signals,
            ErrandSlaTaskService tasks, PublicId systemOperator, TimeProvider time, UnitOfWork transactions) {
        this.orders = Objects.requireNonNull(orders);
        this.signals = Objects.requireNonNull(signals);
        this.tasks = Objects.requireNonNull(tasks);
        this.systemOperator = Objects.requireNonNull(systemOperator);
        this.time = Objects.requireNonNull(time);
        this.transactions = Objects.requireNonNull(transactions);
    }

    private static Set<ErrandSlaTaskKind> monitoredKinds() {
        var kinds = EnumSet.noneOf(ErrandSlaTaskKind.class);
        for (var risk : RiskType.values()) kinds.add(ErrandSlaTaskKind.valueOf(risk.name()));
        return Set.copyOf(kinds);
    }

    public void reconcile(Candidate candidate) {
        long tenant = candidate.tenantId();
        var order = candidate.orderId();
        transactions.inTransaction(() -> {
            if (orders.findByIdInTenantForUpdate(order, tenant).isEmpty()) return null;
            var active = EnumSet.noneOf(ErrandSlaTaskKind.class);
            for (var signal : signals.signals(tenant, order, time.now())) {
                var kind = ErrandSlaTaskKind.valueOf(signal.type().name());
                active.add(kind);
                var row = tasks.openTask(tenant, order, kind, signal.layer(), signal.machineDeadline(),
                        null, systemOperator).task();
                if (signal.layer().rank() > row.layer().rank()) {
                    tasks.escalate(tenant, order, kind, signal.layer(), null);
                }
            }
            for (var task : tasks.openForOrders(tenant, List.of(order)).getOrDefault(order, List.of())) {
                if (systemOperator.equals(task.createdBy()) && MONITORED.contains(task.kind()) && !active.contains(task.kind())) {
                    tasks.cancel(tenant, task.id(), "系统复核风险已解除", systemOperator);
                }
            }
            return null;
        });
    }
}