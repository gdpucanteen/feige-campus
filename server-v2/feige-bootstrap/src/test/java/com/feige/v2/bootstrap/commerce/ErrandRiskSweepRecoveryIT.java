package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.bootstrap.event.ErrandRiskSweepWorker;
import com.feige.v2.commerce.application.ErrandRiskMonitor;
import com.feige.v2.commerce.application.ErrandSlaTaskService;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.*;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ErrandRiskSweepRecoveryIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test void persistentBackoffSurvivesRestartUntilDeadLetterReplayRepairsTheOrder() {
        try (var source = (com.zaxxer.hikari.HikariDataSource) V2TestSchemas.pooledDataSource(MYSQL)) {
            V2TestSchemas.migrate(source);
            var dsl = V2TestSchemas.transactionalDsl(source);
            var paid = LocalDateTime.parse("2026-10-01T10:00:00");
            var time = TimeProvider.mutable(paid.plusMinutes(10).toInstant(ZoneOffset.UTC));
            var operator = PublicId.random();
            var failing = createPaidOrder(dsl, paid);
            var healthy = createPaidOrder(dsl, paid);
            var bytes = UuidBytes.toBytes(failing.uuid());
            dsl.execute("alter table errand_sla_task add constraint it_reject_order check (order_id <> X'"
                    + HexFormat.of().formatHex(bytes) + "')");
            var payment = dsl.fetch("select id, payment_state, settlement_state, paid_minor, refunded_minor, version from errand_order order by id").format();
            var policy = new TimeoutFailureLedger.Policy(2, Duration.ofMinutes(2), Duration.ofHours(6));
            worker(dsl, time, operator, policy).tick();
            assertFailure(dsl, bytes, "RETRY", 1, paid.plusMinutes(12));
            assertThat(countOpen(dsl, healthy)).isEqualTo(1);
            assertThat(countOpen(dsl, failing)).isZero();

            time.advance(Duration.ofSeconds(119));
            var restarted = worker(dsl, time, operator, policy);
            restarted.tick();
            assertFailure(dsl, bytes, "RETRY", 1, paid.plusMinutes(12));
            time.advance(Duration.ofSeconds(1));
            restarted.tick();
            assertFailure(dsl, bytes, "DEAD_LETTER", 2, paid.plusHours(6).plusMinutes(12));

            dsl.execute("alter table errand_sla_task drop check it_reject_order");
            time.advance(Duration.ofHours(6).minusSeconds(1));
            var replay = worker(dsl, time, operator, policy);
            replay.tick();
            assertThat(countOpen(dsl, failing)).isZero();
            assertFailure(dsl, bytes, "DEAD_LETTER", 2, paid.plusHours(6).plusMinutes(12));
            time.advance(Duration.ofSeconds(1));
            replay.tick();
            assertThat(countOpen(dsl, failing)).isEqualTo(1);
            assertThat(countOpen(dsl, healthy)).isEqualTo(1);
            assertThat(dsl.fetchCount(org.jooq.impl.DSL.table("commerce_timeout_failure"))).isZero();
            assertThat(dsl.fetch("select id, payment_state, settlement_state, paid_minor, refunded_minor, version from errand_order order by id").format()).isEqualTo(payment);
            assertThat(dsl.fetchCount(org.jooq.impl.DSL.table("commerce_settlement_command"))).isZero();
        }
    }

    private static void assertFailure(DSLContext dsl, byte[] order, String state, int attempts, LocalDateTime due) {
        var row = dsl.fetchSingle("""
                select state, attempts, next_retry_at from commerce_timeout_failure
                where timeout_kind='ERRAND_RISK_RECONCILE' and aggregate_type='ERRAND_ORDER' and aggregate_id=?
                """, order);
        assertThat(row.get("state", String.class)).isEqualTo(state);
        assertThat(row.get("attempts", Integer.class)).isEqualTo(attempts);
        assertThat(row.get("next_retry_at", LocalDateTime.class)).isEqualTo(due);
    }

    private static int countOpen(DSLContext dsl, PublicId order) {
        return dsl.fetchSingle("select count(*) from errand_sla_task where order_id=? and status='OPEN'",
                UuidBytes.toBytes(order.uuid())).get(0, Integer.class);
    }

    private static PublicId createPaidOrder(DSLContext dsl, LocalDateTime paid) {
        var id = PublicId.random();
        var key = UuidBytes.toBytes(id.uuid());
        dsl.execute("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                    distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                    refunded_minor,currency,pickup_point,deliver_to_point,order_state,payment_state,
                    payer_account_id,holding_account_id,settlement_state,paid_at,accept_window_minutes,version,created_at,updated_at)
                values (?,9123,?,?,?,1,800,?,?,'DELIVERY',100,100,0,'CNY','a','b','PAID','PAID',
                    ?,?,'NOT_SETTLED',?,10,1,?,?)
                """, key, id.value(), key, key, paid, paid.plusHours(4), key, key, paid, paid, paid);
        return id;
    }

    private static ErrandRiskSweepWorker worker(DSLContext dsl, TimeProvider time, PublicId operator,
            TimeoutFailureLedger.Policy policy) {
        var signals = new JooqErrandRiskSignalRepository(dsl, Duration.ofMinutes(10));
        var tx = new JooqUnitOfWork(dsl);
        var tasks = new ErrandSlaTaskService(new JooqErrandSlaTaskRepository(dsl), new JooqErrandRiskAppealRepository(dsl), time, tx);
        var monitor = new ErrandRiskMonitor(new JooqErrandOrderRepository(dsl), signals, tasks, operator, time, tx);
        return new ErrandRiskSweepWorker(signals, monitor, new JooqTimeoutFailureLedger(dsl), policy, time, 50);
    }
}