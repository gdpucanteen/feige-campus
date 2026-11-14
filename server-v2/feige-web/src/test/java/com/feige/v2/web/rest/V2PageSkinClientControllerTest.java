package com.feige.v2.web.rest;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.PageSkinService;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 原生页皮肤下发（V159）：{@code GET /api/v2/page-skins}。
 * 覆盖：pageKey → 令牌 map + version；未配置时 skins 为空对象；未认证 401。
 */
@DisplayName("原生页皮肤 · client 下发")
class V2PageSkinClientControllerTest {

    private static final PublicId ACTOR = PublicId.random();
    private static final long TENANT_A = 101L;
    private static final Instant T0 = Instant.parse("2026-11-09T00:00:00Z");

    private PageSkinService pageSkin;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        pageSkin = mock(PageSkinService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACTOR, TENANT_A, TENANT_A, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", ACTOR, PublicId.random(), TENANT_A, 1L, TENANT_A, ActorRole.STUDENT,
                        T0, T0.plusSeconds(900))));

        JsonMapper mapper = JsonMapper.builder().addModule(new V2ValueJsonModule()).build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2PageSkinClientController(pageSkin))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("GET /page-skins：返回 pageKey → 令牌 + version")
    void shipsCatalog() throws Exception {
        when(pageSkin.current()).thenReturn(new PageSkinService.Resolved(
                Map.of("feed", Map.of("bg", "#101010", "radiusMd", "20")), 4L, T0));

        mvc.perform(get("/api/v2/page-skins").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.skins.feed.bg").value("#101010"))
                .andExpect(jsonPath("$.skins.feed.radiusMd").value("20"));
    }

    @Test
    @DisplayName("未配置：skins 为空对象，version 0")
    void emptyCatalog() throws Exception {
        when(pageSkin.current()).thenReturn(new PageSkinService.Resolved(Map.of(), 0L, T0));

        mvc.perform(get("/api/v2/page-skins").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skins").isMap())
                .andExpect(jsonPath("$.version").value(0));
    }

    @Test
    @DisplayName("未认证 → 401（不在公开集）")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/page-skins"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(pageSkin);
    }
}
