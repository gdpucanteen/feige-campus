package com.feige.v2.web.rest.commerce;

import java.util.Optional;

import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 悬赏建议价交付面（V100/P0-3）：公式结果按契约形状出、越界距离 400、未发布策略 503 fail-closed。
 */
class V2ErrandQuoteControllerTest {

    private ErrandFulfillmentConfigService fulfillmentConfigs;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        fulfillmentConfigs = Mockito.mock(ErrandFulfillmentConfigService.class);
        mvc = V2CommerceEndpointHarness.mvc(new V2ErrandQuoteController(fulfillmentConfigs),
                V2CommerceEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /errand/quote → 200，公式结果 + 区间 + 公式版本 + 时效预估 + CNY + 本校价值声明上限")
    void quoteOk() throws Exception {
        when(fulfillmentConfigs.quote(Mockito.any(ActiveTenant.class), Mockito.eq(3600)))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.QuoteView(600, 350, 950, 4, "V1", 35,
                        300_000L)));
        mvc.perform(get("/api/v2/errand/quote")
                        .header("Authorization", "Bearer student-token")
                        .param("distanceMeters", "3600"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestedFeeMinor").value(600))
                .andExpect(jsonPath("$.minFeeMinor").value(350))
                .andExpect(jsonPath("$.maxFeeMinor").value(950))
                .andExpect(jsonPath("$.distanceKmBilled").value(4))
                .andExpect(jsonPath("$.formulaVersion").value("V1"))
                .andExpect(jsonPath("$.etaMinutes").value(35))
                .andExpect(jsonPath("$.currency").value("CNY"))
                .andExpect(jsonPath("$.itemValueCeilingMinor").value(300000));
    }

    @Test
    @DisplayName("距离越界（50001m）→ 400；未发布策略 → 503 CAPABILITY_NOT_CONFIGURED")
    void quoteGuards() throws Exception {
        when(fulfillmentConfigs.quote(Mockito.any(ActiveTenant.class), Mockito.eq(0)))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.QuoteView(350, 350, 950, 1, "V1", 15,
                        500_000L)));
        mvc.perform(get("/api/v2/errand/quote")
                        .header("Authorization", "Bearer student-token")
                        .param("distanceMeters", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minFeeMinor").value(350))
                .andExpect(jsonPath("$.maxFeeMinor").value(950))
                .andExpect(jsonPath("$.distanceKmBilled").value(1));

        when(fulfillmentConfigs.quote(Mockito.any(ActiveTenant.class), Mockito.eq(50_000)))
                .thenReturn(Optional.of(new ErrandFulfillmentConfigService.QuoteView(950, 350, 950, 50, "V1", 270,
                        500_000L)));
        mvc.perform(get("/api/v2/errand/quote")
                        .header("Authorization", "Bearer student-token")
                        .param("distanceMeters", "50000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.distanceKmBilled").value(50));

        mvc.perform(get("/api/v2/errand/quote")
                        .header("Authorization", "Bearer student-token")
                        .param("distanceMeters", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/errand/quote")
                        .header("Authorization", "Bearer student-token")
                        .param("distanceMeters", "50001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        when(fulfillmentConfigs.quote(Mockito.any(ActiveTenant.class), Mockito.eq(800)))
                .thenReturn(Optional.empty());
        mvc.perform(get("/api/v2/errand/quote")
                        .header("Authorization", "Bearer student-token")
                        .param("distanceMeters", "800"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
    }

    @Test
    @DisplayName("未认证 → 401")
    void quoteRequiresAuth() throws Exception {
        mvc.perform(get("/api/v2/errand/quote").param("distanceMeters", "800"))
                .andExpect(status().isUnauthorized());
    }
}
