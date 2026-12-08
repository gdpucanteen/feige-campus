package com.feige.v2.web.ws;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.RealtimeDeliveryPort.ProjectionRejected;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.web.config.V2RealtimeJson;
import com.feige.v2.web.error.TraceIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 聊天 WebSocket 通道（契约 {@code GET /api/v2/ws/chat}，帧载荷 =
 * {@code events/notification.yaml} 的 {@code chat.messageRouted}）。
 *
 * <p>职责边界：本类只做<b>连接治理与线格式</b>——鉴权在握手拦截器、消息持久化/访问判定/
 * 投递判定在 {@code DirectMessageApplicationService}、跨副本路由与离线补发在
 * {@code ChatSessionGateway} 的实现方。它自己不写任何业务事实，也不直接持有
 * Jackson（帧编解码集中在 {@link V2RealtimeJson}，架构门禁 webLayerIsAdapterOnly）。
 *
 * <h2>线协议（客户端 → 服务端）</h2>
 * <pre>{@code
 * {"type":"ping"}                                                    → {"type":"pong"}
 * {"type":"chat.send","conversationId":"<uuidv7>","clientMessageId":"<uuidv7>",
 *  "body":"1~2000 码点"}                                              → chat.ack / chat.error
 * }</pre>
 * clientMessageId 就是私信幂等键：断线重发同一条帧，服务层按幂等判重回 {@code replay:true}，
 * 绝不产生第二条消息。服务端推送帧形如 {@code {"type":"chat.message","eventId":"<uuid>",
 * "message":{...chat.messageRouted 载荷...}}}，客户端按 eventId 去重（重复投递不得渲染两条）。
 *
 * <h2>连接治理</h2>
 * <ul>
 *   <li>每用户连接上限（默认 3）：超出以 {@code 1008 POLICY_VIOLATION} 关闭；</li>
 *   <li>会话网关未装配 fail-closed：以 {@code 1013 try again later} 关闭，绝不假装在线；</li>
 *   <li>发送经 {@link ConcurrentWebSocketSessionDecorator} 串行化（投递线程与应答线程共用连接），
 *       发送超时/缓冲溢出由装饰器关闭慢连接；</li>
 *   <li>坏帧（非法 JSON、未知帧型）回 {@code chat.error} 不断连；超长帧 {@code 1008} 拒收。</li>
 * </ul>
 */
