package com.feige.v2.web.rest.money;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 对账结果路由的交付面行为。
 *
 * <p>这里<b>没有 happy path 可测</b>：契约要的"业务日批次聚合"在 V2 资金域里没有事实来源
 * （对账是按单笔订单现算、不落库的即席动作，也没有按业务日枚举订单的读出口），
 * 所以本类的"正常路径"就是<b>已认证 + 合法业务日 → 503 CAPABILITY_NOT_CONFIGURED</b>，
 * 并且用 {@code doesNotExist} 钉死"绝不下发一份看起来对平了的空报告"。
 * 参数形状与认证前置仍然如实生效：非法日期 400、{@code topN} 越界 400、未登录 401，
 * 能力缺口的 503 不允许变成匿名请求的探测面。
 */
@DisplayName("业务日对账结果交付面（诚实未装配）")
class V2ReconciliationControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2MoneyEndpointHarness.mvc(new V2ReconciliationController(), V2MoneyEndpointHarness.tenants());
    }

    @Test
    @DisplayName("GET /reconciliation/runs/2026-03-01：已认证也只给 503，不下发任何聚合数字")
    void reportsTheMissingBatchFact() throws Exception {
        mvc.perform(get("/api/v2/reconciliation/runs/2026-03-01")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.message").value(containsString("批次")))
                .andExpect(jsonPath("$.businessDate").doesNotExist())
                .andExpect(jsonPath("$.checkedCount").doesNotExist())
                .andExpect(jsonPath("$.differenceCount").doesNotExist())
                .andExpect(jsonPath("$.channelTotalAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.localTotalAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.state").doesNotExist());
    }

    @Test
    @DisplayName("GET /reconciliation/runs/{date}：channel 与 topN 参数照常绑定，仍在能力缺口处失败")
    void optionalParametersStillBind() throws Exception {
        mvc.perform(get("/api/v2/reconciliation/runs/2026-03-01")
                        .header("Authorization", "Bearer student-token")
                        .param("channel", "WECHAT")
                        .param("topN", "20"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
    }

    @Test
    @DisplayName("GET /reconciliation/runs/{date}：非法业务日与越界 topN 都是 400，不是 503")
    void validatesParameterShapeBeforeTheCapabilityGap() throws Exception {
        mvc.perform(get("/api/v2/reconciliation/runs/2026-13-45")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/reconciliation/runs/not-a-date")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/reconciliation/runs/2026-03-01")
                        .header("Authorization", "Bearer student-token")
                        .param("topN", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/reconciliation/runs/2026-03-01")
                        .header("Authorization", "Bearer student-token")
                        .param("topN", "201"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("GET /reconciliation/runs/{date} 未认证 401：先过身份闸门再暴露能力缺口")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/reconciliation/runs/2026-03-01"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }
}
