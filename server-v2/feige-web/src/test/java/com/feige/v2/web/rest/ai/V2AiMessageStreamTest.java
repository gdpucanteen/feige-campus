package com.feige.v2.web.rest.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executor;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.access.VerificationStatus;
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
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.platform.ai.AiApplicationService;
import com.feige.v2.platform.ai.AiCitation;
import com.feige.v2.platform.ai.AiGatewayPort;
import com.feige.v2.platform.ai.AiTurnSession;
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
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * POST /api/v2/ai/conversations/{id}/messages（契约 {@code streamAiMessage}）的交付面行为：
 * <ul>
 *   <li>业务错误（404 会话不存在 / 409 额度不足、会话已关闭）在 <b>异步开始前</b> 同步抛出，
 *       保住契约状态码——流一旦开始就只能以 SSE 帧收尾；</li>
 *   <li>成功路径按契约 {@code AiStreamEvent} 发 {@code ai.chunk}/{@code ai.done} 帧，
 *       每帧带 SSE id（Last-Event-ID 续推的锚），done 带 messageId + 引用 + finishReason；</li>
 *   <li>同 Idempotency-Key 重放不再取流、不重复扣费，直接以既有事实收口；</li>
 *   <li>流中失败发 {@code ai.error} 帧（额度由应用层自动回补）；</li>
 *   <li>客户端提前断开也必须收口（completeTurn 的 client_aborted_before_done 回补），且不再发帧。</li>
 * </ul>
 */
@DisplayName("POST /api/v2/ai/conversations/{id}/messages（SSE 流式回合）")
class V2AiMessageStreamTest {

    private static final PublicId CONVERSATION_ID = PublicId.parse(
            "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f");
    private static final PublicId STUDENT = PublicId.random();
    private static final PublicId MESSAGE_ID = PublicId.random();
    private static final PublicId CITED_CONTENT = PublicId.random();
    private static final PublicId WALLET_ACCOUNT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    private static final String TURN_KEY = "turn-20260301-0001-ab";

    private AiApplicationService ai;
    private WalletApplicationService wallets;
    private StudentVerificationApplicationService profiles;
    private TenantApplicationService tenants;
    private MockMvc mvc;

    /** 同步直跑执行器：pump 在控制器调用栈内完成，MockMvc 拿到的流已收口。 */
    private static final Executor DIRECT = Runnable::run;

