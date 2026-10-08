package com.feige.v2.bootstrap.e2e;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 聊天实时通道全链 E2E（2026-10-08 WS 专项的收口回归）：
 * 真端口 → 子协议令牌握手 → 对端 REST 发消息 → 本端收到 chat.message 帧。
 *
 * <p>回归点：投递载荷此前是裸文本正文，web 层 chatPush 的 readTree 必拒——
 * 纯文本消息的 WS 推送永远进离线队列无限重试，客户端永远收不到帧。
 * 本用例以"帧到达且 body 可读"钉死该链路；载荷形状由
 * {@code RealtimePayloadsTest} 在序列化层钉死。
 */
@DisplayName("E2E 聊天实时通道：子协议握手 → REST 发消息 → WS 推送到达")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V2ChatRealtimeE2EIT extends V2EndToEndFixture {

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    /** 收帧队列：Listener 只入队，断言在测试线程做（onText 回调在 HttpClient 线程）。 */
    private final ConcurrentLinkedQueue<String> receivedFrames = new ConcurrentLinkedQueue<>();

    @Test
    @DisplayName("对端 REST 发消息 → 本端 WS 收到 chat.message 帧（子协议令牌握手、载荷含正文与 eventId）")
    void wsPushesIncomingMessageToConnectedPeer() throws Exception {
        Session sender = registerAndLogin(SCHOOL_A);
        Session receiver = registerAndLogin(SCHOOL_A);

        Response opened = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiver.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).as("开会话（信封=%s）", opened.body()).isEqualTo(201);
        String conversationId = opened.body().path("id").asText();

        // 接收方以子协议携带令牌握手（浏览器/小程序同口径：令牌不进 URL）
        CompletableFuture<WebSocket> connected = client.newWebSocketBuilder()
                .subprotocols(receiver.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"), listener());
        WebSocket webSocket = connected.get(5, TimeUnit.SECONDS);

        try {
            // 握手成功后发送：afterCommit 投递应命中已注册连接（本地半区直达）
            Response sent = sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                    body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                            .put("kind", "TEXT").put("body", "实时通道回归消息"));
            assertThat(sent.status()).as("REST 发送成功").isEqualTo(201);

            JsonNode frame = nextChatFrame(conversationId, 10);
            assertThat(frame.path("type").asText()).isEqualTo("chat.message");
            assertThat(frame.path("eventId").asText()).as("eventId 供客户端去重").isNotBlank();
            assertThat(frame.path("message").path("body").asText()).isEqualTo("实时通道回归消息");
            assertThat(frame.path("message").path("conversationId").asText()).isEqualTo(conversationId);

            // 第二条：再推一帧（连接复用，非一次性）
            sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                    body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                            .put("kind", "TEXT").put("body", "第二条推送"));
            JsonNode second = nextChatFrame(conversationId, 10);
            assertThat(second.path("message").path("body").asText()).isEqualTo("第二条推送");
        } finally {
            webSocket.abort();
        }
    }

    // ------------------------------------------------------------------ 帧监听

    private WebSocket.Listener listener() {
        return new WebSocket.Listener() {
            @Override
            public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket,
                                                                  CharSequence data, boolean last) {
                receivedFrames.add(data.toString());
                webSocket.request(1);
                return null;
            }
        };
    }

    /**
     * 等待下一帧属于指定会话的 chat.message（推按序到达；其它会话的帧入队跳过）。
     * 放宽窗口 10s：REST 201 返回与 afterCommit 投递之间有真实间隙。
     */
    private JsonNode nextChatFrame(String conversationId, int timeoutSeconds) throws Exception {
        long deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame != null) {
                JsonNode node = json.readTree(frame);
                if ("chat.message".equals(node.path("type").asText())
                        && conversationId.equals(node.path("message").path("conversationId").asText())) {
                    return node;
                }
                // 其它会话的帧：跳过继续等（同一连接只挂一个会话的用例里不该发生，入队序保守处理）
                continue;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("超时未收到会话 " + conversationId + " 的 chat.message 帧；已收帧=" + receivedFrames);
    }
}
