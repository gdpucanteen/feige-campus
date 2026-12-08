package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.ErrandRiderInviteService;
import com.feige.v2.commerce.application.ErrandRiderInviteService.AdminInviteState;
import com.feige.v2.commerce.application.ErrandRiderInviteService.AdminInviteView;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2AdminErrandInviteControllerTest {

    private static final long TENANT = V2AdminEndpointHarness.TENANT_A;
    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");
    private static final PublicId ORDER_ID = PublicId.random();
    private static final PublicId INVITE_ID = PublicId.random();
    private static final PublicId RIDER_ID = PublicId.random();
    private static final PublicId ADMIN_ID = V2AdminEndpointHarness.ADMIN;

    private ErrandRiderInviteService invites;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        invites = mock(ErrandRiderInviteService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminErrandInviteController(invites, mock(AdminAuditService.class)),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void orderOnlyRoleCanSearchAndInviteButCannotOpenMaintenance() throws Exception {
        var permissions = mock(com.feige.v2.identity.application.AdminPermissionService.class);
        when(permissions.effectivePermissions(org.mockito.ArgumentMatchers.any())).thenReturn(
                new com.feige.v2.identity.application.AdminPermissionService.EffectivePermissions(
                        java.util.Set.of("errand.orders"), "CUSTOM", ADMIN_ID, "调度员"));
        mvc = V2AdminEndpointHarness.mvcWithPermissions(V2AdminEndpointHarness.tenants(),
                new com.feige.v2.web.security.AdminPermissionInterceptor(permissions,
                        mock(com.feige.v2.identity.port.AuditTrailPort.class), () -> NOW),
                new V2AdminErrandInviteController(invites, mock(AdminAuditService.class)),
                mock(V2AdminErrandRiderController.class), mock(V2AdminFundsController.class),
                new V2AdminErrandHandoffController(mock(com.feige.v2.commerce.application.ErrandHandoffService.class,
                        org.mockito.Answers.CALLS_REAL_METHODS), mock(AdminAuditService.class)));
        var candidate = new com.feige.v2.commerce.port.RiderEligibilityPort.Candidate(
                RIDER_ID.value(), "骑手", "PRO", true, null);
        when(invites.candidates(TENANT, ORDER_ID, "骑手", null, 20))
                .thenReturn(new ErrandRiderInviteService.CandidatePage(List.of(candidate), null));
        mvc.perform(get("/api/v2/admin/errand/orders/{id}/rider-candidates", ORDER_ID.value()).param("q", "骑手")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].eligibilityReason").value("ELIGIBLE"))
                .andExpect(jsonPath("$.items[0].length()").value(5));
        var invite = new ErrandRiderInvite(INVITE_ID, TENANT, ORDER_ID, RIDER_ID,
                ErrandRiderInvite.State.PENDING, NOW.plusSeconds(3600), ADMIN_ID, NOW, NOW);
        when(invites.invite(org.mockito.ArgumentMatchers.any())).thenReturn(invite);
        when(invites.adminListByOrder(TENANT, ORDER_ID)).thenReturn(List.of(new AdminInviteView(invite,
                AdminInviteState.PENDING, false, List.of())));
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/rider-invites", ORDER_ID.value())
                        .header("Authorization", "Bearer student-token").header("Idempotency-Key", "order-only")
                        .contentType("application/json").content("{\"riderId\":\"" + RIDER_ID.value() + "\"}"))
                .andExpect(status().isOk());
        for (String path : List.of("/errand/riders", "/errand/riders/" + RIDER_ID.value() + "/documents",
                "/errand/riders/" + RIDER_ID.value() + "/earnings", "/funds/ledger", "/errand/orders/" + ORDER_ID.value() + "/handoff/history")) {
            mvc.perform(get("/api/v2/admin" + path).header("Authorization", "Bearer student-token"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @DisplayName("候选列表始终包含契约要求的三个信封键，空游标在末页保留 null")
    void candidateEnvelopeKeepsNullableCursorForEmptyLastAndContinuationPages() throws Exception {
        var candidate = new com.feige.v2.commerce.port.RiderEligibilityPort.Candidate(
                RIDER_ID.value(), "骑手", "PRO", true, null);
        when(invites.candidates(TENANT, ORDER_ID, null, null, 20))
                .thenReturn(new ErrandRiderInviteService.CandidatePage(List.of(), null));
        mvc.perform(get("/api/v2/admin/errand/orders/{id}/rider-candidates", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"nextCursor\":null")))
                .andExpect(jsonPath("$.hasMore").value(false));

        when(invites.candidates(TENANT, ORDER_ID, null, null, 20))
                .thenReturn(new ErrandRiderInviteService.CandidatePage(List.of(candidate), null));
        mvc.perform(get("/api/v2/admin/errand/orders/{id}/rider-candidates", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items[0].riderId").value(RIDER_ID.value()))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"nextCursor\":null")))
                .andExpect(jsonPath("$.hasMore").value(false));

        String cursor = PublicId.random().value();
        when(invites.candidates(TENANT, ORDER_ID, null, null, 20))
                .thenReturn(new ErrandRiderInviteService.CandidatePage(List.of(candidate), cursor));
        mvc.perform(get("/api/v2/admin/errand/orders/{id}/rider-candidates", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.nextCursor").value(cursor)).andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    void passesScopedCommandAndMapsDifferentBodyToConflict() throws Exception {
        var key = com.feige.v2.contracts.idempotency.IdempotencyKey.of("invite-retry");
        var expected = new ErrandRiderInviteService.InviteCommand(TENANT, ORDER_ID, RIDER_ID, ADMIN_ID,
                120, key, "dispatch");
        when(invites.invite(expected)).thenThrow(com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED.of("conflict"));
        mvc.perform(post("/api/v2/admin/errand/orders/{id}/rider-invites", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token").header("Idempotency-Key", key.value())
                        .contentType("application/json").content("""
                                {"riderId":"%s","ttlMinutes":120,"reason":"  dispatch  "}
                                """.formatted(RIDER_ID.value())))
                .andExpect(status().isConflict());
        verify(invites).invite(expected);
    }

    @Test
    @DisplayName("GET 邀约列表返回逐轮追加历史，并且查询租户只来自管理员令牌")
    void listReturnsAppendOnlyInviteHistory() throws Exception {
        Instant expiresAt = NOW.plusSeconds(3_600);
        ErrandRiderInvite invite = new ErrandRiderInvite(INVITE_ID, TENANT, ORDER_ID, RIDER_ID,
                ErrandRiderInvite.State.PENDING, expiresAt, ADMIN_ID, NOW, NOW);
        ErrandRiderInviteEvent event = new ErrandRiderInviteEvent(PublicId.random(), PublicId.random(), TENANT,
                INVITE_ID, ORDER_ID, RIDER_ID, ADMIN_ID,
                ErrandRiderInviteEvent.Type.NOTIFICATION_PUBLISH_FAILED, NOW, expiresAt);
        when(invites.adminListByOrder(TENANT, ORDER_ID))
                .thenReturn(List.of(new AdminInviteView(invite, AdminInviteState.PENDING, false, List.of(event))));

        mvc.perform(get("/api/v2/admin/errand/orders/{id}/rider-invites", ORDER_ID.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].inviteId").value(INVITE_ID.value()))
                .andExpect(jsonPath("$.items[0].events[0].eventId").value(event.eventId().value()))
                .andExpect(jsonPath("$.items[0].events[0].attemptId").value(event.attemptId().value()))
                .andExpect(jsonPath("$.items[0].events[0].type").value("NOTIFICATION_PUBLISH_FAILED"))
                .andExpect(jsonPath("$.items[0].events[0].actorId").value(ADMIN_ID.value()));

        verify(invites).adminListByOrder(eq(TENANT), eq(ORDER_ID));
    }
}
