package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ErrandRiskSignalRepositoryIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test void acceptanceUsesFrozenDeadlineAndTenant() {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var dsl = org.jooq.impl.DSL.using(source, org.jooq.SQLDialect.MYSQL);
        var order = PublicId.random();
        var key = UuidBytes.toBytes(order.uuid());
        var paid = LocalDateTime.parse("2026-10-01T10:00:00.123456");
        dsl.execute("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                    distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                    refunded_minor,currency,pickup_point,deliver_to_point,order_state,payment_state,
                    settlement_state,paid_at,accept_window_minutes,version,created_at,updated_at)
                values (?,9123,?,?,?,1,800,?,?,'DELIVERY',100,100,0,'CNY','a','b','PAID','PAID',
                    'NOT_SETTLED',?,10,1,?,?)
                """, key, order.value(), key, key, paid, paid.plusHours(4), paid, paid, paid);
        var repository = new JooqErrandRiskSignalRepository(dsl, java.time.Duration.ofMinutes(10));
        var due = paid.plusMinutes(10).toInstant(java.time.ZoneOffset.UTC);
        assertThat(repository.signals(9123, order, due.minusSeconds(60).minusNanos(1000))).isEmpty();
        var warning = repository.signals(9123, order, due.minusSeconds(60));
        assertThat(warning).singleElement().satisfies(signal -> {
            assertThat(signal.type().name()).isEqualTo("ACCEPT_DUE_SOON");
            assertThat(signal.layer().name()).isEqualTo("WARN");
            assertThat(signal.machineDeadline()).isEqualTo(due);
        });
        assertThat(repository.signals(9123, order, due)).singleElement()
                .satisfies(signal -> assertThat(signal.layer().name()).isEqualTo("BREACH"));
        assertThat(repository.signals(9124, order, due)).isEmpty();
        assertThat(dsl.fetchCount(org.jooq.impl.DSL.table("errand_order"),
                repository.activeRiskCondition(due))) .isEqualTo(1);
        var at = paid.plusHours(4).toInstant(java.time.ZoneOffset.UTC);
        java.util.function.Function<java.time.Instant, java.util.List<String>> types = tick ->
                repository.signals(9123, order, tick).stream().map(signal -> signal.type().name()).toList();
        dsl.execute("update errand_order set rider_id=?,order_state='ACCEPTED',accepted_at=? where id=?",key,paid,key);
        assertThat(types.apply(at)).containsExactly("PICKUP_OVERDUE");
        dsl.execute("""
                insert into errand_handoff(id,tenant_id,order_id,from_rider,to_rider,stage,status,from_confirmed_at,
                   created_by,created_at,updated_at) values (?,9123,?,?,?,'ACCEPTED','OFFERED',?,?,?,?)
                """,key,key,key,UuidBytes.toBytes(PublicId.random().uuid()),paid,key,paid,paid);
        assertThat(types.apply(due)).isEmpty();
        dsl.execute("update errand_handoff set stage='PICKED_UP',tenant_id=9124 where id=?",key);
        assertThat(types.apply(due)).isEmpty();
        dsl.execute("update errand_handoff set tenant_id=9123 where id=?",key);
        assertThat(types.apply(due)).containsExactly("HANDOFF_INTERRUPTED");
        dsl.execute("update errand_handoff set stage='ACCEPTED',from_rider=to_rider where id=?",key);
        assertThat(types.apply(due)).containsExactly("HANDOFF_INTERRUPTED");
        dsl.execute("update errand_handoff set from_rider=? where id=?",key,key);
        assertThat(types.apply(due)).isEmpty();
        assertThat(types.apply(at)).containsExactly("PICKUP_OVERDUE","HANDOFF_INTERRUPTED");
        dsl.execute("update errand_order set order_state='PICKED_UP',picked_up_at=? where id=?",paid,key);
        assertThat(types.apply(at)).containsExactly("DELIVERY_OVERDUE","HANDOFF_INTERRUPTED");
        dsl.execute("update errand_handoff set status='CANCELLED' where id=?", key);
        assertThat(types.apply(at.minusNanos(1000))).isEmpty();

        dsl.execute("update errand_order set order_state='UNPAID',payment_state='UNPAID',paid_at=null,rider_id=null where id=?",key);
        assertThat(types.apply(at)).isEmpty();
        var clockAtExpiry = com.feige.v2.kernel.time.TimeProvider.mutable(at);
        var payments = new com.feige.v2.infrastructure.db.money.JooqPaymentOrderRepository(dsl,
                new com.feige.v2.kernel.pagination.CursorCodec(new byte[32], java.time.Duration.ofMinutes(10)),clockAtExpiry);
        var payment = com.feige.v2.money.domain.payment.PaymentOrder.create(order,9123,order,order,order,"IT",
                com.feige.v2.money.domain.payment.PaymentChannel.WECHAT,com.feige.v2.kernel.money.Money.ofCnyMinor(100),
                java.time.Duration.ofHours(4),paid.toInstant(java.time.ZoneOffset.UTC),null,"ERRAND",order,null);
        payments.insert(payment);
        assertThat(types.apply(at.minusNanos(1000))).isEmpty();
        assertThat(types.apply(at)).as("production payment writer is visible at expiry").containsExactly("PAYMENT_UNCONFIRMED");
        dsl.execute("update payment_order set state='AUTHORIZED',business_type='ERRAND',business_id=? where id=?",key,key);
        dsl.execute("update payment_order set tenant_id=9124 where id=?",key);
        assertThat(types.apply(at)).isEmpty();
        dsl.execute("update payment_order set tenant_id=9123,biz_type='SECONDHAND' where id=?",key);
        assertThat(types.apply(at)).isEmpty();
        dsl.execute("update payment_order set biz_type='ERRAND',biz_id=uuid_to_bin(uuid()) where id=?",key);
        assertThat(types.apply(at)).isEmpty();
        dsl.execute("update payment_order set biz_id=? where id=?",key,key);
        assertThat(types.apply(at)).containsExactly("PAYMENT_UNCONFIRMED");
        dsl.execute("update payment_order set state='PAID',paid_at=? where id=?",paid,key);
        assertThat(types.apply(due)).containsExactly("PAYMENT_UNCONFIRMED");
        // A closed order falls outside ACTIVE, so candidacy here depends on its linked payment.
        dsl.execute("update errand_order set order_state='CANCELLED',close_kind='USER_CANCEL',paid_minor=0,accepted_at=null,picked_up_at=null,cancelled_at=? where id=?",paid,key);
        var paymentCandidate = new com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate(9123,order);
        assertThat(repository.candidates(null,50).items()).contains(paymentCandidate);
        var orders = new com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository(dsl,repository);
        assertThat(orders.findRescueQueue(9123,null,null,50,at,java.time.Duration.ofMinutes(10)).items())
                .extracting(row -> row.orderId()).contains(order);
        var tx = new com.feige.v2.infrastructure.db.JooqUnitOfWork(dsl);
        var tasks = new com.feige.v2.commerce.application.ErrandSlaTaskService(
                new com.feige.v2.infrastructure.db.commerce.JooqErrandSlaTaskRepository(dsl),
                new com.feige.v2.infrastructure.db.commerce.JooqErrandRiskAppealRepository(dsl),clockAtExpiry,tx);
        var monitor = new com.feige.v2.commerce.application.ErrandRiskMonitor(orders,repository,tasks,order,clockAtExpiry,tx);
        monitor.reconcile(paymentCandidate);
        assertThat(tasks.openForOrders(9123,java.util.List.of(order)).get(order)).singleElement()
                .satisfies(row -> assertThat(row.kind().name()).isEqualTo("PAYMENT_UNCONFIRMED"));
        dsl.execute("update errand_order set order_state='UNPAID',close_kind=null where id=?",key);
        tasks.cancel(9123,tasks.openForOrders(9123,java.util.List.of(order)).get(order).getFirst().id(),"test payment reviewed",order);
        dsl.execute("update errand_order set payment_state='PAID',source_kind='SECONDHAND_ORDER',source_order_id=? where id=?",key,key);
        assertThat(types.apply(at)).containsExactly("SOURCE_ABNORMAL");
        dsl.execute("""
                insert into secondhand_order(id,tenant_id,order_no,listing_id,buyer_id,seller_id,item_title,
                    amount_minor,currency,order_state,payment_state,shipping_state,escrow_state,settlement_state,
                    refunded_minor,version,created_at,updated_at)
                values (?,9123,?,?,?,?,'fixture',100,'CNY','COMPLETED','PAID','NOT_SHIPPED','NONE',
                    'NOT_SETTLED',0,1,?,?)
                """,key,order.value(),key,key,key,paid,paid);
        assertThat(types.apply(at)).isEmpty();
        dsl.execute("update secondhand_order set tenant_id=9124 where id=?",key);
        assertThat(types.apply(at)).containsExactly("SOURCE_ABNORMAL");
        dsl.execute("update secondhand_order set tenant_id=9123 where id=?",key);
        dsl.execute("update secondhand_order set order_state='CLOSED' where id=?",key);
        assertThat(types.apply(at)).containsExactly("SOURCE_ABNORMAL");
        dsl.execute("update errand_order set order_state='CANCELLED',cancelled_at=?,payment_state='REFUND_REQUESTED',pending_refund_ticket=? where id=?",paid,key,key);
        assertThat(types.apply(due.minusNanos(1000))).isEmpty();
        assertThat(types.apply(due)).containsExactly("REFUND_UNCONFIRMED");
        var missing = repository.signals(9123, order, due).getFirst();
        assertThat(missing.factState()).isEqualTo("COMMAND_MISSING");
        var clock = com.feige.v2.kernel.time.TimeProvider.mutable(paid.toInstant(java.time.ZoneOffset.UTC));
        var queue = new com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue(
                dsl, clock, java.time.Duration.ofMinutes(2), 3);
        String event = order.value() + ":ESCROW_REFUND:" + order.value();
        var command = new com.feige.v2.contracts.money.SettlementCommand(event,
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_REFUND,
                order, "ERRAND_ORDER", 9123L, order, order,
                com.feige.v2.kernel.money.Money.ofCnyMinor(100), clock.now(), null);
        assertThat(queue.submit(command).name()).isEqualTo("ACCEPTED");
        assertThat(types.apply(due.minusNanos(1000))).isEmpty();
        assertThat(repository.signals(9123, order, due).getFirst().factState()).isEqualTo("PENDING");
        dsl.execute("""
                insert into errand_sla_task(id,tenant_id,order_id,kind,layer,status,result,due_at,created_by,created_at,updated_at)
                values (?,9123,?,'REFUND_UNCONFIRMED','BREACH','DONE','manual check',?,?,?,?)
                """,UuidBytes.toBytes(PublicId.random().uuid()),key,paid.plusMinutes(1),key,paid.plusMinutes(1),paid.plusMinutes(1));
        assertThat(types.apply(clock.now().plusSeconds(120))).as("manual dueAt cannot activate PENDING").isEmpty();
        assertThat(queue.markRejected(event, "command refused")).isTrue();
        assertThat(types.apply(due.minusNanos(1000))).containsExactly("REFUND_UNCONFIRMED");
        assertThat(repository.signals(9123, order, due).getFirst().factState()).isEqualTo("REJECTED");
        dsl.execute("update commerce_settlement_command set tenant_id=9124 where business_event_id=?",event);
        assertThat(repository.signals(9123, order, due).getFirst().factState()).isEqualTo("COMMAND_MISSING");
        dsl.execute("update commerce_settlement_command set tenant_id=9123 where business_event_id=?",event);
        var taskKey = UuidBytes.toBytes(PublicId.random().uuid());
        dsl.execute("""
                insert into errand_sla_task(id,tenant_id,order_id,kind,layer,status,result,due_at,created_by,created_at,updated_at)
                values (?,9123,?,'REFUND_UNCONFIRMED','BREACH','DONE','contacted finance',?,?,?,?)
                """, taskKey,key,paid,key,paid,paid);
        clock.advance(java.time.Duration.ofMinutes(1));
        queue.submit(command);
        var retry = repository.signals(9123, order, clock.now());
        assertThat(retry).as("同工单人工已关闭，真实回执仍未返回").singleElement().satisfies(signal -> {
            assertThat(signal.factState()).isEqualTo("PENDING");
            assertThat(signal.factUpdatedAt()).isEqualTo(clock.now());
            assertThat(signal.machineDeadline()).isEqualTo(paid.toInstant(java.time.ZoneOffset.UTC));
        });
        var anotherTicket = PublicId.random();
        dsl.execute("update errand_order set pending_refund_ticket=? where id=?",UuidBytes.toBytes(anotherTicket.uuid()),key);
        var otherCommand = new com.feige.v2.contracts.money.SettlementCommand(order.value()+":ESCROW_REFUND:"+anotherTicket.value(),
                command.kind(),order,command.aggregateType(),9123L,order,order,command.amount(),command.requestedAt(),null);
        // A later ticket on a long-completed order has its own window, including after command loss.
        dsl.execute("update errand_order set completed_at=?,cancelled_at=null where id=?", paid.minusDays(5),key);
        queue.submit(otherCommand);
        dsl.execute("delete from commerce_settlement_command where business_event_id=?", otherCommand.businessEventId());
        assertThat(repository.signals(9123,order,clock.now())).isEmpty();
        assertThat(repository.signals(9123,order,due)).singleElement().satisfies(signal -> {
            assertThat(signal.factState()).isEqualTo("COMMAND_MISSING");
            assertThat(signal.machineDeadline()).isEqualTo(due);
        });
        queue.submit(otherCommand);
        assertThat(repository.signals(9123,order,clock.now())).isEmpty();
        // Legacy missing commands keep an observation time; a later reconstruction cannot reset it.
        dsl.execute("delete from commerce_settlement_command where business_event_id=?", otherCommand.businessEventId());
        dsl.execute("update errand_refund_clock set requested_at=null,observed_at=? where business_event_id=?",
                paid.plusMinutes(1),otherCommand.businessEventId());
        assertThat(repository.signals(9123,order,clock.now())).singleElement().satisfies(signal -> {
            assertThat(signal.machineDeadline()).isNull();
            assertThat(signal.factState()).isEqualTo("COMMAND_MISSING");
        });
        queue.submit(otherCommand);
        assertThat(repository.signals(9123,order,clock.now())).singleElement().satisfies(signal -> {
            assertThat(signal.machineDeadline()).isNull();
            assertThat(signal.factState()).isEqualTo("PENDING");
        });
        dsl.execute("update errand_order set pending_refund_ticket=? where id=?",key,key);
        var retryDue = clock.now().plusSeconds(600);
        assertThat(queue.markApplied(event)).isTrue();
        var awaitingWriteback = repository.signals(9123,order,retryDue).getFirst();
        assertThat(awaitingWriteback.factState()).isEqualTo("APPLIED");
        dsl.execute("update errand_order set payment_state='REFUNDED_FULL',pending_refund_ticket=null,auto_completion_block_reason='MANUAL_HOLD' where id=?",key);
        assertThat(types.apply(at)).containsExactly("AUTO_COMPLETE_BLOCK");
        dsl.execute("""
                insert into errand_dispute(id,tenant_id,order_id,kind,category,description,opened_by,opened_at,status,updated_at)
                values (?,9123,?,'POST_SALE','OTHER','dispute',?,?,'OPEN',?)
                """,key,key,key,paid,paid);
        dsl.execute("update errand_dispute set tenant_id=9124 where id=?",key);
        assertThat(types.apply(at)).containsExactly("AUTO_COMPLETE_BLOCK");
        dsl.execute("update errand_dispute set tenant_id=9123 where id=?",key);
        assertThat(types.apply(at)).containsExactly("DISPUTE_OPEN","AUTO_COMPLETE_BLOCK");
        dsl.execute("update errand_order set auto_completion_block_reason='NONE' where id=?",key);
        dsl.execute("update errand_dispute set status='RESOLVED' where id=?",key);
        assertThat(types.apply(at)).isEmpty();
        assertThat(repository.candidates(null,1).items()).isEmpty();
        dsl.execute("""
                insert into errand_sla_task(id,tenant_id,order_id,kind,layer,status,created_by,created_at,updated_at)
                values (?,9123,?,'CUSTOM','WARN','OPEN',?,?,?)
                """,key,key,key,paid,paid);
        dsl.execute("update errand_sla_task set tenant_id=9124 where id=?",key);
        assertThat(repository.candidates(null,1).items()).isEmpty();
        dsl.execute("update errand_sla_task set tenant_id=9123 where id=?",key);
        var other = PublicId.random();
        var otherKey = UuidBytes.toBytes(other.uuid());
        dsl.execute("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                    distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                    refunded_minor,currency,pickup_point,deliver_to_point,order_state,payment_state,
                    settlement_state,version,created_at,updated_at)
                values (?,9124,?,?,?,1,800,?,?,'DELIVERY',100,0,0,'CNY','a','b','UNPAID','UNPAID',
                    'NOT_SETTLED',1,?,?)
                """, otherKey,other.value(),key,key,paid,paid,paid,paid);
        var first = repository.candidates(null,1);
        var last = repository.candidates(first.nextCursor(),1);
        assertThat(first.items()).singleElement().satisfies(candidate -> assertThat(candidate.orderId()).isEqualTo(order));
        assertThat(last.items()).singleElement().satisfies(candidate -> assertThat(candidate.orderId()).isEqualTo(other));
        assertThat(last.hasMore()).isFalse();
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException().isThrownBy(() -> repository.candidates(null,201));
    }
}











