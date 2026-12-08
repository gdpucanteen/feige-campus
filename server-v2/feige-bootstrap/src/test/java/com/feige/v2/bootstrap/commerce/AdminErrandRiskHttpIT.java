package com.feige.v2.bootstrap.commerce;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.feige.v2.commerce.application.*;
import com.feige.v2.contracts.tenant.*;
import com.feige.v2.web.rest.admin.V2AdminErrandOrderController;
import com.feige.v2.infrastructure.db.commerce.JooqErrandRiskSignalRepository;
import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class AdminErrandRiskHttpIT {
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    private static final Instant NOW = Instant.parse("2026-10-01T10:09:00.123456Z");

    @Test
    void riskReadUsesOneSqlPerHttpPageAndClearsResolvedRisk() throws Exception {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var count = new java.util.concurrent.atomic.AtomicInteger();
        var measured = DSL.using(dsl.configuration().deriveAppending(
                new org.jooq.impl.CallbackExecuteListener().onExecuteStart(context -> count.incrementAndGet())));
        var delay = java.time.Duration.ofMinutes(10);
        var orders = new JooqErrandOrderRepository(dsl);
        var read = mock(ErrandApplicationService.class);
        when(read.rescueSummaryPage(eq(9231L), isNull(), isNull(), anyInt(), eq(NOW)))
                .thenAnswer(call -> orders.rescueSummaryPage(9231L, null, null, call.getArgument(3), NOW, delay));
        var controller = new V2AdminErrandOrderController(read, mock(ErrandEvidenceService.class),
                mock(ErrandLocationService.class), mock(ErrandContactService.class), mock(ErrandReceiptCodeService.class),
                mock(com.feige.v2.platform.operation.AdminAuditService.class), com.feige.v2.kernel.time.TimeProvider.fixed(NOW),
                mock(com.feige.v2.platform.media.MediaApplicationService.class), mock(ErrandSlaTaskService.class),
                new com.feige.v2.commerce.application.ErrandAdminRiskRead(
                        new JooqErrandRiskSignalRepository(measured, delay)));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        security.setAuthentication(new com.feige.v2.web.security.V2Principal(
                new ActiveTenant(PublicId.random(), 9231L, 9231L, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of()),
                mock(com.feige.v2.identity.domain.TokenClaims.class)));
        try {
            for (int i = 0; i < 100; i++) seedPaid(dsl, 9231L);
            seedPaid(dsl, 9232L);
            for (var limit : java.util.List.of(20, 100)) {
                count.set(0);
                mvc.perform(get("/api/v2/admin/errand/rescue-queue").param("limit", Integer.toString(limit)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items.length()").value(limit))
                        .andExpect(jsonPath("$.items[0].riskSignals[0].kind").value("ACCEPT_DUE_SOON"))
                        .andExpect(jsonPath("$.items[0].riskSignals[0].machineDeadline").exists())
                        .andExpect(jsonPath("$.items[0].openSlaTasks").isEmpty());
                assertThat(count.get()).as("risk projection SQL per page of %d", limit).isOne();
            }
            dsl.execute("UPDATE errand_order SET order_state='ACCEPTED',rider_id=id,accepted_at=? WHERE tenant_id=9231", utc(NOW));
            mvc.perform(get("/api/v2/admin/errand/rescue-queue")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private static PublicId seedPaid(DSLContext dsl, long tenant) {
        var id = PublicId.random();
        var key = UuidBytes.toBytes(id.uuid());
        var paid = utc(NOW.minusSeconds(540));
        dsl.execute("""
                INSERT INTO errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                    distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                    payer_account_id,holding_account_id,currency,pickup_point,deliver_to_point,order_state,
                    payment_state,settlement_state,paid_at,accept_window_minutes,version,created_at,updated_at)
                VALUES (?,?,?,?,?,1,800,?,?,'DELIVERY',100,100,?,?,'CNY','a','b','PAID','PAID',
                    'NOT_SETTLED',?,10,1,?,?)
                """, key, tenant, id.value(), key, key, paid, paid.plusHours(4), key, key, paid, paid, paid);
        return id;
    }

    private static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }
}
