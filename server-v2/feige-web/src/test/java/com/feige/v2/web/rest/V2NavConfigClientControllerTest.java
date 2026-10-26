package com.feige.v2.web.rest;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.NavConfigService;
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
 * 底部导航配置下发（V107）：{@code GET /api/v2/nav-config}。
 *
 * <p>覆盖：下发行内的全局样式 + 槽位列表 + 版本；媒体图标引用原样透传（端上换签）；
 * 未认证 401（该路由不在公开集，与 forum-settings/client 同口径）。
 */
@DisplayName("底部导航配置 · client 下发")
class V2NavConfigClientControllerTest {

    private static final PublicId ACTOR = PublicId.random();
    private static final long TENANT_A = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private NavConfigService navConfig;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        navConfig = mock(NavConfigService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACTOR, TENANT_A, TENANT_A, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", ACTOR, PublicId.random(), TENANT_A, 1L, TENANT_A, ActorRole.STUDENT,
                        T0, T0.plusSeconds(900))));

        JsonMapper mapper = JsonMapper.builder().addModule(new V2ValueJsonModule()).build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2NavConfigClientController(navConfig))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("GET /nav-config：返回 items + 全局样式 + version；media 引用原样透传")
    void shipsConfig() throws Exception {
        var config = new NavConfigService.NavConfig(List.of(
                new NavConfigService.NavItem("home", "首页", "home", null, null, null, null,
                        "/v2/pages/feed/index", false, null),
                new NavConfigService.NavItem("errand", "跑腿", "media:11111111-2222-3333-4444-555555555555",
                        null, 56, "#333333", "#ff6b00", "/v2/pages/errand/index", false, null)),
                "#ffffff", "#999999", "#141414", 120, "black");
        when(navConfig.current()).thenReturn(new NavConfigService.Resolved(config, 7L, T0));

        mvc.perform(get("/api/v2/nav-config").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(7))
                .andExpect(jsonPath("$.height").value(120))
                .andExpect(jsonPath("$.backgroundColor").value("#ffffff"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].icon").value("media:11111111-2222-3333-4444-555555555555"))
                .andExpect(jsonPath("$.items[1].iconSize").value(56));
    }

    @Test
    @DisplayName("未认证 → 401（该路由不在公开集），不进服务")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/nav-config"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(navConfig);
    }
}
