package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.port.AdminErrandRiderFinanceReadPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class V2AdminErrandRiderFinanceControllerTest {
    private AdminErrandRiderFinanceReadPort finance;
    private RiderApplicationService riders;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        finance = mock(AdminErrandRiderFinanceReadPort.class);
        riders = mock(RiderApplicationService.class);
        mvc = V2AdminEndpointHarness.mvc(new V2AdminErrandRiderFinanceController(finance, riders),
                V2AdminEndpointHarness.tenants());
    }

    @Test
    void returnsSameTenantSummaryAfterValidatingRiderProfile() throws Exception {
        PublicId riderId = PublicId.random();
        when(riders.adminLifetimeEarnings(any(), eq(riderId)))
                .thenReturn(new RiderApplicationService.EarningsBucketView(2, 900));
        when(finance.summary(anyLong(), eq(riderId))).thenReturn(new AdminErrandRiderFinanceReadPort.Summary(
                Money.ofMinor(450, "CNY"), Money.ofMinor(900, "CNY"), Money.ofMinor(200, "CNY"),
                Money.ofMinor(125, "CNY")));

        mvc.perform(get("/api/v2/admin/errand/riders/{id}/finance", riderId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderId").value(riderId.value()))
                .andExpect(jsonPath("$.pendingEarningMinor").value(450))
                .andExpect(jsonPath("$.settledEarningMinor").value(900))
                .andExpect(jsonPath("$.compensationMinor").value(200))
                .andExpect(jsonPath("$.deductionMinor").value(125))
                .andExpect(jsonPath("$.currency").value("CNY"));
        verify(finance).summary(101L, riderId);
    }

    @Test
    void financeReadRequiresAdminAuthentication() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/riders/{id}/finance", PublicId.random().value()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(finance, riders);
    }

    @Test
    void invalidRiderIdIsRejectedBeforeAnyFinanceOrProfileRead() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/riders/not-a-public-id/finance")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(finance, riders);
    }

    @Test
    void missingRiderProfileStopsBeforeFinanceAggregation() throws Exception {
        PublicId riderId = PublicId.random();
        when(riders.adminLifetimeEarnings(any(), eq(riderId)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("未找到骑手档案"));

        mvc.perform(get("/api/v2/admin/errand/riders/{id}/finance", riderId.value())
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());

        verify(riders).adminLifetimeEarnings(any(), eq(riderId));
        verify(finance, never()).summary(anyLong(), any());
    }
}
