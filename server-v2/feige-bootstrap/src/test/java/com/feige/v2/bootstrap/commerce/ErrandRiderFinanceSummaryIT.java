package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import com.feige.v2.infrastructure.db.commerce.JooqAdminErrandRiderFinanceReadPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;

@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("S21 骑手资金汇总：真实 MySQL 按账户聚合、冲正净额与租户隔离")
class ErrandRiderFinanceSummaryIT {
    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private JdbcTemplate jdbc;
    private JooqAdminErrandRiderFinanceReadPort finance;

    @BeforeAll
    void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        finance = new JooqAdminErrandRiderFinanceReadPort(DSL.using(dataSource, org.jooq.SQLDialect.MYSQL));
    }

    @Test
    @DisplayName("汇总待结、已结、补偿与扣款；补偿冲正按账本净额、跨租户与其他骑手不串账")
    void aggregatesVerifiedRiderLedgerAndUnsettledCompletedOrders() {
        long tenant = 94101L;
        PublicId rider = PublicId.random();
        PublicId otherRider = PublicId.random();
        PublicId riderAccount = account(tenant, rider);
        PublicId otherAccount = account(tenant, otherRider);
        completedOrder(tenant, rider, 450, "SETTLEMENT_REQUESTED");
        completedOrder(tenant, rider, 900, "SETTLED");
        completedOrder(tenant, otherRider, 800, "SETTLEMENT_REQUESTED");
        completedOrder(tenant + 1, rider, 700, "SETTLEMENT_REQUESTED");
        settlement(tenant, riderAccount, "RIDER_EARNING", 900, "CREDIT");
        PublicId compensation = settlement(tenant, riderAccount, "RIDER_COMPENSATION", 300, "CREDIT");
        reverseLedgerEntry(tenant, riderAccount, compensation, 100, "DEBIT");
        settlement(tenant, riderAccount, "RIDER_DEBIT", 125, "DEBIT");
        settlement(tenant, otherAccount, "RIDER_COMPENSATION", 999, "CREDIT");

        var result = finance.summary(tenant, rider);

        assertThat(result.pendingEarning().minor()).isEqualTo(450);
        assertThat(result.settledEarning().minor()).isEqualTo(900);
        assertThat(result.compensation().minor()).isEqualTo(200);
        assertThat(result.deduction().minor()).isEqualTo(125);
        assertThat(result.pendingEarning().currency()).isEqualTo("CNY");
    }

    private PublicId account(long tenant, PublicId rider) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor,"
                        + " frozen_minor, version, frozen, opened_at) VALUES (?, ?, 'RIDER_EARNING', ?, 'CNY',"
                        + " 0, 0, 1, 0, ?)", bytes(id), tenant, bytes(rider), utc(Instant.now()));
        return id;
    }

    private PublicId settlement(long tenant, PublicId account, String kind, long amount, String direction) {
        PublicId order = completedOrder(tenant, PublicId.random(), 0, "SETTLED");
        PublicId id = PublicId.random();
        String event = order.value() + ":" + kind + ":" + id.value();
        jdbc.update("INSERT INTO settlement_record (id, tenant_id, business_event_id, kind, aggregate_type,"
                        + " aggregate_id, payer_account_id, payee_account_id, amount_minor, currency, state,"
                        + " requested_at, applied_at) VALUES (?, ?, ?, ?, 'ERRAND_ORDER', ?, ?, ?, ?, 'CNY',"
                        + " 'SETTLED', ?, ?)", bytes(id), tenant, event, kind, bytes(order),
                "RIDER_DEBIT".equals(kind) ? bytes(account) : null,
                "RIDER_DEBIT".equals(kind) ? null : bytes(account), amount, utc(Instant.now()), utc(Instant.now()));
        PublicId entry = PublicId.random();
        jdbc.update("INSERT INTO money_ledger_entry (id, business_event_id, account_id, direction, amount_minor,"
                        + " balance_after, currency, source_type, source_id, tenant_id, occurred_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'CNY', 'SETTLEMENT', ?, ?, ?)", bytes(entry), event,
                bytes(account), direction, amount, amount, bytes(id), tenant, utc(Instant.now()));
        return id;
    }

    private void reverseLedgerEntry(long tenant, PublicId account, PublicId settlementId, long amount,
                                    String direction) {
        byte[] original = jdbc.queryForObject("SELECT id FROM money_ledger_entry WHERE source_type='SETTLEMENT'"
                + " AND source_id=?", byte[].class, bytes(settlementId));
        PublicId reversal = PublicId.random();
        jdbc.update("INSERT INTO money_ledger_entry (id, business_event_id, account_id, direction, amount_minor,"
                        + " balance_after, currency, source_type, source_id, reversal_of, tenant_id, occurred_at)"
                        + " VALUES (?, ?, ?, ?, ?, 0, 'CNY', 'REVERSAL', ?, ?, ?, ?)", bytes(reversal),
                "reversal:" + reversal.value(), bytes(account), direction, amount, original, original, tenant,
                utc(Instant.now()));
    }

    private PublicId completedOrder(long tenant, PublicId rider, long earning, String settlementState) {
        PublicId id = PublicId.random();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, requester_id, rider_id, campus_id,"
                        + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                        + " service_type, fee_minor, paid_minor, payer_account_id, holding_account_id, currency,"
                        + " rider_income_minor, platform_fee_minor, pickup_point, deliver_to_point, order_state,"
                        + " payment_state, settlement_state, paid_at, accepted_at, picked_up_at, delivered_at,"
                        + " completed_at, completion_method, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 1200, ?, ?, 'CNY',"
                        + " ?, 200, 'A1', 'B2', 'COMPLETED_MANUAL', 'PAID', ?, ?, ?, ?, ?, ?,"
                        + " 'RIDER_RECEIPT_CODE', 1, ?, ?)", bytes(id), tenant, "S21-" + id.value(),
                bytes(PublicId.random()), bytes(rider), bytes(PublicId.random()), utc(now.minusSeconds(3600)),
                utc(now.plusSeconds(3600)), bytes(PublicId.random()), bytes(PublicId.random()), earning,
                settlementState, utc(now.minusSeconds(3500)), utc(now.minusSeconds(3400)),
                utc(now.minusSeconds(3300)), utc(now.minusSeconds(3200)), utc(now.minusSeconds(3100)), utc(now),
                utc(now));
        jdbc.update("INSERT INTO errand_completion_fact (order_id, tenant_id, method, operator_id, operator_kind,"
                        + " completed_at, order_version, backfilled, created_at)"
                        + " VALUES (?, ?, 'RIDER_RECEIPT_CODE', ?, 'RIDER', ?, 1, 0, ?)",
                bytes(id), tenant, bytes(rider), utc(now.minusSeconds(3100)), utc(now));
        return id;
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static byte[] bytes(PublicId id) {
        UUID uuid = id.uuid();
        return ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array();
    }
}
