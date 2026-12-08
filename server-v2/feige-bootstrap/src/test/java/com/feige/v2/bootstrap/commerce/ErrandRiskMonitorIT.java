package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.commerce.application.ErrandRiskMonitor;
import com.feige.v2.commerce.application.ErrandSlaTaskService;
import com.feige.v2.commerce.application.ErrandSlaTaskService.Handling;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.*;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ErrandRiskMonitorIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test void durableRiskCreatesEscalatesReopensAndResolvesOnlyMachineRounds() throws Exception {
        try (var source = (com.zaxxer.hikari.HikariDataSource) V2TestSchemas.pooledDataSource(MYSQL)) {
            V2TestSchemas.migrate(source);
            var dsl = V2TestSchemas.transactionalDsl(source);
            var orders = new JooqErrandOrderRepository(dsl);
            var repository = new JooqErrandSlaTaskRepository(dsl);
            var signals = new JooqErrandRiskSignalRepository(dsl, Duration.ofMinutes(10));
            var tx = new JooqUnitOfWork(dsl);
            var order = PublicId.random();
            var key = UuidBytes.toBytes(order.uuid());
            var paid = LocalDateTime.parse("2026-10-01T10:00:00.123456");
            var due = paid.plusMinutes(10).toInstant(ZoneOffset.UTC);
            var time = TimeProvider.mutable(due.minusSeconds(60));
            var tasks = new ErrandSlaTaskService(repository, new JooqErrandRiskAppealRepository(dsl), time, tx);
            var system = PublicId.random();
            var admin = PublicId.random();
            var monitor = new ErrandRiskMonitor(orders, signals, tasks, system, time, tx);
            var candidate = new Candidate(9123, order);
            dsl.execute("""
                    insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                        distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                        refunded_minor,currency,pickup_point,deliver_to_point,order_state,payment_state,
                        payer_account_id,holding_account_id,settlement_state,paid_at,accept_window_minutes,version,created_at,updated_at)
                    values (?,9123,?,?,?,1,800,?,?,'DELIVERY',100,100,0,'CNY','a','b','PAID','PAID',
                        ?,?,'NOT_SETTLED',?,10,1,?,?)
                    """, key, order.value(), key, key, paid, paid.plusHours(4), key, key, paid, paid, paid);
            assertThatThrownBy(() -> monitor.reconcile(new Candidate(9124, order))).isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
            assertThat(tasks.listOpen(9124, null, null)).isEmpty();
            var start = new CyclicBarrier(2);
            Callable<Void> sweep = () -> {
                start.await(10, TimeUnit.SECONDS);
                monitor.reconcile(candidate);
                return null;
            };
            try (var workers = Executors.newFixedThreadPool(2)) {
                var left = workers.submit(sweep);
                var right = workers.submit(sweep);
                left.get(20, TimeUnit.SECONDS);
                right.get(20, TimeUnit.SECONDS);
            }
            var open = tasks.listOpen(9123, null, null);
            assertThat(open).hasSize(1);
            var first = open.getFirst();
            assertThat(first.layer()).isEqualTo(ErrandSlaLayer.WARN);
            tasks.handle(9123, first.id(), admin, 1, Handling.CLAIM, "claim", null, null);
            tasks.handle(9123, first.id(), admin, 2, Handling.FOLLOW_UP, "call back", null, due.plusSeconds(90));
            time.set(due);
            monitor.reconcile(candidate);
            var escalated = tasks.requireTask(9123, first.id());
            assertThat(escalated.layer()).isEqualTo(ErrandSlaLayer.BREACH);
            assertThat(escalated.dueAt()).isEqualTo(due);
            assertThat(escalated.nextFollowUpAt()).isEqualTo(due.plusSeconds(90));
            assertThat(escalated.owner()).isEqualTo(admin);
            monitor.reconcile(candidate);
            assertThat(tasks.requireTask(9123, first.id())).isEqualTo(escalated);
            var closed = tasks.handle(9123, first.id(), admin, escalated.rowVersion(), Handling.CLOSE, "reviewed", null, null);
            var restarted = new ErrandRiskMonitor(orders, signals, tasks, system, time, tx);
            restarted.reconcile(candidate);
            var next = tasks.listOpen(9123, null, null).getFirst();
            assertThat(next.id()).isNotEqualTo(first.id());
            var claimed = tasks.handle(9123, next.id(), admin, 1, Handling.CLAIM, "assigned", null, null);
            tasks.handle(9123, next.id(), admin, 2, Handling.FOLLOW_UP, "callback", null, due.plusSeconds(360));
            assertThat(tasks.requireTask(9123, first.id())).isEqualTo(closed);
            var human = tasks.openTask(9123, order, ErrandSlaTaskKind.PICKUP_OVERDUE, ErrandSlaLayer.WARN,
                    due, admin, admin).task();
            tasks.openTask(9123, order, ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN, due, null, system);
            dsl.execute("update errand_order set auto_completion_block_reason='MANUAL_HOLD' where id=?", key);
            restarted.reconcile(candidate);
            assertThat(tasks.listOpen(9123, null, null)).hasSize(4);
            dsl.execute("update errand_order set order_state='ACCEPTED',rider_id=?,accepted_at=? where id=?", key, paid, key);
            assertThatThrownBy(() -> tx.inTransaction(() -> {
                restarted.reconcile(candidate);
                throw new IllegalStateException("abort");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(tasks.requireTask(9123, next.id()).status().name()).isEqualTo("OPEN");
            restarted.reconcile(candidate);
            var cancelled = tasks.requireTask(9123, next.id());
            assertThat(cancelled.result()).isEqualTo("系统复核风险已解除");
            assertThat(cancelled.owner()).isEqualTo(admin);
            assertThat(cancelled.firstRespondedAt()).isEqualTo(claimed.firstRespondedAt());
            assertThat(cancelled.nextFollowUpAt()).isEqualTo(due.plusSeconds(360));
            assertThat(tasks.requireTask(9123, next.id()).status().name()).isEqualTo("CANCELLED");
            assertThat(tasks.requireTask(9123, human.id()).status().name()).isEqualTo("OPEN");
            assertThat(tasks.listOpen(9123, null, null)).extracting(row -> row.kind().name())
                    .containsExactlyInAnyOrder("CUSTOM", "AUTO_COMPLETE_BLOCK", "PICKUP_OVERDUE");
            assertThat(dsl.fetchValue("select auto_completion_block_reason from errand_order where id=?", key))
                    .isEqualTo("MANUAL_HOLD");

            // A replay refreshes command activity while the order still awaits a refund receipt.
            dsl.execute("update errand_order set order_state='CANCELLED',close_kind='ADMIN_CANCEL',cancelled_at=?,payment_state='REFUND_REQUESTED',pending_refund_ticket=? where id=?",
                    paid, key, key);
            String event = order.value() + ":ESCROW_REFUND:" + order.value();
            var queue = new JooqSettlementCommandQueue(dsl, time, Duration.ofMinutes(2), 3);
            time.set(paid.toInstant(ZoneOffset.UTC));
            var command = new com.feige.v2.contracts.money.SettlementCommand(event,
                    com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_REFUND,
                    order, "ERRAND_ORDER", 9123L, order, order, com.feige.v2.kernel.money.Money.ofCnyMinor(100),
                    time.now(), null);
            queue.submit(command);
            restarted.reconcile(candidate);
            assertThat(tasks.listOpen(9123, null, ErrandSlaTaskKind.REFUND_UNCONFIRMED)).isEmpty();
            time.set(due);
            restarted.reconcile(candidate);
            var refund = tasks.listOpen(9123, null, ErrandSlaTaskKind.REFUND_UNCONFIRMED).getFirst();
            assertThat(refund.dueAt()).isEqualTo(due);
            assertThat(queue.markRejected(event, "temporary refusal")).isTrue();
            time.advance(Duration.ofHours(6));
            queue.submit(command);
            restarted.reconcile(candidate);
            assertThat(tasks.requireTask(9123, refund.id()).status().name()).isEqualTo("OPEN");
            assertThat(tasks.requireTask(9123, refund.id()).dueAt()).isEqualTo(due);
            assertThat(queue.markApplied(event)).isTrue();
            restarted.reconcile(candidate);
            assertThat(tasks.requireTask(9123, refund.id()).status().name()).isEqualTo("OPEN");
            dsl.execute("update errand_order set payment_state='REFUNDED_FULL',refunded_minor=paid_minor,pending_refund_ticket=null where id=?", key);
            restarted.reconcile(candidate);
            assertThat(tasks.requireTask(9123, refund.id()).status().name()).isEqualTo("CANCELLED");

            // 人工任务先于真实拒绝：监测复用人工 OPEN，关闭后也不能抹掉同票的机器事实。
            var secondTicket = PublicId.random();
            dsl.execute("update errand_order set payment_state='REFUND_REQUESTED',refunded_minor=0,pending_refund_ticket=? where id=?",
                    UuidBytes.toBytes(secondTicket.uuid()), key);
            var secondEvent = order.value() + ":ESCROW_REFUND:" + secondTicket.value();
            var secondCommand = new com.feige.v2.contracts.money.SettlementCommand(secondEvent,
                    command.kind(), order, command.aggregateType(), 9123L, order, order, command.amount(), time.now(), null);
            queue.submit(secondCommand);
            var manualRefund = tasks.openTask(9123, order, ErrandSlaTaskKind.REFUND_UNCONFIRMED,
                    ErrandSlaLayer.BREACH, time.now().minusSeconds(1), admin, admin).task();
            assertThat(signals.signals(9123, order, time.now())).noneMatch(signal ->
                    signal.type().name().equals("REFUND_UNCONFIRMED"));
            time.advance(Duration.ofSeconds(60));
            var rejectedAt = time.now();
            queue.markRejected(secondEvent, "early rejection");
            restarted.reconcile(candidate);
            assertThat(tasks.listOpen(9123, null, ErrandSlaTaskKind.REFUND_UNCONFIRMED))
                    .extracting(row -> row.id()).containsExactly(manualRefund.id());
            var currentManual = tasks.requireTask(9123, manualRefund.id());
            tasks.handle(9123, manualRefund.id(), admin, currentManual.rowVersion(), Handling.CLOSE,
                    "contacted finance; awaiting receipt", null, null);
            time.advance(Duration.ofSeconds(60));
            queue.submit(secondCommand);
            restarted.reconcile(candidate);
            var renewed = tasks.listOpen(9123, null, ErrandSlaTaskKind.REFUND_UNCONFIRMED).getFirst();
            assertThat(renewed.id()).isNotEqualTo(manualRefund.id());
            assertThat(renewed.createdBy()).isEqualTo(system);
            assertThat(renewed.dueAt()).isEqualTo(rejectedAt);
            assertThat(tasks.requireTask(9123, manualRefund.id()).result())
                    .isEqualTo("contacted finance; awaiting receipt");
            queue.markApplied(secondEvent);
            restarted.reconcile(candidate);
            assertThat(tasks.requireTask(9123, renewed.id()).status().name()).isEqualTo("OPEN");
            dsl.execute("update errand_order set payment_state='REFUNDED_FULL',refunded_minor=paid_minor,pending_refund_ticket=null where id=?", key);
            restarted.reconcile(candidate);
            assertThat(tasks.requireTask(9123, renewed.id()).status().name()).isEqualTo("CANCELLED");
        }
    }
}
