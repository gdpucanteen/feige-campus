package com.feige.v2.web.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.identity.application.TenantApplicationService.AuthenticatedRequest;
import com.feige.v2.identity.domain.TokenClaims;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.port.ConversationListingLinkPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * GET /api/v2/ws/chat（契约 {@code openChatSocket}）的交付面行为：
 * <ul>
 *   <li>握手鉴权：access token 走 {@code Sec-WebSocket-Protocol} 子协议（不进 URL query），
 *       缺失/坏令牌 401，非学生角色 403，成功后回显子协议并注入 {@code ActiveTenant}；</li>
 *   <li>连接治理：每用户连接上限、网关未装配 fail-closed 1013；</li>
 *   <li>帧协议：ping/pong 心跳、chat.send 以 clientMessageId 为幂等键委托 DM 服务并回 chat.ack、
 *       坏帧回 chat.error 不断连、超长帧 POLICY_VIOLATION；服务端推帧按 eventId 包装供客户端去重；</li>
 *   <li>断开：按会话代次注销路由令牌（跨副本路由与离线补发在 RealtimeDeliveryPort，Agent B/D）。</li>
 * </ul>
 * 消息持久化、访问判定与投递都在 DirectMessageApplicationService / RealtimeDeliveryPort 内，
 * 本类只做握手、治理与线格式。
 */
@DisplayName("GET /api/v2/ws/chat（握手 + 帧协议）")
class ChatWebSocketProtocolTest {

