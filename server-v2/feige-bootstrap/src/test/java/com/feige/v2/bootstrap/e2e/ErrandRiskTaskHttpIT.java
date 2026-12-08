package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.application.ErrandRiskMonitor;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class ErrandRiskTaskHttpIT extends V2EndToEndFixture {
    @org.testcontainers.junit.jupiter.Container
    static final org.testcontainers.containers.MySQLContainer<?> MYSQL =
            com.feige.v2.testutil.V2TestSchemas.mysql().withCommand("--default-time-zone=+08:00");

    @Autowired ErrandRiskMonitor monitor;
    @Autowired org.jooq.DSLContext dsl;

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        MYSQL.start();
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h"));
        properties.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone="+ java.time.ZoneId.systemDefault().getId());
    }

    @Test void jooqBindsUtcDatetimeWithoutChangingItsPhysicalValue() {
        var utc = LocalDateTime.parse("2026-11-29T18:23:28.123456");
        var stored = dsl.fetchValue("select date_format(?, '%Y-%m-%d %H:%i:%s.%f')", utc);
        assertThat(stored).as("UTC DATETIME(6) binding with JVM %s", java.time.ZoneId.systemDefault())
                .isEqualTo("2026-11-29 18:23:28.123456");
    }
    @Test void adminClosesRoundAndSeesNewOpenRoundAfterReconciliation() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = PublicId.random();
        var key = UuidBytes.toBytes(order.uuid());
        var paid = LocalDateTime.now(ZoneOffset.UTC).minusHours(1).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                    distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                    refunded_minor,currency,pickup_point,deliver_to_point,order_state,payment_state,
                    payer_account_id,holding_account_id,settlement_state,paid_at,accept_window_minutes,version,created_at,updated_at)
                values (?,?,?,?,?,1,800,?,?,'DELIVERY',100,100,0,'CNY','a','b','PAID','PAID',
                    ?,?,'NOT_SETTLED',?,10,1,?,?)
                """, key, SCHOOL_A, order.value(), UuidBytes.toBytes(PublicId.parse(admin.accountId).uuid()),
                key, paid, paid.plusHours(4), key, key, paid, paid, paid);
        assertThat(jdbc.queryForObject("select date_format(paid_at, '%Y-%m-%d %H:%i:%s.%f') from errand_order where id=?", String.class, key))
                .isEqualTo(paid.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS")));
        var candidate = new Candidate(SCHOOL_A, order);
        monitor.reconcile(candidate);
        var path = "/api/v2/admin/errand/sla-tasks";
        var first = get(path + "?status=OPEN&kind=ACCEPT_DUE_SOON", admin.accessToken);
        assertThat(first.status()).as("%s",first.body()).isEqualTo(200);
        assertThat(first.body().path("items").size()).as("%s", first.body()).isEqualTo(1);
        var row = first.body().path("items").get(0);
        assertThat(jdbc.queryForObject("select date_format(due_at, '%Y-%m-%d %H:%i:%s.%f') from errand_sla_task where order_id=?", String.class, key))
                .isEqualTo(paid.plusMinutes(10).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS")));
        assertThat(java.time.Instant.parse(row.path("dueAt").asText())).isEqualTo(paid.plusMinutes(10).toInstant(ZoneOffset.UTC));
        var id = row.path("id").asText();
        var close = post(path + "/" + id + "/close", admin.accessToken, newKey("risk-round"),
                body().put("expectedVersion", 1).put("result", "reviewed"));
        assertThat(close.status()).as("%s",close.body()).isEqualTo(200);
        monitor.reconcile(candidate);
        var next = get(path + "?status=OPEN&kind=ACCEPT_DUE_SOON", admin.accessToken);
        assertThat(next.status()).as("%s",next.body()).isEqualTo(200);
        var rounds = next.body().path("items");
        assertThat(rounds.size()).isEqualTo(1);
        assertThat(rounds.get(0).path("id").asText()).isNotEqualTo(id);
        assertThat(rounds.get(0).path("orderId").asText()).isEqualTo(order.value());
        assertThat(jdbc.queryForObject("select result from errand_sla_task where id=? and status='DONE'",
                String.class, UuidBytes.toBytes(PublicId.parse(id).uuid()))).isEqualTo("reviewed");
    }
}