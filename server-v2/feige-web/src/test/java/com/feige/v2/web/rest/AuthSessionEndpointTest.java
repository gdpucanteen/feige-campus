package com.feige.v2.web.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.DeviceSessionView;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.RevocationReason;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * GET /api/v2/auth/sessions/{sessionId}（契约 {@code getAuthSession}）的交付面行为：
 * 本人查得 200 全字段；他人会话/不存在/畸形 ID 一律 404；未认证 401 且请求不进入业务。
 *
 * <p>无容器：standalone MockMvc + 真过滤器链（trace → 认证），应用服务用 Mockito 替身。
 * 认证语义本身由 {@code GatewayGateAndTraceFilterTest} 与 identity 模块测试把守，这里只验证接线。
 */
@DisplayName("GET /api/v2/auth/sessions/{sessionId}")
class AuthSessionEndpointTest {

    private static final PublicId ACTOR = PublicId.random();
    private static final PublicId SESSION = PublicId.random();
    private static final PublicId TOKEN_SESSION = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant EXPIRES = T0.plusSeconds(900);

    private IdentityApplicationService identity;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        identity = mock(IdentityApplicationService.class);
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        StudentVerificationApplicationService profiles = mock(StudentVerificationApplicationService.class);

        ActiveTenant actor = new ActiveTenant(ACTOR, 101L, 101L, ActorRole.STUDENT, 1L, null);
        TokenClaims claims = new TokenClaims("token-1", ACTOR, TOKEN_SESSION, 101L, 1L, 1L,
                ActorRole.STUDENT, T0, EXPIRES);
        when(tenants.authenticate("good-token")).thenReturn(new AuthenticatedRequest(actor, claims));
        when(tenants.authenticate("stale-token"))
                .thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销（登出或封禁）"));

        ObjectMapper viewMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());

        mvc = MockMvcBuilders.standaloneSetup(new AuthController(identity, tenants, profiles))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    private DeviceSessionView ownedSessionView() {
        return new DeviceSessionView(SESSION, PublicId.random(), "dev-phone", "我的手机", 2, 101L, 3L,
                true, true, null, T0, EXPIRES);
    }

    @Test
    @DisplayName("本人查得 200：契约 AuthSession 形状（id/deviceName/status/current/tenantId/时间戳）")
    void returnsFullSessionViewForOwner() throws Exception {
        when(identity.getDeviceSession(any(), any(), eq(SESSION))).thenReturn(ownedSessionView());

        mvc.perform(get("/api/v2/auth/sessions/" + SESSION.value())
                        .header("Authorization", "Bearer good-token")
                        .header(TraceIdFilter.HEADER, "4bf92f3577b34da6a3ce929d0e0e4736"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(SESSION.value()))
                .andExpect(jsonPath("$.deviceName").value("我的手机"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.current").value(true))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                // 会话行没有"最后一次活跃"的事实源（只有 issuedAt/expiresAt），
                // 拿签发时间冒充会让用户以为这台设备今天还在用 ⇒ 整个键缺席才是诚实答案。
                .andExpect(jsonPath("$.lastSeenAt").doesNotExist())
                // 契约外的内部事实不得顺手下发：generation 是会话代次、deviceId 是设备标识，
                // 一旦出现在报文里就成了前端依赖的隐式契约。
                .andExpect(jsonPath("$.generation").doesNotExist())
                .andExpect(jsonPath("$.deviceId").doesNotExist())
                .andExpect(jsonPath("$.expiresAt").doesNotExist())
                .andExpect(jsonPath("$.active").doesNotExist());
    }

    @Test
    @DisplayName("已撤销会话出 REVOKED、过期但未撤销出 EXPIRED：客户端据此分''被踢'与'该重登'")
    void revokedAndExpiredSessionsAreDistinguishable() throws Exception {
        when(identity.getDeviceSession(any(), any(), eq(SESSION)))
                .thenReturn(new DeviceSessionView(SESSION, PublicId.random(), "dev-phone", "我的手机", 2, 101L, 3L,
                        false, false, RevocationReason.LOGOUT, T0, EXPIRES));
        mvc.perform(get("/api/v2/auth/sessions/" + SESSION.value())
                        .header("Authorization", "Bearer good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"));

        when(identity.getDeviceSession(any(), any(), eq(SESSION)))
                .thenReturn(new DeviceSessionView(SESSION, PublicId.random(), "dev-phone", "我的手机", 2, 101L, 3L,
                        false, false, null, T0, EXPIRES));
        mvc.perform(get("/api/v2/auth/sessions/" + SESSION.value())
                        .header("Authorization", "Bearer good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"));
    }

    @Test
    @DisplayName("他人会话 404（RESOURCE_NOT_FOUND），错误信封带 traceId")
    void foreignSessionAnswers404() throws Exception {
        when(identity.getDeviceSession(any(), any(), eq(SESSION)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("设备会话不存在"));

        mvc.perform(get("/api/v2/auth/sessions/" + SESSION.value())
                        .header("Authorization", "Bearer good-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("畸形会话 ID 也是 404：不给探测者区分“不存在”与“格式错”的信号")
    void malformedSessionIdAnswers404() throws Exception {
        mvc.perform(get("/api/v2/auth/sessions/not-a-uuid")
                        .header("Authorization", "Bearer good-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verifyNoInteractions(identity);
    }

    @Test
    @DisplayName("未认证 401（TENANT_CONTEXT_MISSING），请求不进入 Controller")
    void missingTokenAnswers401() throws Exception {
        mvc.perform(get("/api/v2/auth/sessions/" + SESSION.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(identity);
    }

    @Test
    @DisplayName("失效令牌 401（AUTH_TOKEN_REVOKED）：公开豁免不等于忽略坏令牌")
    void revokedTokenAnswers401() throws Exception {
        mvc.perform(get("/api/v2/auth/sessions/" + SESSION.value())
                        .header("Authorization", "Bearer stale-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED"));
        verifyNoInteractions(identity);
    }
}
