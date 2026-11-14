package com.feige.v2.web.rest;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.ForumSettingRegistry;
import com.feige.v2.platform.operation.ForumSettingsService;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 论坛设置的 client 键下发：{@code GET /api/v2/forum-settings/client}。
 *
 * <p>只下发注册表里标记为 {@code client=true} 的无敏感展示参数（当前两枚 reaction 键）。
 * 覆盖：投影只含 client 键、未认证 401（该路由不在公开集）。
 */
@DisplayName("论坛设置 · client 键下发")
class V2ForumSettingsClientControllerTest {

    private static final PublicId ACTOR = PublicId.random();
    private static final long TENANT_A = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private ForumSettingsService settings;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        settings = mock(ForumSettingsService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(ACTOR, TENANT_A, TENANT_A, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", ACTOR, PublicId.random(), TENANT_A, 1L, TENANT_A, ActorRole.STUDENT,
                        T0, T0.plusSeconds(900))));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));

        JsonMapper mapper = JsonMapper.builder().addModule(new V2ValueJsonModule()).build();
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new JsonMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2ForumSettingsClientController(settings))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("GET /forum-settings/client：只下发 client 键子集，非 client 键不出现在响应里")
    void shipsOnlyClientKeys() throws Exception {
        // 从注册表默认起步：client=true 的键已扩到交易/提现/跑腿等十余枚，手写四键的旧夹具
        // 会让 clientView 对缺键取到 null 并 500。默认起步既覆盖新键，也保留下方显式覆盖。
        Map<String, Object> values = new HashMap<>(ForumSettingRegistry.DEFAULTS);
        values.put(ForumSettingRegistry.REACTION_PUBLIC_KINDS, "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD");
        values.put(ForumSettingRegistry.REACTION_PRIMARY_KIND, "LIKE");
        values.put(ForumSettingRegistry.FEED_RECOMMEND_MODE, 1);
        values.put(ForumSettingRegistry.MONEY_WITHDRAWAL_MIN_AMOUNT_MINOR, 100);
        values.put(ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE, 20);
        when(settings.current()).thenReturn(new ForumSettingsService.Resolved(values, 3L));

        mvc.perform(get("/api/v2/forum-settings/client")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.values['" + ForumSettingRegistry.REACTION_PRIMARY_KIND + "']")
                        .value("LIKE"))
                // feed.recommendMode 已登记 client=true：随 client 下发小程序（默认 1=ON）
                .andExpect(jsonPath("$.values['" + ForumSettingRegistry.FEED_RECOMMEND_MODE + "']")
                        .value(1))
                // 提现最低金额（2026-11-08 起 client=true）：钱包页前置校验，拉取失败回退 100
                .andExpect(jsonPath("$.values['" + ForumSettingRegistry.MONEY_WITHDRAWAL_MIN_AMOUNT_MINOR + "']")
                        .value(100))
                .andExpect(jsonPath("$.values['" + ForumSettingRegistry.SOCIAL_COMMENT_PAGE_SIZE + "']")
                        .doesNotExist());
    }

    @Test
    @DisplayName("未认证 → 401（该路由不在公开集），不进服务")
    void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/v2/forum-settings/client"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(settings);
    }
}
