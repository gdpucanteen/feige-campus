package com.feige.v2.web.rest.messaging;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 个人隐私设置的交付面行为：两条路由都<b>必须</b>显式 503，一条都不许假装成功。
 *
 * <p>这里最有价值的断言是"没有 2xx"：{@code ProfilePrivacySettingsPort} 今天既无适配器也无组装，
 * 任何 200/204 都意味着交付面在替领域编造一个没人读写的设置行——用户在隐私页关掉"公开我的收藏"，
 * 服务端实际什么都没改。请求形状（契约枚举、minProperties）仍然照常校验，接线时只需替换方法体。
 */
@DisplayName("个人主页隐私设置的 REST 交付面（能力未装配）")
class V2ProfilePrivacyControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2MessagingEndpointHarness.mvc(new V2ProfilePrivacyController());
    }

    @Test
    @DisplayName("GET /profile-privacy：已登录也拿不到设置 → 503 CAPABILITY_NOT_CONFIGURED")
    void readRefusesHonestly() throws Exception {
        mvc.perform(get("/api/v2/profile-privacy").header("Authorization", "Bearer student-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.retryable").value(false));
    }

    @Test
    @DisplayName("PUT /profile-privacy：提交合法设置也拒绝，不回 200 骗客户端")
    void updateRefusesHonestly() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0001").contentType("application/json")
                        .content("{\"directMessagePolicy\":\"FOLLOWERS_ONLY\",\"showFavoritesList\":false}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
    }

    @Test
    @DisplayName("PUT /profile-privacy：空对象是客户端缺陷 → 400，不和 503 混成一类")
    void emptyUpdateIsValidationError() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0002").contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("PUT /profile-privacy：契约外的策略取值 → 400（枚举取值域按契约收紧）")
    void unknownPolicyIsRejected() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0003").contentType("application/json")
                        .content("{\"directMessagePolicy\":\"NOBODY_LIKES_ME\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("PUT /profile-privacy：契约 additionalProperties:false + 全局 fail-on-unknown-properties")
    void unknownPropertyIsRejected() throws Exception {
        mvc.perform(put("/api/v2/profile-privacy").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "privacy-20260301-0004").contentType("application/json")
                        .content("{\"showWalletEntry\":true,\"userId\":\"" + V2MessagingEndpointHarness.STUDENT.value()
                                + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("两条路由都要求登录：匿名先吃 401，不把「能力未配置」当免费探测面")
    void bothRoutesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/profile-privacy")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(put("/api/v2/profile-privacy").contentType("application/json")
                        .content("{\"showWalletEntry\":false}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }
}