    @BeforeEach
    void setUp() {
        ai = mock(AiApplicationService.class);
        wallets = mock(WalletApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        tenants = mock(TenantApplicationService.class);
        mvc = standaloneMvc(DIRECT);
    }

    private MockMvc standaloneMvc(Executor executor) {
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.STUDENT, 1L, null),
                new TokenClaims("token-1", STUDENT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.STUDENT, T0,
                        T0.plusSeconds(900))));
        when(tenants.authenticate("admin-token")).thenReturn(new AuthenticatedRequest(
                new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null),
                new TokenClaims("token-2", STUDENT, PublicId.random(), TENANT, 1L, TENANT, ActorRole.SCHOOL_ADMIN,
                        T0, T0.plusSeconds(900))));
        when(profiles.snapshotFor(eq(STUDENT), eq(TENANT))).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(
                        STUDENT, TENANT, VerificationStatus.VERIFIED, TENANT, SchoolAccessPolicyMode.OFF, 7L, null));
        when(wallets.walletOf(eq(TENANT), eq(STUDENT))).thenReturn(new WalletAccount(
                WALLET_ACCOUNT, TENANT, STUDENT, "CNY",
                Money.ofMinor(5000L, "CNY"), Money.ofMinor(0L, "CNY"), 3L, T0, null));

        ObjectMapper viewMapper = new ObjectMapper()
                .registerModule(new V2ValueJsonModule())
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        V2AuthenticationFilter authentication = new V2AuthenticationFilter(tenants, new ObjectMapper(),
                new V2GatewayProperties(null, false, null, null, null).publicPaths());
        return MockMvcBuilders.standaloneSetup(new V2AiController(ai, wallets, profiles, executor))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter(viewMapper))
                .addFilters(new TraceIdFilter(), authentication)
                .build();
    }

    /** 真实回合编排：两轮 poll（delta → done），completeTurn 成功收口。 */
    private AiTurnSession stubHappyTurn() {
        AiTurnSession session = mock(AiTurnSession.class);
        when(session.replayed()).thenReturn(false);
        when(session.settled()).thenReturn(false, true);
        when(ai.startTurn(any(ActiveTenant.class), any(), any(AiApplicationService.AiTurnCommand.class)))
                .thenReturn(session);
        when(ai.streamTurn(eq(session), anyInt()))
                .thenReturn(List.of(AiGatewayPort.StreamChunk.delta("Hello stream")))
                .thenReturn(List.of(AiGatewayPort.StreamChunk.done()));
        AiUsageRecord usage = mock(AiUsageRecord.class);
        when(usage.messageId()).thenReturn(MESSAGE_ID);
        when(ai.completeTurn(session)).thenReturn(new AiApplicationService.AiTurnOutcome(
                usage, "Hello stream",
                List.of(new AiCitation(PublicId.random(), TENANT, MESSAGE_ID, CITED_CONTENT, 7L, "snippet", T0)),
                AiApplicationService.AiTurnOutcome.Status.SUCCEEDED));
        return session;
    }

    private MvcResult postMessage(MockMvc mockMvc, String accept) throws Exception {
        MvcResult started = mockMvc.perform(
                        post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                                .header("Authorization", "Bearer student-token")
                                .header("Idempotency-Key", TURN_KEY)
                                .accept(accept)
                                .contentType("application/json")
                                .content("{\"clientMessageId\":\"" + PublicId.random().value()
                                        + "\",\"content\":\"select-course tips\",\"ragEnabled\":true,"
                                        + "\"maxOutputUnits\":4096}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
                .andReturn();
    }

    private static String bodyOf(MvcResult dispatched) throws Exception {
        return dispatched.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ 用例

    @Test
    @DisplayName("成功回合：ai.chunk/ai.done 帧、每帧带 SSE id、done 带 messageId 与引用")
    void happyTurnStreamsChunkAndDoneFrames() throws Exception {
        AiTurnSession session = stubHappyTurn();

        String body = bodyOf(postMessage(mvc, "text/event-stream"));

        assertThat(body).contains("event:ai.chunk");
        assertThat(body).contains("\"type\":\"ai.chunk\"");
        assertThat(body).contains("\"text\":\"Hello stream\"");
        assertThat(body).contains("event:ai.done");
        assertThat(body).contains("\"type\":\"ai.done\"");
        assertThat(body).contains("\"messageId\":\"" + MESSAGE_ID.value() + "\"");
        assertThat(body).contains("\"finishReason\":\"STOP\"");
        assertThat(body).contains("\"citedContentIds\":[\"" + CITED_CONTENT.value() + "\"]");
        // chunk 与 done 各带一枚 SSE id；ai.error 不出现
        assertThat(body.split("id:", -1).length - 1).isEqualTo(2);
        assertThat(body).doesNotContain("\"type\":\"ai.error\"");

        ArgumentCaptor<AiApplicationService.AiTurnCommand> cmd =
                ArgumentCaptor.forClass(AiApplicationService.AiTurnCommand.class);
        verify(ai).startTurn(any(ActiveTenant.class), any(), cmd.capture());
        assertThat(cmd.getValue().conversationId()).isEqualTo(CONVERSATION_ID);
        assertThat(cmd.getValue().turnKey()).isEqualTo(TURN_KEY);
        assertThat(cmd.getValue().prompt()).isEqualTo("select-course tips");
        assertThat(cmd.getValue().maxTokens()).isEqualTo(4096);
        assertThat(cmd.getValue().ragEnabled()).isTrue();
        assertThat(cmd.getValue().walletAccountId()).isEqualTo(WALLET_ACCOUNT);
        assertThat(cmd.getValue().model()).isNotBlank();
        // 两轮 poll：第一轮取 delta，第二轮取终止帧
        verify(ai, org.mockito.Mockito.times(2)).streamTurn(eq(session), anyInt());
        verify(ai).completeTurn(session);
    }

    @Test
    @DisplayName("同 Idempotency-Key 重放：不取流不重复扣费，直接以既有事实发 done")
    void replayedTurnReusesFirstResult() throws Exception {
        AiTurnSession replayed = mock(AiTurnSession.class);
        when(replayed.replayed()).thenReturn(true);
        AiUsageRecord usage = mock(AiUsageRecord.class);
        when(usage.messageId()).thenReturn(MESSAGE_ID);
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class))).thenReturn(replayed);
        when(ai.completeTurn(replayed)).thenReturn(new AiApplicationService.AiTurnOutcome(
                usage, "", List.of(), AiApplicationService.AiTurnOutcome.Status.REPLAYED));

        String body = bodyOf(postMessage(mvc, "text/event-stream"));

        assertThat(body).doesNotContain("event:ai.chunk");
        assertThat(body).contains("\"type\":\"ai.done\"");
        assertThat(body).contains("\"messageId\":\"" + MESSAGE_ID.value() + "\"");
        verify(ai, never()).streamTurn(any(), anyInt());
        verify(ai).completeTurn(replayed);
    }

    @Test
    @DisplayName("已退款回合重放返回错误帧，绝不返回误导性的完成帧")
    void replayedRefundDoesNotReportSuccess() throws Exception {
        AiTurnSession replayed = mock(AiTurnSession.class);
        when(replayed.replayed()).thenReturn(true);
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class))).thenReturn(replayed);
        when(ai.completeTurn(replayed)).thenReturn(new AiApplicationService.AiTurnOutcome(
                mock(AiUsageRecord.class), "", List.of(), AiApplicationService.AiTurnOutcome.Status.REFUNDED));

        String body = bodyOf(postMessage(mvc, "text/event-stream"));

        assertThat(body).contains("event:ai.error");
        assertThat(body).doesNotContain("event:ai.done");
        verify(ai, never()).streamTurn(any(), anyInt());
    }

    @Test
    @DisplayName("流中失败：ai.error 帧（应用层已自动回补），不再有 done")
    void midStreamFailureEmitsErrorFrame() throws Exception {
        AiTurnSession session = mock(AiTurnSession.class);
        when(session.replayed()).thenReturn(false);
        when(session.settled()).thenReturn(true);
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class))).thenReturn(session);
        when(ai.streamTurn(eq(session), anyInt())).thenReturn(List.of(
                AiGatewayPort.StreamChunk.delta("partial"),
                AiGatewayPort.StreamChunk.error("stream_broken: IOException")));
        AiUsageRecord usage = mock(AiUsageRecord.class);
        when(ai.completeTurn(session)).thenReturn(new AiApplicationService.AiTurnOutcome(
                usage, "partial", List.of(), AiApplicationService.AiTurnOutcome.Status.REFUNDED));

        String body = bodyOf(postMessage(mvc, "text/event-stream"));

        assertThat(body).contains("event:ai.error");
        assertThat(body).contains("\"type\":\"ai.error\"");
        assertThat(body).contains("\"finishReason\":\"ERROR\"");
        assertThat(body).contains("\"code\":\"MAINTENANCE_MODE\"");
        assertThat(body).doesNotContain("\"type\":\"ai.done\"");
        verify(ai).completeTurn(session);
    }

    @Test
    @DisplayName("会话不存在 404：契约状态码在异步开始前同步返回，不开流")
    void unknownConversationIs404BeforeStream() throws Exception {
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("AI 会话不存在"));

        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"clientMessageId\":\"" + PublicId.random().value() + "\",\"content\":\"q\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verify(ai, never()).streamTurn(any(), anyInt());
    }

    @Test
    @DisplayName("额度不足 409 同步返回；会话已关闭同样 409")
    void quotaAndStateErrorsMapToContractStatuses() throws Exception {
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class)))
                .thenThrow(ErrorCode.AI_TOKEN_INSUFFICIENT.of("AI 额度不足或账户异常"));

        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"clientMessageId\":\"" + PublicId.random().value() + "\",\"content\":\"q\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_TOKEN_INSUFFICIENT"));

        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class)))
                .thenThrow(ErrorCode.CONFLICT.of("会话已 ARCHIVED，不能发起新回合"));
        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"clientMessageId\":\"" + PublicId.random().value() + "\",\"content\":\"q\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("缺 Idempotency-Key 400：断线重连靠它复用首次结果，缺失先于一切业务调用")
    void idempotencyKeyIsRequired() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"clientMessageId\":\"" + PublicId.random().value() + "\",\"content\":\"q\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(ai, wallets);
    }

    @Test
    @DisplayName("maxOutputUnits 越界 400（契约上限 20000）")
    void maxOutputUnitsBeyondContractIs400() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"clientMessageId\":\"" + PublicId.random().value()
                                + "\",\"content\":\"q\",\"maxOutputUnits\":20001}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(ai);
    }

    @Test
    @DisplayName("请求体缺 clientMessageId/content 400：手动校验走同一信封出口，Accept 钉在 event-stream 也照样渲染")
    void malformedBodyIs400Envelope() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"content\":\"q\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{\"clientMessageId\":\"" + PublicId.random().value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(ai, wallets);
    }

    @Test
    @DisplayName("非法 JSON 在方法调用前失败时仍返回 400 JSON 信封")
    void invalidJsonIs400EnvelopeForSseAccept() throws Exception {
        mvc.perform(post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", TURN_KEY)
                        .accept("text/event-stream")
                        .contentType("application/json")
                        .content("{invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(ai, wallets);
    }

    @Test
    @DisplayName("角色门 V36 起放开：管理员可发消息（管理端 AI 工作台），流式回合照常收口")
    void nonStudentRoleCanSendMessage() throws Exception {
        AiTurnSession session = stubHappyTurn();

        MvcResult started = mvc.perform(
                        post("/api/v2/ai/conversations/{id}/messages", CONVERSATION_ID)
                                .header("Authorization", "Bearer admin-token")
                                .header("Idempotency-Key", TURN_KEY)
                                .accept("text/event-stream")
                                .contentType("application/json")
                                .content("{\"clientMessageId\":\"" + PublicId.random().value()
                                        + "\",\"content\":\"q\",\"ragEnabled\":true}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        String body = bodyOf(mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
                .andReturn());

        assertThat(body).contains("event:ai.chunk").contains("event:ai.done");
        verify(ai).startTurn(any(ActiveTenant.class), any(), any(AiApplicationService.AiTurnCommand.class));
        verify(ai).completeTurn(session);
    }

    @Test
    @DisplayName("非学生角色 + 未认证快照：viewerAccess 照常传入（verified=false），RAG/引用由策略层自然降级，不抛角色 403")
    void nonStudentWithUnverifiedSnapshotStillOpensTurn() {
        when(profiles.snapshotFor(eq(STUDENT), eq(TENANT))).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(
                        STUDENT, TENANT, VerificationStatus.UNVERIFIED, null, SchoolAccessPolicyMode.OFF, 7L, null));
        AiTurnSession session = mock(AiTurnSession.class);
        when(session.replayed()).thenReturn(false);
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class))).thenReturn(session);

        V2AiController controller = new V2AiController(ai, wallets, profiles, DIRECT);
        ActiveTenant adminTenant = new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, null);
        V2AiController.AiMessageRequest body = new V2AiController.AiMessageRequest(
                PublicId.random(), "q", true, null);
        // 放开前这里抛 ACCESS_DENIED"该操作仅限学生账号"；放开后未认证快照不再被角色门拦截，
        // 检索词照常下发——RAG 命中为空由 PolicyFilter 的可读学校空集决定，不在交付层伪装
        V2AiController.AiStreamHandle handle = controller.open(adminTenant,
                IdempotencyKey.of(TURN_KEY), CONVERSATION_ID, body, "trace-x");

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(ai).startTurn(any(ActiveTenant.class), viewer.capture(),
                any(AiApplicationService.AiTurnCommand.class));
        assertThat(viewer.getValue().verified()).isFalse();
        assertThat(handle).isNotNull();
    }

    @Test
    @DisplayName("客户端提前断开：onClientGone 先行收口（断流回补），pump 不再重复收口或发 done")
    void clientAbortStillSettlesExactlyOnce() {
        AiTurnSession session = mock(AiTurnSession.class);
        when(session.replayed()).thenReturn(false);
        when(session.settled()).thenReturn(false, false, true);
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class))).thenReturn(session);
        when(ai.streamTurn(eq(session), anyInt()))
                .thenReturn(List.of(AiGatewayPort.StreamChunk.delta("part-1")));
        AiUsageRecord usage = mock(AiUsageRecord.class);
        when(usage.messageId()).thenReturn(MESSAGE_ID);
        when(ai.completeTurn(session)).thenReturn(new AiApplicationService.AiTurnOutcome(
                usage, "part-1", List.of(), AiApplicationService.AiTurnOutcome.Status.REFUNDED));

        V2AiController controller = new V2AiController(ai, wallets, profiles, DIRECT);
        ActiveTenant tenant = new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
        V2AiController.AiMessageRequest body = new V2AiController.AiMessageRequest(
                PublicId.random(), "q", true, null);
        V2AiController.AiStreamHandle handle = controller.open(tenant,
                IdempotencyKey.of(TURN_KEY), CONVERSATION_ID, body, "trace-x");

        // 客户端先走：断开回调收口；随后 pump 再跑一遍不得重复收口、不得发 done
        handle.onClientGone();
        handle.pump();

        verify(ai, org.mockito.Mockito.times(1)).completeTurn(session);
    }

    @Test
    @DisplayName("命令映射：RAG 关闭时 ragKeyword 为空，不会拿提问全文当检索词")
    void ragDisabledPassesNoKeyword() {
        AiTurnSession session = mock(AiTurnSession.class);
        when(session.replayed()).thenReturn(false);
        when(ai.startTurn(any(), any(), any(AiApplicationService.AiTurnCommand.class))).thenReturn(session);

        V2AiController controller = new V2AiController(ai, wallets, profiles, DIRECT);
        ActiveTenant tenant = new ActiveTenant(STUDENT, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
        V2AiController.AiMessageRequest body = new V2AiController.AiMessageRequest(
                PublicId.random(), "q", false, null);
        V2AiController.AiStreamHandle handle = controller.open(tenant,
                IdempotencyKey.of(TURN_KEY), CONVERSATION_ID, body, "trace-x");

        ArgumentCaptor<AiApplicationService.AiTurnCommand> cmd =
                ArgumentCaptor.forClass(AiApplicationService.AiTurnCommand.class);
        verify(ai).startTurn(any(ActiveTenant.class), any(), cmd.capture());
        assertThat(cmd.getValue().ragEnabled()).isFalse();
        assertThat(handle).isNotNull();
        verify(ai, never()).streamTurn(any(), anyInt());
        verify(ai, never()).completeTurn(any());
    }
}
