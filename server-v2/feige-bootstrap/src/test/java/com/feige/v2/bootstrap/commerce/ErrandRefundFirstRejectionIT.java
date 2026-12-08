package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.commerce.JooqSettlementCommandQueue;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ErrandRefundFirstRejectionIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void rejectionFactIsAtomicSurvivesReplayAndIsScopedToExactTicket() {
        try (var source = (com.zaxxer.hikari.HikariDataSource) V2TestSchemas.pooledDataSource(MYSQL)) {
            V2TestSchemas.migrate(source);
            var dsl = V2TestSchemas.transactionalDsl(source);
            var time = TimeProvider.mutable(Instant.parse("2026-10-01T10:00:00.123456Z"));
            var queue = new JooqSettlementCommandQueue(dsl, time, Duration.ofSeconds(30), 1);
            var order = PublicId.random();
            var event = order.value() + ":ESCROW_REFUND:" + PublicId.random().value();
            var command = new SettlementCommand(event, SettlementCommand.SettlementKind.ESCROW_REFUND,
                    order, "ERRAND_ORDER", 9342L, order, order, Money.ofCnyMinor(100), time.now(), null);
            queue.submit(command);
            assertThatThrownBy(() -> new JooqUnitOfWork(dsl).inTransaction(() -> {
                queue.markRejected(event, "abort after rejection");
                throw new IllegalStateException("abort");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(dsl.fetchValue("select state from commerce_settlement_command where business_event_id=?", event)).isEqualTo("PENDING");
            assertThat(dsl.fetchValue("select first_rejected_at from commerce_settlement_command where business_event_id=?", event)).isNull();
            assertThat(dsl.fetchValue("select first_rejected_at from errand_refund_clock where business_event_id=?", event)).isNull();
            assertThat(queue.markRejected(event, "early refusal")).isTrue();
            var first = LocalDateTime.ofInstant(time.now(), ZoneOffset.UTC);
            time.advance(Duration.ofSeconds(60));
            queue.submit(command);
            assertThat(queue.claimPending("first-rejection-test", 1)).hasSize(1);
            assertThat(queue.releaseClaim("first-rejection-test", event)).isFalse();
            assertThat(dsl.fetchOne("select first_rejected_at from commerce_settlement_command where business_event_id=?", event)
                    .get(0, LocalDateTime.class)).isEqualTo(first);
            assertThat(dsl.fetchOne("select first_rejected_at from errand_refund_clock where business_event_id=?", event)
                    .get(0, LocalDateTime.class)).isEqualTo(first);
            dsl.execute("delete from commerce_settlement_command where business_event_id=?", event);
            queue.submit(new SettlementCommand(event, command.kind(), order, command.aggregateType(), command.tenantId(),
                    order, order, command.amount(), time.now(), null));
            assertThat(dsl.fetchOne("select requested_at from commerce_settlement_command where business_event_id=?", event)
                    .get(0, LocalDateTime.class)).isEqualTo(first);
            queue.markApplied(event);
            assertThat(dsl.fetchOne("select first_rejected_at from commerce_settlement_command where business_event_id=?", event)
                    .get(0, LocalDateTime.class)).isEqualTo(first);
            var otherEvent = order.value() + ":ESCROW_REFUND:" + PublicId.random().value();
            queue.submit(new SettlementCommand(otherEvent, command.kind(), order, command.aggregateType(),
                    command.tenantId(), order, order, command.amount(), command.requestedAt(), null));
            assertThat(dsl.fetchValue("select first_rejected_at from commerce_settlement_command where business_event_id=?", otherEvent)).isNull();
        }
    }

    @Test
    void rollbackRefusesToDiscardFactsAndEmptyProjectionRoundTrips() throws Exception {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var dsl = org.jooq.impl.DSL.using(source, org.jooq.SQLDialect.MYSQL);
        dsl.execute("CREATE TABLE first_reject_rollback LIKE commerce_settlement_command");
        var at = LocalDateTime.parse("2026-10-01T10:00:00.123456");
        dsl.execute("""
                INSERT INTO first_reject_rollback (business_event_id,tenant_id,kind,aggregate_type,aggregate_id,
                    payer_account_id,payee_account_id,amount_minor,currency,state,requested_at,updated_at,first_rejected_at)
                VALUES ('rollback-fact',9343,'ESCROW_REFUND','ERRAND_ORDER',UUID_TO_BIN(UUID()),
                    UUID_TO_BIN(UUID()),UUID_TO_BIN(UUID()),100,'CNY','REJECTED',?,?,?)
                """, at, at, at);
        var undo = resource("rollback/U204__settlement_first_rejection.sql")
                .replace("commerce_settlement_command", "first_reject_rollback");
        assertThatThrownBy(() -> execute(dsl, undo)).isInstanceOf(RuntimeException.class);
        assertThat(dsl.fetchOne("select first_rejected_at from first_reject_rollback")
                .get(0, LocalDateTime.class)).isEqualTo(at);
        dsl.execute("DELETE FROM first_reject_rollback");
        execute(dsl, undo);
        execute(dsl, resource("V204__settlement_first_rejection.sql")
                .replace("commerce_settlement_command", "first_reject_rollback"));
        assertThat(dsl.fetchOne("select count(*) from information_schema.columns where table_schema=database() and table_name='first_reject_rollback' and column_name='first_rejected_at'").get(0, Integer.class)).isOne();
    }

    @Test
    void clockMigrationPreservesKnownAndUnknownTicketTimesAndRollbackProtectsFacts() throws Exception {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var dsl = org.jooq.impl.DSL.using(source, org.jooq.SQLDialect.MYSQL);
        var up = resource("V205__errand_refund_clock.sql").replace("errand_refund_clock", "test_refund_clock")
                .replace("FROM errand_order o", "FROM test_clock_order o")
                .replace("JOIN commerce_settlement_command c", "JOIN test_clock_command c");
        var undo = resource("rollback/U205__errand_refund_clock.sql").replace("errand_refund_clock", "test_refund_clock");
        dsl.execute("create table test_clock_order(id binary(16),tenant_id bigint,pending_refund_ticket binary(16),payment_state varchar(32))");
        dsl.execute("create table test_clock_command like commerce_settlement_command");
        dsl.execute("insert into test_clock_order values(uuid_to_bin(uuid()),9344,uuid_to_bin(uuid()),'REFUND_REQUESTED'),"
                + "(uuid_to_bin(uuid()),9345,uuid_to_bin(uuid()),'REFUND_REQUESTED')");
        dsl.execute("""
                insert into test_clock_command(business_event_id,tenant_id,kind,aggregate_type,aggregate_id,
                    amount_minor,currency,state,requested_at,updated_at,first_rejected_at)
                select concat(bin_to_uuid(id),':ESCROW_REFUND:',bin_to_uuid(pending_refund_ticket)),tenant_id,
                    'ESCROW_REFUND','errand_order',id,100,'CNY','REJECTED','2026-01-01','2026-01-03','2026-01-02'
                from test_clock_order where tenant_id=9344
                """);
        execute(dsl, up);
        assertThat(dsl.fetchOne("select date(requested_at),date(first_rejected_at) from test_refund_clock where tenant_id=9344")
                .get(0,String.class)).isEqualTo("2026-01-01");
        assertThat(dsl.fetchOne("select date(first_rejected_at) from test_refund_clock where tenant_id=9344")
                .get(0,String.class)).isEqualTo("2026-01-02");
        assertThat(dsl.fetchValue("select requested_at from test_refund_clock where tenant_id=9345")).isNull();
        assertThat(dsl.fetchValue("select observed_at from test_refund_clock where tenant_id=9345")).isNotNull();
        assertThatThrownBy(() -> execute(dsl, undo)).isInstanceOf(RuntimeException.class);
        assertThat(dsl.fetchOne("select count(*) from test_refund_clock where requested_at is null").get(0,Integer.class))
                .isPositive();
        dsl.execute("delete from test_refund_clock");
        execute(dsl, undo);
        execute(dsl, up);
        assertThat(dsl.fetchOne("select count(*) from information_schema.tables where table_schema=database() and table_name='test_refund_clock'")
                .get(0,Integer.class)).isOne();
    }

    private static void execute(org.jooq.DSLContext dsl, String sql) {
        for (var statement : sql.split(";")) if (!statement.isBlank()) dsl.execute(statement);
    }

    private static String resource(String path) throws Exception {
        try (var stream = ErrandRefundFirstRejectionIT.class.getResourceAsStream("/db/migration/" + path)) {
            return new String(java.util.Objects.requireNonNull(stream).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
