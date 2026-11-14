package com.feige.v2.web.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.AccountRecoveryService;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.application.AdminPermissionService.EffectivePermissions;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.feige.v2.web.security.V2Principal;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * GET /api/v2/auth/permissions（契约 {@code authMyPermissions}）的交付面形状：
 *
 * <ul>
 *   <li>BUILTIN：keys + permissions 带目录标签，roleId/roleName 省略（NON_NULL 序列化）；</li>
 *   <li>CUSTOM：额外携带 roleId/roleName（前端"我的有效权限"卡片据此显示来源）；</li>
 *   <li>未登录 401——菜单过滤的数据源也不能对匿名开放。</li>
 * </ul>
 *
 * <p>与 E2E 的分工：E2E 在真栈上证明"指派后 source 翻转 CUSTOM"，这里用替身解析服务
 * 把两种形状的<b>契约字段面</b>钉死（键名、标签来自目录、可选字段的省略语义）。
 */
@DisplayName("GET /auth/permissions：契约形状")
class MyPermissionsEndpointTest {

    private static final PublicId ACTOR = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-10-09T00:00:00Z");

    private AdminPermissionService adminPermissions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        adminPermissions = mock(AdminPermissionService.class);
        var identity = mock(IdentityApplicationService.class);
        var recovery = mock(AccountRecoveryService.class);
        var tenants = mock(TenantApplicationService.class);
        ActiveTenant actor = new ActiveTenant(ACTOR, 101L, 101L, ActorRole.STUDENT, 1L, null);
        TokenClaims claims = new TokenClaims("token-1", ACTOR, PublicId.random(), 101L, 1L, 1L,
                ActorRole.STUDENT, T0, T0.plusSeconds(900));
        when(tenants.authenticate("good-token")).thenReturn(new TenantApplicationService.AuthenticatedRequest(
                actor, claims));

        JsonMapper viewMapper = JsonMapper.builder()
                .addModule(new V2ValueJsonModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .changeDefaultPropertyInclusion(inc -> inc.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        mvc = MockMvcBuilders.standaloneSetup(
                        new V2AccountRecoveryController(recovery, adminPermissions))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(viewMapper))
                .addFilters(new V2AuthenticationFilter(tenants, new JsonMapper(),
                        new V2GatewayProperties(null, false, null, null, null).publicPaths()))
                .build();
    }

    @AfterEach
    void tearDown() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private void login() {
        ActiveTenant tenant = new ActiveTenant(ACTOR, 101L, 101L, ActorRole.STUDENT, 1L, null);
        TokenClaims claims = new TokenClaims("token-1", ACTOR, PublicId.random(), 101L, 1L, 1L,
                ActorRole.STUDENT, T0, T0.plusSeconds(900));
        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(new V2Principal(tenant, claims));
    }

    @Test
    @DisplayName("BUILTIN：keys + permissions 带目录标签，roleId/roleName 省略")
    void builtinShapeOmitsRoleFields() throws Exception {
        login();
        when(adminPermissions.effectivePermissions(any()))
                .thenReturn(EffectivePermissions.builtIn(Set.of("forum.contents", "feedback.manage")));

        mvc.perform(get("/api/v2/auth/permissions").header("Authorization", "Bearer good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("BUILTIN"))
                .andExpect(jsonPath("$.keys.length()").value(2))
                .andExpect(jsonPath("$.permissions.length()").value(2))
                .andExpect(jsonPath("$.permissions[0].key").value("feedback.manage"))
                .andExpect(jsonPath("$.permissions[0].label").value("反馈工单"))
                .andExpect(jsonPath("$.isAdmin").value(false))
                .andExpect(jsonPath("$.roleId").doesNotExist())
                .andExpect(jsonPath("$.roleName").doesNotExist());
    }

    @Test
    @DisplayName("CUSTOM：额外携带 roleId/roleName")
    void customShapeCarriesRoleIdentity() throws Exception {
        login();
        PublicId roleId = PublicId.random();
        when(adminPermissions.effectivePermissions(any()))
                .thenReturn(new EffectivePermissions(Set.of("feedback.manage"), "CUSTOM", roleId, "反馈专员"));

        mvc.perform(get("/api/v2/auth/permissions").header("Authorization", "Bearer good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("CUSTOM"))
                .andExpect(jsonPath("$.roleId").value(roleId.value()))
                .andExpect(jsonPath("$.roleName").value("反馈专员"));
    }

    @Test
    @DisplayName("未登录 401 TENANT_CONTEXT_MISSING，不泄露权限信息")
    void anonymousIs401() throws Exception {
        mvc.perform(get("/api/v2/auth/permissions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }
}
