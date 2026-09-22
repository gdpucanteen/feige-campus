package com.feige.v2.web.rest.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.platform.ai.AiApplicationService;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiUsageRecord;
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
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * AI 两条路由的交付面行为（V24 转真后的口径）：
 * <ul>
 *   <li>POST /ai/conversations：合法请求 201 直出用例结果；contextTargetType=CONTENT/COURSE
 *       仍 503（绑定收窄通道未实现，fail-closed，绝不静默按 NONE 建）；</li>
 *   <li>GET /ai/usage：200 契约页（conversationId/scene 由事实回填，REFUND_PENDING 折叠进
 *       CHARGED，quotaRemaining 是 money 侧事实故不下发）；</li>
 *   <li>两条路由的请求形状验收（scene 白名单、title 上限、limit/cursor/conversationId）与
 *       登录门槛先于一切业务行为。</li>
 * </ul>
 * 最值钱的断言是"503 的响应里没有编造出来的会话"与"下发字段全部有事实来源"：
 * 前者挡"返回 201 + 猜一个 scene"，后者挡交付层替其它上下文拼事实。
 */
@DisplayName("AI REST 交付面（V24 转真：201/200 + 绑定 fail-closed）")
class V2AiControllerTest {

    private static final PublicId CONVERSATION_ID = PublicId.random();
    private static final PublicId STUDENT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private AiApplicationService ai;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TenantApplicationService tenants = mock(TenantApplicationService.class);
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", STUDENT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.STUDENT, T0,
                        T0.plusSeconds(900))));
        when(tenants.authenticate("stale-token")).thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));
        ai = mock(AiApplicationService.class);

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
        // 会话创建与用量列表两条路由不触碰钱包/认证快照，替身兜底即可
        // （集成合并：V2GatewayProperties 第 5 分量 writeGateFile 来自 L8；控制器 3 参测试便利
        // 构造器来自本线族的流式演进，无参构造在合并树上已不存在。）
        mvc = MockMvcBuilders.standaloneSetup(new V2AiController(ai,
                        mock(WalletApplicationService.class),
                        mock(StudentVerificationApplicationService.class)))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    private static AiConversation conversation(String scene) {
        return new AiConversation(CONVERSATION_ID, TENANT, STUDENT, "期末复习", true, "ACTIVE", T0, 1L,
                scene, null, null);
    }

    @Test
    @DisplayName("POST /ai/conversations：合法请求 201，scene/title 原样交用例，schoolContext 固定 true")
    void createConversationReturnsCreated() throws Exception {
        when(ai.openConversation(any(ActiveTenant.class), any(AiApplicationService.OpenConversationCommand.class)))
                .thenReturn(conversation("RAG_QA"));

        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "ai-conv-20260301-01")
                        .contentType("application/json")
                        .content("{\"scene\":\"RAG_QA\",\"title\":\"期末复习\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(CONVERSATION_ID.value()))
                .andExpect(jsonPath("$.scene").value("RAG_QA"))
                .andExpect(jsonPath("$.title").value("期末复习"))
                .andExpect(jsonPath("$.state").value("ACTIVE"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.quotaRemaining").doesNotExist());

        ArgumentCaptor<AiApplicationService.OpenConversationCommand> cmd =
                ArgumentCaptor.forClass(AiApplicationService.OpenConversationCommand.class);
        verify(ai).openConversation(any(ActiveTenant.class), cmd.capture());
        org.assertj.core.api.Assertions.assertThat(cmd.getValue().scene()).isEqualTo("RAG_QA");
        org.assertj.core.api.Assertions.assertThat(cmd.getValue().title()).isEqualTo("期末复习");
        assertThat(cmd.getValue().schoolContext()).isTrue();
    }

    @Test
    @DisplayName("POST /ai/conversations：绑定 CONTENT/COURSE 上下文仍 503（通道未实现，fail-closed）")
    void contextBoundConversationAlsoRefused() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"scene\":\"RAG_QA\",\"contextTargetType\":\"CONTENT\",\"contextTargetId\":\""
                                + CONVERSATION_ID.value() + "\"}"))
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
    @DisplayName("GET /ai/usage：200 契约页，conversationId/scene 按事实回填，quotaRemaining 不下发")
    void listUsageReturnsContractPage() throws Exception {
        AiUsageRecord row = AiUsageRecord.charged(PublicId.random(), TENANT, STUDENT, "openai", "gpt-4o-mini",
                Money.ofCnyMinor(150L), CONVERSATION_ID, "turn-1", T0);
        when(ai.usagesOfAccount(any(ActiveTenant.class), eq(STUDENT), isNull(), isNull(Instant.class),
                isNull(PublicId.class), eq(20)))
                .thenReturn(new AiApplicationService.AiUsagePage(List.of(row), false));
        when(ai.conversationsOf(any())).thenReturn(List.of(conversation("RAG_QA")));

        mvc.perform(get("/api/v2/ai/usage").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(row.id().value()))
                .andExpect(jsonPath("$.items[0].conversationId").value(CONVERSATION_ID.value()))
                .andExpect(jsonPath("$.items[0].scene").value("RAG_QA"))
                .andExpect(jsonPath("$.items[0].status").value("CHARGED"))
                .andExpect(jsonPath("$.items[0].chargedUnits").value(150))
                .andExpect(jsonPath("$.items[0].refundedUnits").value(0))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.quotaRemaining").doesNotExist());
    }

    @Test
    @DisplayName("GET /ai/usage：空页也是 200（items 空数组），不为了凑数据编造用量行")
    void listUsageEmptyPageIsStillOk() throws Exception {
        when(ai.usagesOfAccount(any(ActiveTenant.class), eq(STUDENT), isNull(), isNull(Instant.class),
                isNull(PublicId.class), eq(20)))
                .thenReturn(new AiApplicationService.AiUsagePage(List.of(), false));

        mvc.perform(get("/api/v2/ai/usage").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("GET /ai/usage：limit 越出 1~100 与非法 conversationId 都是 400，不混进业务")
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
