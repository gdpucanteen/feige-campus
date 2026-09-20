package com.feige.v2.web.rest.ai;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.config.V2ValueJsonModule;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2AuthenticationFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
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
 * AI 两条路由的交付面行为：都<b>必须</b>显式 503（原因逐条写在 {@link V2AiController} 类注释——
 * 没有开会话/列用量的用例，且 {@code scene}、{@code conversationId} 两个契约必填字段在领域与表里
 * 都没有落点）。
 *
 * <p>这里最值钱的断言是"503 的响应里没有编造出来的会话/用量"以及"限额与 ID 形状先于拒绝被守住"：
 * 前者挡的是"返回 201 + 猜一个 scene"这种在纠纷里才会暴露的错；后者保证接线时只需要替换方法体，
 * 请求形状的验收已经在这里落地。本类不需要任何应用服务替身——交付层今天不依赖它们。
 */
@DisplayName("AI REST 交付面（能力未装配，诚实 503）")
class V2AiControllerTest {

    private static final PublicId CONVERSATION = PublicId.random();
    private static final PublicId STUDENT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", STUDENT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.STUDENT, T0,
                        T0.plusSeconds(900))));
        when(tenants.authenticate("stale-token")).thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));

        // JSON 口径照抄 application.yml：non_null（没事实的字段整个键不出现）、
        // fail-on-unknown-properties（防 Mass Assignment）、RFC3339 时间。
        ObjectMapper viewMapper = new ObjectMapper()
                .registerModule(new V2ValueJsonModule())
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        mvc = MockMvcBuilders.standaloneSetup(new V2AiController())
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    @Test
    @DisplayName("POST /ai/conversations：合法请求也 503，不返回一个猜出来的 scene")
    void createConversationRefusesHonestly() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "ai-conv-20260301-01")
                        .contentType("application/json")
                        .content("{\"scene\":\"RAG_QA\",\"title\":\"期末复习\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.retryable").value(false))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.scene").doesNotExist())
                .andExpect(jsonPath("$.state").doesNotExist());
    }

    @Test
    @DisplayName("POST /ai/conversations：绑定 CONTENT/COURSE 上下文的会话同样拒绝（表里没有该列）")
    void contextBoundConversationAlsoRefused() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"scene\":\"RAG_QA\",\"contextTargetType\":\"CONTENT\",\"contextTargetId\":\""
                                + CONVERSATION.value() + "\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("上下文绑定")));
    }

    @Test
    @DisplayName("POST /ai/conversations：scene 必填、枚举取值域与 title 80 字上限都按契约收紧")
    void createConversationValidatesContractShape() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"title\":\"没有场景\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"scene\":\"WRITE_MY_HOMEWORK\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"scene\":\"SUMMARY\",\"title\":\"" + "长".repeat(81) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("GET /ai/usage：200 空页也不行——用量行给不出契约必填的 conversationId")
    void listUsageRefusesHonestly() throws Exception {
        mvc.perform(get("/api/v2/ai/usage").header("Authorization", "Bearer student-token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.items").doesNotExist())
                .andExpect(jsonPath("$.quotaRemaining").doesNotExist());
    }

    @Test
    @DisplayName("GET /ai/usage：limit 越出 1~100 与非法 conversationId 都是 400，不混进 503")
    void listUsageValidatesQueryShape() throws Exception {
        mvc.perform(get("/api/v2/ai/usage").param("limit", "0")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/ai/usage").param("limit", "101")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/ai/usage").param("conversationId", "not-a-uuid")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/ai/usage").param("cursor", "bad cursor!")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("两条路由都要求登录：匿名 401，被撤销的令牌 401")
    void bothRoutesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/ai/usage"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        mvc.perform(post("/api/v2/ai/conversations").contentType("application/json")
                        .content("{\"scene\":\"SUMMARY\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        mvc.perform(get("/api/v2/ai/usage").header("Authorization", "Bearer stale-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REVOKED"));
    }
}