@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    /** 会话代次（ChatSessionGateway 注册返回值）在 attributes 里的键。 */
    public static final String ATTR_GENERATION = "feige.v2.ws.generation";

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketHandler.class);

    private static final String ATTR_GUARDED_SESSION = "feige.v2.ws.guarded";
    private static final String ATTR_COUNTED = "feige.v2.ws.counted";
    private static final int MAX_CONNECTIONS_PER_USER = 3;
    private static final int MAX_FRAME_BYTES = 4096;
    /**
     * 正文上限 2000 码点（IM 打磨 2026-10-24 P1-6）：与领域 {@code DirectMessage.requireBody}
     * 同口径——此前帧面 4000 字符、领域 2000 码点，2500 汉字过帧面却被领域 400 拒，
     * 双口径只产生困惑。码点判定与领域逐字一致（4000 字符的 emoji 串恰是 2000 码点，可过）。
     */
    private static final int MAX_BODY_CODEPOINTS = 2_000;
    private static final int SEND_TIME_LIMIT_MILLIS = 5_000;
    private static final int SEND_BUFFER_SIZE_BYTES = 512 * 1024;
    private static final CloseStatus GATEWAY_UNWIRED = new CloseStatus(1013, "realtime gateway not wired");

    private final DirectMessageApplicationService messages;
    private final com.feige.v2.platform.notification.NotificationApplicationService notifications;
    private final StudentVerificationApplicationService profiles;
    private final ObjectProvider<ChatSessionGateway> gateway;
    /** 跨副本连接上限（R-1）：未装配（单副本）时只走实例级上限，行为与历史版本一致。 */
    private final ObjectProvider<com.feige.v2.social.port.ChatConnectionLimiter> connectionLimiter;
    private final V2RealtimeJson json;
    /** 帧处理复验令牌：握手只发生一次，登出/改密/封禁后长连接不能继续可用。 */
    private final com.feige.v2.identity.application.TenantApplicationService tenants;
    private final ConcurrentMap<PublicId, AtomicInteger> connections = new ConcurrentHashMap<>();

    /** 会话属性键：全局额度已计入（关闭时配对释放）。 */
    private static final String ATTR_GLOBAL_COUNTED = "feige.v2.ws.global-counted";

    public ChatWebSocketHandler(DirectMessageApplicationService messages,
                                StudentVerificationApplicationService profiles,
                                ObjectProvider<ChatSessionGateway> gateway,
                                ObjectProvider<com.feige.v2.social.port.ChatConnectionLimiter> connectionLimiter,
                                V2RealtimeJson json,
                                com.feige.v2.identity.application.TenantApplicationService tenants,
                                com.feige.v2.platform.notification.NotificationApplicationService notifications) {
        this.notifications = notifications;
        this.messages = messages;
        this.profiles = profiles;
        this.gateway = gateway;
        this.connectionLimiter = connectionLimiter;
        this.json = json;
        this.tenants = java.util.Objects.requireNonNull(tenants, "tenants");
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        ActiveTenant tenant = tenantOf(session);
        if (tenant == null) {
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "unauthenticated"));
            return;
        }
        ChatSessionGateway wired = gateway.getIfAvailable();
        if (wired == null) {
            session.close(GATEWAY_UNWIRED);
            return;
        }
        AtomicInteger count = connections.computeIfAbsent(tenant.actorId(), key -> new AtomicInteger());
        if (count.incrementAndGet() > MAX_CONNECTIONS_PER_USER) {
            count.decrementAndGet();
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "connection limit"));
            return;
        }
        // 计数标记：被拒的连接不算入册，断开时不许减别人的账
        session.getAttributes().put(ATTR_COUNTED, Boolean.TRUE);
        // 跨副本全局上限（R-1）：实例级通过后再过一道；fail-open 实现不可用时只受实例级约束
        com.feige.v2.social.port.ChatConnectionLimiter limiter = connectionLimiter.getIfAvailable();
        if (limiter != null && !limiter.tryAcquire(tenant.actorId())) {
            count.decrementAndGet();
            session.getAttributes().put(ATTR_COUNTED, Boolean.FALSE);
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "global connection limit"));
            return;
        }
        session.getAttributes().put(ATTR_GLOBAL_COUNTED, Boolean.TRUE);
        WebSocketSession guarded = new ConcurrentWebSocketSessionDecorator(
                session, SEND_TIME_LIMIT_MILLIS, SEND_BUFFER_SIZE_BYTES);
        session.getAttributes().put(ATTR_GUARDED_SESSION, guarded);
        try {
            long generation = wired.registerSession(tenant.actorId(),
                    (payloadText, eventId) -> pushTo(guarded, payloadText, eventId));
            session.getAttributes().put(ATTR_GENERATION, generation);
        } catch (RuntimeException ex) {
            count.decrementAndGet();
            log.warn("ws 会话注册失败 actor={} code={}", tenant.actorId(), ex.getClass().getSimpleName());
            session.close(CloseStatus.SERVER_ERROR.withReason("session registration failed"));
            return;
        }
        Object generation = session.getAttributes().get(ATTR_GENERATION);
        if (generation instanceof Long value && value > 0) {
            liveGenerations.merge(tenant.actorId(), value, Math::max);
            scheduleFlush(session, tenant, value, null, 0);
        }
    }

    private final ConcurrentMap<PublicId, Long> liveGenerations = new ConcurrentHashMap<>();
    private final java.util.concurrent.ScheduledExecutorService backlog =
            java.util.concurrent.Executors.newScheduledThreadPool(2,
                    Thread.ofPlatform().daemon().name("chat-backlog-", 0).factory());

    @jakarta.annotation.PreDestroy
    public void closeBacklog() {
        backlog.shutdownNow();
    }

    private void scheduleFlush(WebSocketSession session, ActiveTenant tenant, long generation, PublicId after, int retries) {
        backlog.schedule(() -> {
            if (!session.isOpen() || !Long.valueOf(generation).equals(liveGenerations.get(tenant.actorId()))) {
                return;
            }
            try {
                ActiveTenant current = revalidatedTenant(session, tenant);
                if (current == null) {
                    return;
                }
                var page = messages.flushUndeliveredPage(context(current, PublicId.random().value()), after);
                if (page.backpressure()) {
                    if (retries >= 6 && page.routed() == 0) {
                        try {
                            session.close(new CloseStatus(1013, "slow consumer"));
                        } catch (IOException failure) {
                            log.debug("ws 关闭慢连接失败", failure);
                        }
                    } else {
                        scheduleFlush(session, current, generation, page.nextCursor(), page.routed() > 0 ? 1 : retries + 1);
                    }
                } else if (page.nextCursor() != null) {
                    scheduleFlush(session, current, generation, page.nextCursor(), 0);
                }
            } catch (RuntimeException failure) {
                log.info("ws 重连补收中止 actor={} code={}", tenant.actorId(), failure.getClass().getSimpleName());
            }
        }, 25L << retries, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        ActiveTenant tenant = tenantOf(session);
        if (tenant == null) {
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "unauthenticated"));
            return;
        }
        // 握手只鉴权一次；登出/改密/封禁/租户版本变更后，长连接不能继续读写。
        // 每帧复验令牌（失败即 1008 关闭），没有令牌的测试替身按握手时的身份继续。
        ActiveTenant refreshed = revalidatedTenant(session, tenant);
        if (refreshed == null) {
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "session revoked"));
            return;
        }
        tenant = refreshed;
        String payload = message.getPayload();
        if (payload.length() > MAX_FRAME_BYTES) {
            session.close(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "frame too large"));
            return;
        }
        tools.jackson.databind.JsonNode frame;
        try {
            frame = json.parse(payload);
        } catch (IllegalArgumentException ex) {
            sendError(session, null, ErrorCode.VALIDATION_FAILED, "帧不是合法 JSON");
            return;
        }
        switch (frame.path("type").asText("")) {
            case "ping" -> {
                // 路由续期（E2）：ping 即连接活性证明——顺延本代次令牌过期点，长连接不再
                // 因令牌先过期掉进离线补发。注册失败的连接无代次可续（getAttributes 无键即跳过）；
                // 续期异常只记日志不拖 pong（客户端以 pong 判断连接存活）。
                Object generation = session.getAttributes().get(ATTR_GENERATION);
                ChatSessionGateway wiredRenew = gateway.getIfAvailable();
                if (generation instanceof Long value && wiredRenew != null) {
                    try {
                        wiredRenew.renewSession(tenant.actorId(), value);
                    } catch (RuntimeException renewFailed) {
                        log.info("ws 路由续期未完成 actor={} code={}", tenant.actorId(),
                                renewFailed.getClass().getSimpleName());
                    }
                }
                send(session, Map.of("type", "pong"));
            }
            case "chat.send" -> handleChatSend(session, tenant, frame);
            default -> sendError(session, null, ErrorCode.VALIDATION_FAILED,
                    "不支持的帧型: " + frame.path("type").asText("(空)"));
        }
    }

    /**
     * 帧级令牌复验：返回 null = 会话已失效/身份漂移，调用方必须关闭连接。
     * 没有原始 token 的会话（协议测试替身）保持握手身份，不制造第二条鉴权语义。
     */
    private ActiveTenant revalidatedTenant(WebSocketSession session, ActiveTenant original) {
        Object raw = session.getAttributes().get(ChatHandshakeInterceptor.ATTR_TOKEN);
        if (!(raw instanceof String token) || token.isBlank()) {
            return original;
        }
        try {
            ActiveTenant fresh = tenants.authenticate(token).tenant();
            return fresh.actorId().equals(original.actorId()) && fresh.tenantId() == original.tenantId()
                    ? fresh : null;
        } catch (RuntimeException revoked) {
            return null;
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable ex) throws IOException {
        log.warn("ws 传输错误 sessionId={} error={}", session.getId(), ex.getClass().getSimpleName());
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ActiveTenant tenant = tenantOf(session);
        if (tenant == null) {
            return;
        }
        Object generation = session.getAttributes().get(ATTR_GENERATION);
        if (generation instanceof Long value) {
            liveGenerations.remove(tenant.actorId(), value);
        }
        if (Boolean.TRUE.equals(session.getAttributes().get(ATTR_COUNTED))) {
            AtomicInteger count = connections.get(tenant.actorId());
            if (count != null && count.decrementAndGet() <= 0) {
                connections.remove(tenant.actorId(), count);
            }
        }
        // 全局额度配对释放（R-1）：只有 tryAcquire 成功过的连接才释放
        if (Boolean.TRUE.equals(session.getAttributes().get(ATTR_GLOBAL_COUNTED))) {
            com.feige.v2.social.port.ChatConnectionLimiter limiter = connectionLimiter.getIfAvailable();
            if (limiter != null) {
                limiter.release(tenant.actorId());
            }
        }
        ChatSessionGateway wired = gateway.getIfAvailable();
        if (generation instanceof Long value && wired != null) {
            wired.unregisterSession(tenant.actorId(), value);
        }
    }

    // ------------------------------------------------------------------ 帧处理

    private void handleChatSend(WebSocketSession session, ActiveTenant tenant,
                                tools.jackson.databind.JsonNode frame) throws IOException {
        String clientMessageId = frame.path("clientMessageId").asText("");
        PublicId conversationId = parseId(frame.path("conversationId").asText(""));
        PublicId orderId = parseId(frame.path("orderId").asText(""));
        String body = frame.path("body").asText("");
        if (!PublicId.isValid(clientMessageId)) {
            sendError(session, null, ErrorCode.VALIDATION_FAILED, "clientMessageId 必须是 UUIDv7");
            return;
        }
        if (conversationId == null) {
            sendError(session, clientMessageId, ErrorCode.VALIDATION_FAILED, "conversationId 必须是 UUIDv7");
            return;
        }
        if (frame.has("orderId") && orderId == null) {
            sendError(session, clientMessageId, ErrorCode.VALIDATION_FAILED, "orderId 必须是 UUIDv7");
            return;
        }
        if (body.isBlank() || body.codePointCount(0, body.length()) > MAX_BODY_CODEPOINTS) {
            sendError(session, clientMessageId, ErrorCode.VALIDATION_FAILED,
                    "body 长度必须在 1~" + MAX_BODY_CODEPOINTS + " 码点");
            return;
        }
        try {
            SocialCommandContext commandContext = context(tenant, clientMessageId);
            send(session, ackOf(messages.sendIn(commandContext, conversationId, body, null, null, orderId),
                    clientMessageId));
        } catch (V2Exception ex) {
            var details = switch (ex) {
                case com.feige.v2.contracts.access.SchoolActionDenied denied -> denied.details();
                case com.feige.v2.social.application.ConsultationRateLimited limited -> limited.details();
                default -> Map.<String, Object>of();
            };
            sendError(session, clientMessageId, ex.errorCode(), ex.detail(), details);
        } catch (RuntimeException ex) {
            log.warn("ws chat.send 未预期失败 actor={} error={}", tenant.actorId(),
                    ex.getClass().getSimpleName());
            sendError(session, clientMessageId, ErrorCode.INTERNAL_ERROR, "私信发送失败");
        }
    }

    private SocialCommandContext context(ActiveTenant tenant, String clientMessageId) {
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        // ws 帧处理不在 TraceIdFilter 作用域内：MDC 里有就带上（握手线程同线程处理时），没有为 null
        return new SocialCommandContext(tenant, snapshot.status(), snapshot.verificationSchoolId(),
                IdempotencyKey.of(clientMessageId), snapshot.policyVersion(),
                org.slf4j.MDC.get(com.feige.v2.web.error.TraceIdFilter.MDC_KEY));
    }

    private Map<String, Object> ackOf(DirectMessageApplicationService.SentMessage sent, String clientMessageId) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("type", "chat.ack");
        fields.put("clientMessageId", clientMessageId);
        if (sent.message() != null && sent.message().messageId() != null) {
            fields.put("messageId", sent.message().messageId().value());
        }
        fields.put("replay", sent.replay());
        return fields;
    }

    // ------------------------------------------------------------------ 发送

    private boolean pushTo(WebSocketSession guarded, String payloadText, String eventId) {
        try {
            synchronized (guarded) {
                ActiveTenant original = tenantOf(guarded);
                ActiveTenant current = original == null ? null : revalidatedTenant(guarded, original);
                if (current == null) {
                    guarded.close(CloseStatus.POLICY_VIOLATION.withReason("session revoked"));
                    return false;
                }
                payloadText = currentPayload(current, payloadText);
                guarded.sendMessage(new TextMessage(json.chatPush(payloadText, eventId)));
            }
            return true;
        } catch (ProjectionRejected refused) {
            throw refused;
        } catch (IOException | RuntimeException ex) {
            try {
                guarded.close(CloseStatus.SERVER_ERROR);
            } catch (IOException closeFailure) {
                // 对端已断开：关闭失败没有补救动作，但保留诊断线索。
                log.debug("ws 关闭失败 sessionId={} error={}", guarded.getId(),
                        closeFailure.getClass().getSimpleName());
            }
            log.warn("ws 推送失败 sessionId={} error={}", guarded.getId(), ex.getClass().getSimpleName());
            return false;
        }
    }

    private String currentPayload(ActiveTenant tenant, String payloadText) {
        try {
            var payload = json.parse(payloadText);
            if (payload.has("messageId")) {
                PublicId id = PublicId.parse(payload.path("messageId").asText());
                return messages.socketPayload(context(tenant, PublicId.random().value()), id,
                        "READ_RECEIPT".equals(payload.path("kind").asText()));
            }
            if (payload.has("notificationId") && payload.path("tenantId").asLong(-1) == tenant.tenantId()
                    && tenant.actorId().value().equals(payload.path("recipientId").asText())) {
                var fact = notifications.currentFact(PublicId.parse(payload.path("notificationId").asText()),
                        tenant.tenantId(), tenant.actorId());
                var frame = new LinkedHashMap<String, Object>();
                frame.put("notificationId", fact.id().value());
                frame.put("tenantId", fact.tenantId());
                frame.put("recipientId", fact.recipientId().value());
                frame.put("kind", fact.kind());
                frame.put("title", fact.title());
                frame.put("body", fact.body());
                frame.put("route", fact.route());
                frame.put("masked", fact.masked());
                return json.write(frame);
            }
        } catch (RuntimeException unavailable) {
            log.debug("ws 帧投影不可用 actor={} error={}", tenant.actorId(), unavailable.getClass().getSimpleName());
        }
        throw new ProjectionRejected();
    }

    private void send(WebSocketSession session, Map<String, Object> fields) throws IOException {
        WebSocketSession target = guardedOf(session);
        try {
            synchronized (target) { target.sendMessage(new TextMessage(json.write(fields))); }
        } catch (IOException ex) {
            log.warn("ws 帧发送失败 sessionId={} error={}", session.getId(), ex.getClass().getSimpleName());
            throw ex;
        }
    }

    private void sendError(WebSocketSession session, String clientMessageId, ErrorCode code, String message) {
        sendError(session, clientMessageId, code, message, Map.of());
    }

    private void sendError(WebSocketSession session, String clientMessageId, ErrorCode code, String message, Map<String, Object> details) {
        try {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("type", "chat.error");
            if (clientMessageId != null && !clientMessageId.isBlank()) {
                fields.put("clientMessageId", clientMessageId);
            }
            fields.put("code", code.code());
            fields.put("message", message);
            if (!details.isEmpty()) fields.put("details", details);
            send(session, fields);
        } catch (IOException ex) {
            try {
                session.close(CloseStatus.SERVER_ERROR);
            } catch (IOException ignored) {
                // 连接已死
            }
        }
    }

    private WebSocketSession guardedOf(WebSocketSession session) {
        Object guarded = session.getAttributes().get(ATTR_GUARDED_SESSION);
        return guarded instanceof WebSocketSession cast ? cast : session;
    }

    private static ActiveTenant tenantOf(WebSocketSession session) {
        Object tenant = session.getAttributes().get(ChatHandshakeInterceptor.ATTR_TENANT);
        return tenant instanceof ActiveTenant cast ? cast : null;
    }

    private static PublicId parseId(String raw) {
        return PublicId.isValid(raw) ? PublicId.parse(raw) : null;
    }
}
