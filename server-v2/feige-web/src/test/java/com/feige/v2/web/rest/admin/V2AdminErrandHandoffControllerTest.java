package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack.Point;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffLocationFact;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class V2AdminErrandHandoffControllerTest {

    private static final long TENANT = V2AdminEndpointHarness.TENANT_A;
    private static final PublicId ORDER = PublicId.random();
    private static final PublicId FROM_RIDER = PublicId.random();
    private static final PublicId TO_RIDER = PublicId.random();
    private static final Instant NOW = V2AdminEndpointHarness.T0;

    private ErrandHandoffService handoffs;
    private V2AdminEndpointHarness.RecordingAudit audit;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        handoffs = mock(ErrandHandoffService.class);
        audit = new V2AdminEndpointHarness.RecordingAudit();
        mvc = V2AdminEndpointHarness.mvc(new V2AdminErrandHandoffController(handoffs,
                V2AdminEndpointHarness.adminAudit(audit)), V2AdminEndpointHarness.tenants());
    }

    @Test
    void historyReturnsRedactedMetadataAndWritesAnAdminAuditRow() throws Exception {
        Point point = new Point(30.1D, 104.2D, 25, NOW);
        HandoffLocationFact fact = new HandoffLocationFact(TENANT, PublicId.random(), ORDER, "ACCEPTED",
                FROM_RIDER, TO_RIDER, NOW, 1, "consent-v1", NOW, point, point,
                2, "consent-v2", NOW.plusSeconds(30), point, NOW.plusSeconds(7 * 24 * 3600L));
        when(handoffs.locationHistoryForAdmin(anyLong(), any(), any())).thenReturn(List.of(fact));

        mvc.perform(get("/api/v2/admin/errand/orders/{id}/handoff/history", ORDER.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].fromRider").value(FROM_RIDER.value()))
                .andExpect(jsonPath("$.items[0].toRider").value(TO_RIDER.value()))
                .andExpect(jsonPath("$.items[0].fromConsentVersion").value(1))
                .andExpect(jsonPath("$.items[0].toConsentVersion").value(2))
                .andExpect(jsonPath("$.items[0].latitude").doesNotExist())
                .andExpect(jsonPath("$.items[0].fromFirstPoint").doesNotExist());

        verify(handoffs).locationHistoryForAdmin(eq(TENANT), eq(ORDER), any());
        assertThat(audit.appended).hasSize(1);
        assertThat(audit.appended.get(0).action())
                .isEqualTo(AdminAuditService.SensitiveAction.ERRAND_HANDOFF_HISTORY_VIEW.actionCode());
        assertThat(audit.appended.get(0).targetId()).isEqualTo(ORDER);
    }
}