    private static final PublicId STUDENT = PublicId.random();
    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");
    private static final CloseStatus GATEWAY_UNWIRED = new CloseStatus(1013, "realtime gateway not wired");
    private static final CloseStatus TOO_LARGE =
            new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "frame too large");
    private static final CloseStatus LIMIT =
            new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "connection limit");

    private TenantApplicationService tenants;
    private DirectMessageApplicationService messages;
    private StudentVerificationApplicationService profiles;
    private SecondhandPolicyApplicationService secondhandPolicy;
    private SecondhandListingApplicationService secondhandListings;
    private ConversationListingLinkPort listingLinks;
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChatSessionGateway> gateway = mock(ObjectProvider.class);
    /** 全局限流器桩（R-1）：单副本语义 = 未装配（getIfAvailable 返回 null）。 */
    @SuppressWarnings("unchecked")
    private final ObjectProvider<com.feige.v2.social.port.ChatConnectionLimiter> connectionLimiter =
            mock(ObjectProvider.class);
    private final JsonMapper mapper = new JsonMapper();
    private ChatWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        tenants = mock(TenantApplicationService.class);
        messages = mock(DirectMessageApplicationService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        secondhandPolicy = mock(SecondhandPolicyApplicationService.class);
        secondhandListings = mock(SecondhandListingApplicationService.class);
        listingLinks = mock(ConversationListingLinkPort.class);
        when(profiles.snapshotFor(eq(STUDENT), eq(TENANT))).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(
                        STUDENT, TENANT, VerificationStatus.VERIFIED, TENANT, SchoolAccessPolicyMode.OFF,
                        7L, null));
        handler = new ChatWebSocketHandler(messages, profiles, gateway, connectionLimiter,
                new com.feige.v2.web.config.V2RealtimeJson(mapper), tenants,
                mock(com.feige.v2.platform.notification.NotificationApplicationService.class));
    }

    // ------------------------------------------------------------------ 夹具

    /** Mockito 会话桩：真实 attributes、已发帧收集、close 记录。 */
    private static final class TestSession {

        final WebSocketSession ws = mock(WebSocketSession.class);
        final Map<String, Object> attributes = new HashMap<>();
        final List<String> sent = new ArrayList<>();
        CloseStatus closedWith;

        TestSession() {
            when(ws.getAttributes()).thenReturn(attributes);
            try {
                doAnswer(inv -> {
                            sent.add(((TextMessage) inv.getArgument(0)).getPayload());
                            return null;
                        })
                        .when(ws).sendMessage(any(TextMessage.class));
                doAnswer(inv -> {
                            closedWith = inv.getArgument(0);
                            return null;
                        })
                        .when(ws).close(any(CloseStatus.class));
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
            when(ws.getId()).thenReturn("test-session");
            when(ws.isOpen()).thenAnswer(inv -> closedWith == null);
            when(ws.getRemoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 51000));
        }
    }

    private static ActiveTenant tenantOf(ActorRole role) {
        return new ActiveTenant(STUDENT, TENANT, TENANT, role, 1L, null);
    }

    private TestSession connectedSession(ActorRole role, ChatSessionGateway wired) {
        when(gateway.getIfAvailable()).thenReturn(wired);
        TestSession session = new TestSession();
        session.attributes.put(ChatHandshakeInterceptor.ATTR_TENANT, tenantOf(role));
        try {
            handler.afterConnectionEstablished(session.ws);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return session;
    }

    private void frame(WebSocketSession session, String payload) {
        try {
            handler.handleTextMessage(session, new TextMessage(payload));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 逐字构造一次握手：servlet mock → ServletServerHttpRequest/Response。 */
    private record HandshakeResult(boolean proceed, MockHttpServletResponse servlet,
                                   org.springframework.http.HttpHeaders upgradeHeaders,
                                   Map<String, Object> attributes) {
    }

    private HandshakeResult handshake(String subprotocol) {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        servletRequest.setRequestURI("/api/v2/ws/chat");
        if (subprotocol != null) {
            servletRequest.addHeader("Sec-WebSocket-Protocol", subprotocol);
        }
        MockHttpServletResponse servletResponse = new MockHttpServletResponse();
        ServletServerHttpResponse serverResponse = new ServletServerHttpResponse(servletResponse);
        Map<String, Object> attributes = new HashMap<>();
        ChatHandshakeInterceptor interceptor = new ChatHandshakeInterceptor(tenants);
        boolean proceed = interceptor.beforeHandshake(new ServletServerHttpRequest(servletRequest),
                serverResponse, mock(WebSocketHandler.class), attributes);
        return new HandshakeResult(proceed, servletResponse, serverResponse.getHeaders(), attributes);
    }

    // ------------------------------------------------------------------ 握手

    @Test
    @DisplayName("握手缺 Sec-WebSocket-Protocol：401，属性不注入")
    void missingSubprotocolIs401() {
        HandshakeResult result = handshake(null);

        assertThat(result.proceed()).isFalse();
        assertThat(result.servlet().getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(result.attributes()).isEmpty();
    }

    @Test
    @DisplayName("坏令牌 401：公开路径不等于忽略令牌")
    void invalidTokenIs401() {
        when(tenants.authenticate("bad-token")).thenThrow(ErrorCode.AUTH_TOKEN_REVOKED.of("访问令牌已被撤销"));

        HandshakeResult result = handshake("bad-token");

        assertThat(result.proceed()).isFalse();
        assertThat(result.servlet().getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
    }

    @Test
    @DisplayName("非学生角色 403：契约 x-roles=[STUDENT]")
    void nonStudentIs403() {
        when(tenants.authenticate("admin-token")).thenReturn(new AuthenticatedRequest(
                tenantOf(ActorRole.SCHOOL_ADMIN),
                new TokenClaims("token-2", STUDENT, PublicId.random(), TENANT, 1L, TENANT,
                        ActorRole.SCHOOL_ADMIN, T0, T0.plusSeconds(900))));

        HandshakeResult result = handshake("admin-token");

        assertThat(result.proceed()).isFalse();
        assertThat(result.servlet().getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    @DisplayName("成功握手：回显子协议、注入 ActiveTenant")
    void validHandshakeStoresTenantAndEchoesSubprotocol() {
        when(tenants.authenticate("student-token")).thenReturn(new AuthenticatedRequest(
                tenantOf(ActorRole.STUDENT),
                new TokenClaims("token-1", STUDENT, PublicId.random(), TENANT, 1L, TENANT,
                        ActorRole.STUDENT, T0, T0.plusSeconds(900))));

        HandshakeResult result = handshake("student-token");

        assertThat(result.proceed()).isTrue();
        // 子协议回显是 RFC 6455 握手续约步骤：浏览器端只有回显匹配才会进入 OPEN
        assertThat(result.upgradeHeaders().getFirst("Sec-WebSocket-Protocol")).isEqualTo("student-token");
        ActiveTenant tenant = (ActiveTenant) result.attributes().get(ChatHandshakeInterceptor.ATTR_TENANT);
        assertThat(tenant).isNotNull();
        assertThat(tenant.actorId()).isEqualTo(STUDENT);
        assertThat(tenant.tenantId()).isEqualTo(TENANT);
    }

    // ------------------------------------------------------------------ 连接治理

    @Test
    @DisplayName("网关未装配 fail-closed：连接立即以 1013 关闭，不进入帧循环")
    void unwiredGatewayCloses1013() {
        when(gateway.getIfAvailable()).thenReturn(null);
        TestSession session = new TestSession();
        session.attributes.put(ChatHandshakeInterceptor.ATTR_TENANT, tenantOf(ActorRole.STUDENT));

        try {
            handler.afterConnectionEstablished(session.ws);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        assertThat(session.closedWith).isEqualTo(GATEWAY_UNWIRED);
    }

    @Test
    @DisplayName("连接建立：向网关注册会话并登记会话代次")
    void establishedConnectionRegistersWithGateway() {
        ChatSessionGateway wired = mock(ChatSessionGateway.class);
        when(wired.registerSession(eq(STUDENT), any())).thenReturn(5L);

        TestSession session = connectedSession(ActorRole.STUDENT, wired);

        verify(wired).registerSession(eq(STUDENT), any());
        assertThat(session.attributes.get(ChatWebSocketHandler.ATTR_GENERATION)).isEqualTo(5L);
        assertThat(session.closedWith).isNull();
    }

    @Test
    @DisplayName("每用户连接上限：第 4 条连接以 POLICY_VIOLATION 关闭，不注册")
    void perUserConnectionLimitIsEnforced() {
        ChatSessionGateway wired = mock(ChatSessionGateway.class);
        when(wired.registerSession(eq(STUDENT), any())).thenReturn(1L, 2L, 3L, 4L);

        connectedSession(ActorRole.STUDENT, wired);
        connectedSession(ActorRole.STUDENT, wired);
        connectedSession(ActorRole.STUDENT, wired);
        TestSession fourth = connectedSession(ActorRole.STUDENT, wired);

        assertThat(fourth.closedWith).isEqualTo(LIMIT);
        assertThat(fourth.attributes).doesNotContainKey(ChatWebSocketHandler.ATTR_GENERATION);
    }

    // ------------------------------------------------------------------ 帧协议

    @Test
    @DisplayName("ping/pong 心跳")
    void pingGetsPong() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));

        frame(session.ws, "{\"type\":\"ping\"}");

        assertThat(session.sent).hasSize(1);
        assertThat(read(session.sent.get(0)).get("type").asText()).isEqualTo("pong");
    }

    @Test
    @DisplayName("握手后会话被吊销：下一帧复验失败即以 1008 关闭，不再受理 chat.send")
    void revokedSessionIsClosedOnNextFrame() throws Exception {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));
        session.attributes.put(ChatHandshakeInterceptor.ATTR_TOKEN, "revoked-token");
        when(tenants.authenticate("revoked-token")).thenThrow(new com.feige.v2.kernel.error.V2Exception(
                com.feige.v2.kernel.error.ErrorCode.AUTH_TOKEN_REVOKED, "会话已吊销"));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + PublicId.random().value()
                + "\",\"clientMessageId\":\"" + PublicId.random().value() + "\",\"kind\":\"TEXT\",\"body\":\"hi\"}");

        assertThat(session.closedWith).isNotNull();
        assertThat(session.closedWith.getCode()).isEqualTo(CloseStatus.POLICY_VIOLATION.getCode());
        assertThat(session.closedWith.getReason()).contains("session revoked");
    }

    @Test
    @DisplayName("chat.send 幂等委托：clientMessageId 即幂等键，回 chat.ack")
    void chatSendDelegatesWithIdempotencyKeyAndAcks() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));
        PublicId conversationId = PublicId.random();
        PublicId clientMessageId = PublicId.random();
        PublicId messageId = PublicId.random();
        DirectMessageApplicationService.MessageView view = mock(
                DirectMessageApplicationService.MessageView.class);
        when(view.messageId()).thenReturn(messageId);
        when(messages.sendIn(any(), eq(conversationId), eq("hello there"), eq(null), eq(null), eq(null)))
                .thenReturn(new DirectMessageApplicationService.SentMessage(conversationId, view, false));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + conversationId
                + "\",\"clientMessageId\":\"" + clientMessageId + "\",\"body\":\"hello there\"}");

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(messages).sendIn(ctx.capture(), eq(conversationId), eq("hello there"), eq(null), eq(null), eq(null));
        assertThat(ctx.getValue().idempotencyKey()).isEqualTo(IdempotencyKey.of(clientMessageId.value()));
        assertThat(ctx.getValue().actorId()).isEqualTo(STUDENT);
        assertThat(session.sent).hasSize(1);
        JsonNode ack = read(session.sent.get(0));
        assertThat(ack.get("type").asText()).isEqualTo("chat.ack");
        assertThat(ack.get("messageId").asText()).isEqualTo(messageId.value());
        assertThat(ack.get("clientMessageId").asText()).isEqualTo(clientMessageId.value());
        assertThat(ack.get("replay").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("订单聊天帧透传订单 ID 到服务层")
    void orderChatSendDelegatesWithOrderId() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));
        PublicId conversationId = PublicId.random();
        PublicId orderId = PublicId.random();
        when(messages.sendIn(any(), eq(conversationId), eq("本单交接"), eq(null), eq(null), eq(orderId)))
                .thenReturn(new DirectMessageApplicationService.SentMessage(conversationId, null, false));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + conversationId
                + "\",\"clientMessageId\":\"" + PublicId.random()
                + "\",\"orderId\":\"" + orderId + "\",\"body\":\"本单交接\"}");

        verify(messages).sendIn(any(), eq(conversationId), eq("本单交接"), eq(null), eq(null), eq(orderId));
        assertThat(read(session.sent.get(0)).get("type").asText()).isEqualTo("chat.ack");
    }

    @Test
    @DisplayName("错误订单 ID 不降级成普通咨询消息")
    void malformedOrderIdIsRejectedBeforeSend() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));
        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + PublicId.random()
                + "\",\"clientMessageId\":\"" + PublicId.random()
                + "\",\"orderId\":\"invalid\",\"body\":\"本单交接\"}");

        JsonNode error = read(session.sent.get(0));
        assertThat(error.get("type").asText()).isEqualTo("chat.error");
        assertThat(error.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        verify(messages, never()).sendIn(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("咨询收件人被学校禁用，WebSocket 返回匿名错误")
    void linkedSecondhandConversationRejectsDeniedRecipient() {
        PublicId conversationId = PublicId.random();
        when(messages.sendIn(any(), eq(conversationId), any(), any(), any(), any()))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONTACT_UNAVAILABLE.of("无法向此联系人投递消息"));
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + conversationId
                + "\",\"clientMessageId\":\"" + PublicId.random() + "\",\"body\":\"hello\"}");

        assertThat(read(session.sent.get(0)).get("type").asText()).isEqualTo("chat.error");
        verify(messages).sendIn(any(), eq(conversationId), any(), any(), any(), any());
    }

    @Test
    @DisplayName("历史二手商品已下架时，WebSocket 关联会话仍允许认证学生发送消息")
    void historicalSecondhandConversationRemainsWritableAfterListingIsUnavailable() {
        PublicId conversationId = PublicId.random();
        PublicId listingId = PublicId.random();
        PublicId peerId = PublicId.random();
        PublicId clientMessageId = PublicId.random();
        when(listingLinks.listingIdsForConversations(TENANT, List.of(conversationId)))
                .thenReturn(Map.of(conversationId, List.of(listingId)));
        when(messages.peerIdForConversation(any(SocialCommandContext.class), eq(conversationId))).thenReturn(peerId);
        when(profiles.snapshotFor(eq(peerId), eq(TENANT))).thenReturn(
                new StudentVerificationApplicationService.VerificationSnapshot(
                        peerId, TENANT, VerificationStatus.VERIFIED, TENANT, SchoolAccessPolicyMode.OFF,
                        7L, null));
        when(secondhandListings.detail(any(), eq(listingId)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("商品已下架"));
        when(messages.sendIn(any(), eq(conversationId), eq("仍可沟通"), eq(null), eq(null), eq(null)))
                .thenReturn(new DirectMessageApplicationService.SentMessage(conversationId, null, false));
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + conversationId
                + "\",\"clientMessageId\":\"" + clientMessageId + "\",\"body\":\"仍可沟通\"}");

        assertThat(read(session.sent.get(0)).get("type").asText()).isEqualTo("chat.ack");
        verify(messages).sendIn(any(), eq(conversationId), eq("仍可沟通"), eq(null), eq(null), eq(null));
    }
    @Test
    @DisplayName("重复 clientMessageId：仍回 ack 且 replay=true（不重复投递由服务层保证）")
    void duplicateClientMessageIdAcksReplay() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));
        PublicId conversationId = PublicId.random();
        when(messages.sendIn(any(), any(), any(), any(), any(), any()))
                .thenReturn(new DirectMessageApplicationService.SentMessage(conversationId, null, true));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + conversationId
                + "\",\"clientMessageId\":\"" + PublicId.random() + "\",\"body\":\"again\"}");

        JsonNode ack = read(session.sent.get(0));
        assertThat(ack.get("type").asText()).isEqualTo("chat.ack");
        assertThat(ack.get("replay").asBoolean()).isTrue();
        assertThat(ack.has("messageId")).isFalse();
    }

    @Test
    @DisplayName("DM 服务拒绝（409）转 chat.error 帧：连接保持")
    void dmRejectionBecomesErrorFrame() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));
        when(messages.sendIn(any(), any(), any(), any(), any(), any()))
                .thenThrow(ErrorCode.CONFLICT.of("会话不存在"));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + PublicId.random()
                + "\",\"clientMessageId\":\"" + PublicId.random() + "\",\"body\":\"x\"}");

        assertThat(session.closedWith).isNull();
        JsonNode error = read(session.sent.get(0));
        assertThat(error.get("type").asText()).isEqualTo("chat.error");
        assertThat(error.get("code").asText()).isEqualTo("CONFLICT");
    }

    @Test
    @DisplayName("坏 JSON / 未知帧型回 chat.error，不断连")
    void malformedFramesDoNotCloseConnection() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));

        frame(session.ws, "{not json");
        frame(session.ws, "{\"type\":\"mystery\"}");

        assertThat(session.closedWith).isNull();
        assertThat(session.sent).hasSize(2);
        assertThat(read(session.sent.get(0)).get("type").asText()).isEqualTo("chat.error");
        assertThat(read(session.sent.get(1)).get("type").asText()).isEqualTo("chat.error");
    }

    @Test
    @DisplayName("body 超 2000 码点：chat.error（VALIDATION_FAILED）不进应用层——帧面与领域同口径（2026-10-24 P1-6）")
    void bodyAbove2000CodepointsRejectedAtFrameLevel() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + PublicId.random()
                + "\",\"clientMessageId\":\"" + PublicId.random() + "\",\"body\":\"" + "汉".repeat(2_001) + "\"}");

        assertThat(session.closedWith).isNull();
        JsonNode error = read(session.sent.get(0));
        assertThat(error.get("type").asText()).isEqualTo("chat.error");
        assertThat(error.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        verify(messages, never()).sendIn(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("超长帧拒收：POLICY_VIOLATION，不进应用层")
    void oversizedFrameIsRejected() {
        TestSession session = connectedSession(ActorRole.STUDENT, mock(ChatSessionGateway.class));

        frame(session.ws, "{\"type\":\"chat.send\",\"conversationId\":\"" + PublicId.random()
                + "\",\"clientMessageId\":\"" + PublicId.random() + "\",\"body\":\"" + "x".repeat(4096) + "\"}");

        assertThat(session.closedWith).isEqualTo(TOO_LARGE);
        verify(messages, never()).sendIn(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("已不存在的通知不向 socket 投递历史负载")
    void missingNotificationIsNotWritten() {
        var wired = mock(ChatSessionGateway.class);
        var session = connectedSession(ActorRole.STUDENT, wired);
        var sink = ArgumentCaptor.forClass(ChatSessionGateway.ChatFrameSink.class);
        verify(wired).registerSession(eq(STUDENT), sink.capture());
        String event = PublicId.random().value();
        var queued = mapper.createObjectNode().put("notificationId", event).put("tenantId", TENANT)
                .put("recipientId", STUDENT.value()).put("body", "历史投递快照");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> sink.getValue().push(queued.toString(), event))
                .hasMessageContaining("projection");
        assertThat(session.sent).isEmpty();
    }

    @Test
    @DisplayName("网关推帧：chat.message 包装 eventId 供客户端去重")
    void gatewayPushWrapsPayloadWithEventId() throws IOException {
        ChatSessionGateway wired = mock(ChatSessionGateway.class);
        TestSession session = connectedSession(ActorRole.STUDENT, wired);
        ArgumentCaptor<ChatSessionGateway.ChatFrameSink> sink =
                ArgumentCaptor.forClass(ChatSessionGateway.ChatFrameSink.class);
        verify(wired).registerSession(eq(STUDENT), sink.capture());

        String payloadText = "{\"messageId\":\"" + PublicId.random() + "\",\"kind\":\"TEXT\",\"body\":\"hi\"}";
        String eventId = PublicId.random().value();
        when(messages.socketPayload(any(), any(), eq(false))).thenReturn(payloadText);
        when(messages.socketPayload(any(), any(), eq(false)))
                .thenThrow(ErrorCode.STUDENT_VERIFICATION_REQUIRED.of("认证变更")).thenReturn(payloadText);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> sink.getValue().push(payloadText, "denied"))
                .hasMessageContaining("projection");
        boolean delivered = sink.getValue().push(payloadText, eventId);

        assertThat(delivered).isTrue();
        JsonNode pushed = read(session.sent.get(0));
        assertThat(pushed.get("type").asText()).isEqualTo("chat.message");
        assertThat(pushed.get("eventId").asText()).isEqualTo(eventId);
        assertThat(pushed.get("message").get("kind").asText()).isEqualTo("TEXT");
    }

    @Test
    @DisplayName("断开：按会话代次注销路由令牌")
    void closeUnregistersByGeneration() {
        ChatSessionGateway wired = mock(ChatSessionGateway.class);
        when(wired.registerSession(eq(STUDENT), any())).thenReturn(7L);
        TestSession session = connectedSession(ActorRole.STUDENT, wired);

        try {
            handler.afterConnectionClosed(session.ws, CloseStatus.NORMAL);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        verify(wired).unregisterSession(STUDENT, 7L);
    }
}
