package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static com.feige.v2.commerce.application.ErrandApplicationService.TimeoutKind.*;

import com.feige.v2.commerce.application.*;
import com.feige.v2.commerce.application.ErrandApplicationService.*;
import com.feige.v2.commerce.config.CommerceConfiguration;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.*;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.*;
import java.util.concurrent.*;
import org.jooq.DSLContext;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ErrandRiskTimeoutRecoveryIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    private static final long TENANT = 9123;
    private static final Instant START = Instant.parse("2026-10-01T10:00:00Z");
    private final PublicId operator = PublicId.random();
    private final TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(START);
    private com.zaxxer.hikari.HikariDataSource source;
    private DSLContext db;
    private ErrandApplicationService errands;
    private ErrandSlaTaskService tasks;
    private ErrandRiskMonitor monitor;

    @BeforeAll void open() {
        source = (com.zaxxer.hikari.HikariDataSource) V2TestSchemas.pooledDataSource(MYSQL);
        V2TestSchemas.migrate(source);
        db = V2TestSchemas.transactionalDsl(source);
        var tx = new JooqUnitOfWork(db);
        var ports = V4CommercePortBundles.full(db, new AesGcmCipher(new byte[32]), clock, event -> {});
        errands = CommerceConfiguration.productionDefaults(operator).compose(ports, tx).errands();
        tasks = new ErrandSlaTaskService(new JooqErrandSlaTaskRepository(db), new JooqErrandRiskAppealRepository(db), clock, tx);
        errands.setSlaTaskService(tasks);
        monitor = new ErrandRiskMonitor(new JooqErrandOrderRepository(db),new JooqErrandRiskSignalRepository(db, Duration.ofMinutes(10)),tasks,operator,clock,tx);
    }

    @AfterAll void close() { if (source != null) source.close(); }

    @Test void acceptanceAndSettlementReplayUseOneRefundAndOneExpirationNotice() {
        var order = seed("PAID");
        var task = due(ACCEPTANCE_TIMEOUT, order);
        var cancelled = errands.applyTimeout(task,"accept-timeout").orElseThrow();
        assertThat(errands.applyTimeout(task,"repeat")).isEmpty();
        assertThat(scan(ACCEPTANCE_TIMEOUT, order)).isEmpty();
        assertThat(count("trade_order_move","aggregate_id",order,"action='errand.expire'")).isEqualTo(1);
        assertThat(count("notification","target_id",order,"kind='errand.order.expired'")).isEqualTo(1);
        var original = db.fetchSingle("""
                select business_event_id, kind, amount_minor, state from commerce_settlement_command
                where aggregate_id=? and kind='ESCROW_REFUND'
                """, bytes(order));
        var originalEvent = original.get("business_event_id", String.class);
        assertThat(original.get("kind", String.class)).isEqualTo("ESCROW_REFUND");
        assertThat(original.get("amount_minor", Long.class)).isEqualTo(1200L);
        assertThat(original.get("state", String.class)).isEqualTo("PENDING");
        assertThat(count("commerce_settlement_command","aggregate_id",order,"kind='ESCROW_REFUND' and amount_minor=1200")).isEqualTo(1);

        // 模拟“提交成功但本地命令行丢失”的崩溃窗口，只删除隔离台架中的首条命令。
        db.execute("delete from commerce_settlement_command where business_event_id=?", originalEvent);
        assertThat(count("commerce_settlement_command","aggregate_id",order,"kind='ESCROW_REFUND'")).isZero();

        clock.advance(Duration.ofDays(1));
        var candidate = new Candidate(TENANT, order);
        var risk = new JooqErrandRiskSignalRepository(db, Duration.ofMinutes(10));
        var orders = new JooqErrandOrderRepository(db, risk);
        monitor.reconcile(candidate);
        var first = tasks.openForOrders(TENANT, java.util.List.of(order)).get(order).getFirst();
        var owner = PublicId.random();
        tasks.handle(TENANT, first.id(), owner, first.rowVersion(), ErrandSlaTaskService.Handling.CLAIM, "investigating", null, null);
        var deadline = risk.signals(TENANT, order, clock.now()).getFirst().machineDeadline();
        assertThat(orders.findRescueQueue(TENANT, null, null, 50, clock.now(), Duration.ofMinutes(10)).items())
                .extracting(item -> item.orderId()).contains(order);
        var replay = due(SETTLEMENT_SUBMIT, order);
        errands.applyTimeout(replay,"replay-one").orElseThrow();
        assertThat(count("commerce_settlement_command","aggregate_id",order,"kind='ESCROW_REFUND'"))
                .as("丢失命令必须由原键重投实际恢复，不能仅返回当前订单").isEqualTo(1);
        var rebuilt = db.fetchSingle("""
                select business_event_id, kind, amount_minor, state from commerce_settlement_command
                where aggregate_id=? and kind='ESCROW_REFUND'
                """, bytes(order));
        assertThat(rebuilt.get("business_event_id", String.class)).isEqualTo(originalEvent);
        assertThat(rebuilt.get("kind", String.class)).isEqualTo(original.get("kind", String.class));
        assertThat(rebuilt.get("amount_minor", Long.class)).isEqualTo(original.get("amount_minor", Long.class));
        assertThat(rebuilt.get("state", String.class)).isEqualTo("PENDING");
        assertThat(risk.signals(TENANT, order, clock.now())).as("rebuilding the same ticket preserves its deadline")
                .singleElement().satisfies(signal -> assertThat(signal.machineDeadline()).isEqualTo(deadline));
        monitor.reconcile(candidate);
        assertThat(tasks.openForOrders(TENANT, java.util.List.of(order)).get(order)).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(first.id());
            assertThat(row.owner()).isEqualTo(owner);
        });
        assertThat(orders.findRescueQueue(TENANT, null, null, 50, clock.now(), Duration.ofMinutes(10)).items())
                .extracting(item -> item.orderId()).contains(order);
        errands.applyTimeout(replay,"replay-two").orElseThrow();
        assertThat(count("commerce_settlement_command","aggregate_id",order,"kind='ESCROW_REFUND'")).isEqualTo(1);
        errands.confirmRefund(new RefundReceipt(TENANT,order,cancelled.pendingRefundTicket(),Money.ofCnyMinor(1200),"receipt-"+order,"test"));
        assertThat(errands.applyTimeout(replay,"after-receipt")).isEmpty();
        monitor.reconcile(candidate);
        assertThat(risk.signals(TENANT, order, clock.now())).isEmpty();
        assertThat(tasks.requireTask(TENANT,first.id()).status().name()).isEqualTo("CANCELLED");
        assertThat(orders.findRescueQueue(TENANT, null, null, 50, clock.now(), Duration.ofMinutes(10)).items())
                .extracting(item -> item.orderId()).doesNotContain(order);
        assertThat(scan(SETTLEMENT_SUBMIT,order)).isEmpty();
        assertThat(count("notification","target_id",order,"kind='errand.order.expired'")).isEqualTo(1);
        assertThat(count("trade_order_move","aggregate_id",order,"action='errand.refund-receipt'")).isEqualTo(1);
    }

    @Test void migratingAnOverdueMissingTicketKeepsTheExistingTaskUntilReceipt() throws Exception {
        var order = seed("PAID");
        var cancelled = errands.applyTimeout(due(ACCEPTANCE_TIMEOUT, order), "expire").orElseThrow();
        var candidate = new Candidate(TENANT,order);
        db.execute("delete from commerce_settlement_command where tenant_id=? and aggregate_id=?", TENANT, bytes(order));
        db.execute("delete from errand_refund_clock where tenant_id=? and order_id=?", TENANT, bytes(order));
        clock.advance(Duration.ofDays(1));
        monitor.reconcile(candidate);
        var first = tasks.openForOrders(TENANT, java.util.List.of(order)).get(order).getFirst();
        var owner = PublicId.random();
        tasks.handle(TENANT, first.id(), owner, first.rowVersion(), ErrandSlaTaskService.Handling.CLAIM, "reviewing refund", null, null);

        // Apply the production backfill to the pre-upgrade, command-missing order.
        try (var stream = getClass().getResourceAsStream("/db/migration/V205__errand_refund_clock.sql")) {
            var sql = new String(java.util.Objects.requireNonNull(stream).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            int start = sql.indexOf("INSERT INTO errand_refund_clock");
            db.execute(sql.substring(start, sql.indexOf(';',start)) + " AND o.id=?", bytes(order));
        }
        var risks = new JooqErrandRiskSignalRepository(db, Duration.ofMinutes(10));
        for (int scan = 0; scan < 2; scan++) {
            if (scan == 1) errands.applyTimeout(due(SETTLEMENT_SUBMIT, order), "rebuild").orElseThrow();
            assertThat(risks.signals(TENANT,order,clock.now())).as("unknown original time remains under review")
                    .singleElement().satisfies(signal -> assertThat(signal.machineDeadline()).isNull());
            monitor.reconcile(candidate);
            assertThat(tasks.openForOrders(TENANT,java.util.List.of(order)).get(order)).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(first.id());
                assertThat(row.owner()).isEqualTo(owner);
            });
        }
        errands.confirmRefund(new RefundReceipt(TENANT,order,cancelled.pendingRefundTicket(),Money.ofCnyMinor(1200),"receipt-"+order,"test"));
        monitor.reconcile(candidate);
        assertThat(tasks.requireTask(TENANT,first.id()).status().name()).isEqualTo("CANCELLED");
    }

    @Test void pickupTimeoutPersistsSingleDebitRefundNotificationAndCancellation() {
        var order = seed("ACCEPTED");
        var task = due(PICKUP_TIMEOUT,order);
        var expired = errands.applyTimeout(task,"pickup-timeout").orElseThrow();
        assertThat(expired.closeKind().name()).isEqualTo("RIDER_DEFAULT");
        assertThat(errands.applyTimeout(task,"repeat")).isEmpty();
        assertThat(scan(PICKUP_TIMEOUT,order)).isEmpty();
        assertThat(count("commerce_settlement_command","aggregate_id",order,"kind='ESCROW_REFUND' and amount_minor=1200")).isEqualTo(1);
        assertThat(count("commerce_settlement_command","aggregate_id",order,"kind='RIDER_DEBIT' and amount_minor=120")).isEqualTo(1);
        assertThat(count("notification","target_id",order,"kind='errand.rider.defaulted'")).isEqualTo(1);
        assertThat(count("trade_order_move","aggregate_id",order,"action='errand.expire'")).isEqualTo(1);
    }

    @Test void concurrentDeliveryTimeoutAndSubsequentHumanRoundsNeverMoveFundsOrNotify() throws Exception {
        var order = seed("PICKED_UP");
        var task = due(DELIVERY_TIMEOUT,order);
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> apply = () -> {
            barrier.await(10,TimeUnit.SECONDS);
            return errands.applyTimeout(task,"concurrent-delivery").isPresent();
        };
        try(var pool=Executors.newFixedThreadPool(2)) {
            var left=pool.submit(apply);
            var right=pool.submit(apply);
            assertThat(left.get(20,TimeUnit.SECONDS)).isTrue();
            assertThat(right.get(20,TimeUnit.SECONDS)).isTrue();
        }
        errands.applyTimeout(task,"repeat").orElseThrow();
        var rows = tasks.openForOrders(TENANT,java.util.List.of(order)).get(order);
        assertThat(rows).hasSize(1);
        var first = rows.getFirst();
        assertThat(first.kind()).isEqualTo(ErrandSlaTaskKind.DELIVERY_OVERDUE);
        var candidate = new Candidate(TENANT,order);
        monitor.reconcile(candidate);
        var admin=PublicId.random();
        var assigned=tasks.handle(TENANT,first.id(),admin,first.rowVersion(),ErrandSlaTaskService.Handling.CLAIM,"assigned",null,null);
        tasks.handle(TENANT,first.id(),admin,assigned.rowVersion(),ErrandSlaTaskService.Handling.CLOSE,"reviewed",null,null);
        monitor.reconcile(candidate);
        monitor.reconcile(candidate);
        assertThat(tasks.openForOrders(TENANT,java.util.List.of(order)).get(order)).singleElement().satisfies(next -> assertThat(next.id()).isNotEqualTo(first.id()));
        assertThat(count("commerce_settlement_command","aggregate_id",order,"1=1")).isZero();
        assertThat(count("notification","target_id",order,"1=1")).isZero();
        assertThat(count("trade_order_move","aggregate_id",order,"1=1")).isZero();
        assertThat(count("errand_order","id",order,"order_state='PICKED_UP' and payment_state='PAID' and refunded_minor=0 and version=1")).isEqualTo(1);
    }

    private java.util.List<TimeoutTask> scan(TimeoutKind kind,PublicId order) {
        return errands.dueTimeouts(kind,new ScanQuery(null,50)).items().stream().filter(t->t.orderId().equals(order)).toList();
    }
    private TimeoutTask due(TimeoutKind kind,PublicId order) { return scan(kind,order).getFirst(); }
    private static byte[] bytes(PublicId id) {return UuidBytes.toBytes(id.uuid());}
    private int count(String table,String idColumn,PublicId order,String predicate) {
        return db.fetchSingle("select count(*) from "+table+" where "+idColumn+"=? and "+predicate,bytes(order)).get(0,Integer.class);
    }
    private PublicId seed(String state) {
        var id=PublicId.random();
        var publisher=PublicId.random();
        var payer=account("USER_WALLET",publisher);
        var holding=account("PLATFORM_ESCROW",PublicId.random());
        var at=LocalDateTime.ofInstant(clock.now().minus(Duration.ofHours(5)),ZoneOffset.UTC);
        var rider=state.equals("PAID")?null:bytes(PublicId.random());
        db.execute("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,rider_id,required_rider_tier,
                  distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,refunded_minor,
                  payer_account_id,holding_account_id,currency,pickup_point,deliver_to_point,order_state,payment_state,
                  settlement_state,paid_at,accepted_at,picked_up_at,accept_window_minutes,pickup_window_minutes,
                  delivery_window_minutes,rider_default_bps,version,created_at,updated_at)
                values (?,?,?,?,?,?,1,800,?,?,'DELIVERY',1200,1200,0,?,?,'CNY','a','b',?,'PAID','NOT_SETTLED',?,?,?,10,10,10,1000,1,?,?)
                """,bytes(id),TENANT,id.value(),bytes(publisher),bytes(PublicId.random()),rider,at,at.plusHours(1),
                bytes(payer),bytes(holding),state,at,rider==null?null:at,state.equals("PICKED_UP")?at:null,at,at);
        return id;
    }
    private PublicId account(String kind,PublicId owner) {
        var id=PublicId.random();
        db.execute("""
                insert into ledger_account(id,tenant_id,kind,owner_id,currency,balance_minor,frozen_minor,version,frozen,account_nature,opened_at)
                values(?,?,?,?,'CNY',0,0,1,0,'LIABILITY',?)
                """,bytes(id),TENANT,kind,bytes(owner),LocalDateTime.ofInstant(clock.now(),ZoneOffset.UTC));
        return id;
    }
}
