package com.feige.v2.web.rest.lowcode;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 低代码运行时拉取端点测试（工程手册 §7.3/§7.4）。
 * standalone MockMvc + 真认证过滤器（无容器）；token 语义与 admin 台架一致。
 */
@DisplayName("V2LowcodeRuntimeController：/api/v2/lowcode/pages/{pageKey}/runtime")
class V2LowcodeRuntimeControllerTest {

    private static final Instant T0 = Instant.parse("2026-09-30T00:00:00Z");
    private static final long TENANT_A = 101L;
    private static final PublicId ACTOR = PublicId.random();

    private final PagePublisher pages = mock(PagePublisher.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new com.feige.v2.contracts.tenant.ActiveTenant(ACTOR, TENANT_A, TENANT_A, ActorRole.STUDENT, 1L, null),
                claims(ActorRole.STUDENT)));
        when(tenants.authenticate("stale-token"))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2LowcodeRuntimeController(pages))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    private TokenClaims claims(ActorRole role) {
        return new TokenClaims("token-1", ACTOR, PublicId.random(), TENANT_A, 1L, TENANT_A, role, T0, T0.plusSeconds(900));
    }

    @Test
    @DisplayName("已登录用户取到线上版本：pageKey/releaseId/revision/schema/publishedAt 同形出参")
    void servesPublishedRuntimePage() throws Exception {
        when(pages.publishedRuntimePage(any(), eq("home"))).thenReturn(new PagePublisher.RuntimePage(
                "home", "rel_20260930_0001", 3, "{\"schemaVersion\":\"3.0\"}", T0));

        mvc.perform(get("/api/v2/lowcode/pages/home/runtime").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageKey").value("home"))
                .andExpect(jsonPath("$.releaseId").value("rel_20260930_0001"))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.schema").value("{\"schemaVersion\":\"3.0\"}"))
                .andExpect(jsonPath("$.publishedAt").value("2026-09-30T00:00:00Z"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("ETag", "\"rel_20260930_0001\""))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("Cache-Control", "private, max-age=60"));
    }

    @Test
    @DisplayName("If-None-Match 命中 releaseId → 304 且不返 body；换版后旧 ETag 仍 200")
    void etagConditionalGet() throws Exception {
        when(pages.publishedRuntimePage(any(), eq("home"))).thenReturn(new PagePublisher.RuntimePage(
                "home", "rel_20260930_0001", 3, "{\"schemaVersion\":\"3.0\"}", T0));

        mvc.perform(get("/api/v2/lowcode/pages/home/runtime")
                        .header("Authorization", "Bearer student-token")
                        .header("If-None-Match", "\"rel_20260930_0001\""))
                .andExpect(status().isNotModified())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("ETag", "\"rel_20260930_0001\""));

        when(pages.publishedRuntimePage(any(), eq("home"))).thenReturn(new PagePublisher.RuntimePage(
                "home", "rel_20260930_0002", 4, "{\"schemaVersion\":\"3.0\"}", T0));
        mvc.perform(get("/api/v2/lowcode/pages/home/runtime")
                        .header("Authorization", "Bearer student-token")
                        .header("If-None-Match", "\"rel_20260930_0001\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releaseId").value("rel_20260930_0002"));
    }

    @Test
    @DisplayName("没有线上版本 → 404 RESOURCE_NOT_FOUND（端侧走安全兜底）")
    void missingReleaseIs404() throws Exception {
        when(pages.publishedRuntimePage(any(), eq("ghost")))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.RESOURCE_NOT_FOUND.of("页面没有已发布版本: ghost"));

        mvc.perform(get("/api/v2/lowcode/pages/ghost/runtime").header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("pageKey 形态非法 → 400")
    void rejectsMalformedPageKey() throws Exception {
        mvc.perform(get("/api/v2/lowcode/pages/Bad_Key/runtime").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("未认证 → 401（默认不做 public path）")
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/lowcode/pages/home/runtime"))
                .andExpect(status().isUnauthorized());
    }
}
