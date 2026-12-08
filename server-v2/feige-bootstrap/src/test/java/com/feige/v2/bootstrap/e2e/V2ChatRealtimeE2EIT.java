package com.feige.v2.bootstrap.e2e;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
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
            String firstMessageId = sent.body().required("id").asText();

            JsonNode frame = nextChatFrame(conversationId, firstMessageId, 10);
            assertThat(frame.path("type").asText()).isEqualTo("chat.message");
            assertThat(frame.path("eventId").asText()).as("eventId 供客户端去重").isNotBlank();
            assertThat(frame.path("message").path("body").asText()).isEqualTo("实时通道回归消息");
            assertThat(frame.path("message").path("conversationId").asText()).isEqualTo(conversationId);

            // 第二条：再推一帧（连接复用，非一次性）
            Response secondSent = sender.post("/api/v2/dm/conversations/" + conversationId + "/messages",
                    body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                            .put("kind", "TEXT").put("body", "第二条推送"));
            assertThat(secondSent.status()).as("第二条 REST 发送成功").isEqualTo(201);
            String secondMessageId = secondSent.body().required("id").asText();
            JsonNode second = nextChatFrame(conversationId, secondMessageId, 10);
            assertThat(second.path("message").path("body").asText()).isEqualTo("第二条推送");

            // 客户端放弃第三条的 ACK，通过对端实际收到的帧确认首次已执行。
            String thirdKey = com.feige.v2.kernel.id.PublicId.random().value();
            String path = "/api/v2/dm/conversations/" + conversationId + "/messages";
            WebSocket sendingSocket = client.newWebSocketBuilder().subprotocols(sender.accessToken)
                    .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"),
                            new WebSocket.Listener() {}).get(5, TimeUnit.SECONDS);
            try {
                sendingSocket.sendText(body().put("type", "chat.send").put("conversationId", conversationId)
                        .put("clientMessageId", thirdKey).put("kind", "TEXT").put("body", "第三条").toString(), true)
                        .get(5, TimeUnit.SECONDS);
                JsonNode third = nextChatFrame(conversationId, 10).path("message");
                assertThat(third.path("body").asText()).isEqualTo("第三条");
                Response retry = sender.post(path, body().put("clientMessageId", thirdKey)
                        .put("kind", "TEXT").put("body", "第三条"));
                assertThat(retry.status()).as("第三条同键 REST 重放").isEqualTo(201);
                assertThat(retry.body().path("id").asText()).isEqualTo(third.path("messageId").asText());
                assertThat(sender.get(path).body().path("items").size()).isEqualTo(3);
                Response fourth = sender.post(path, body().put("clientMessageId",
                        com.feige.v2.kernel.id.PublicId.random().value()).put("kind", "TEXT").put("body", "第四条"));
                assertThat(fourth.status()).isEqualTo(403);
            } finally {
                sendingSocket.abort();
            }
        } finally {
            webSocket.abort();
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.v2.social.port.DirectMessageRepository repository;

    @Test
    void reconnectRecoversEveryOfflineFactBeyondFirstFifty() throws Exception {
        Session sender = registerAndLogin(SCHOOL_A);
        Session receiver = registerAndLogin(SCHOOL_A);
        Response opened = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiver.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).isEqualTo(201);
        var conversation = com.feige.v2.kernel.id.PublicId.parse(opened.body().path("id").asText());
        var senderId = com.feige.v2.kernel.id.PublicId.parse(sender.accountId);
        var receiverId = com.feige.v2.kernel.id.PublicId.parse(receiver.accountId);
        var expected = new java.util.LinkedHashSet<String>();
        for (int i = 0; i < 101; i++) {
            var id = com.feige.v2.kernel.id.PublicId.random();
            repository.insertIfNew(com.feige.v2.social.domain.DirectMessage.send(id, conversation, senderId,
                    receiverId, SCHOOL_A, null, "积压 " + i, "offline-" + id.value(), java.time.Instant.now()));
            expected.add(id.value());
        }
        var seen = new java.util.HashSet<String>();
        var uri = URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat");
        for (int round = 0; round < 2; round++) {
            WebSocket socket = client.newWebSocketBuilder().subprotocols(receiver.accessToken)
                    .buildAsync(uri, listener()).get(5, TimeUnit.SECONDS);
            try {
                while (seen.size() < (round == 0 ? 1 : expected.size())) {
                    seen.add(nextChatFrame(conversation.value(), 10).path("message").path("messageId").asText());
                }
            } finally {
                socket.abort();
            }
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    @DisplayName("处分在连接期间即时拒绝 WS，定向解除后下一帧恢复且本人回执可读")
    void sanctionAndRevocationAreRecheckedForEachWebSocketSend() throws Exception {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        var adminCodes = bindTotp(admin);
        Session sender = registerAndLogin(SCHOOL_A);
        Session receiver = registerAndLogin(SCHOOL_A);
        Response ordinaryUserWrite = sender.post("/api/v2/admin/users/" + sender.accountId + "/sanctions",
                sanctionCreateBody(sender.accountId, adminCodes.next()));
        assertThat(ordinaryUserWrite.status()).as("普通学生不能调用管理端处分建单").isEqualTo(403);
        allowUnverifiedDirectMessages(admin, adminCodes, SCHOOL_A);
        assertThat(actionOutcome(sender, "dm.message.send")).isEqualTo("CONTINUE");
        Response opened = sender.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiver.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).isEqualTo(201);
        String conversationId = opened.body().path("id").asText();
        String createPath = "/api/v2/admin/users/" + sender.accountId + "/sanctions";
        String createKey = newKey("sanction-create");
        var createBody = sanctionCreateBody(sender.accountId, adminCodes.next());
        Response created = admin.postWith(createPath, createKey, createBody);
        assertThat(created.status()).as("管理员通过真实处分建单 REST：%s", created.body()).isEqualTo(201);
        String sanctionId = created.body().required("sanctionId").asText();
        assertThat(created.body().path("version").asLong()).isEqualTo(1);
        Response replayed = admin.postWith(createPath, createKey, createBody);
        assertThat(replayed.status()).isEqualTo(201);
        assertThat(replayed.body().path("sanctionId").asText()).isEqualTo(sanctionId);
        assertThat(replayed.body().path("replayed").asBoolean()).isTrue();
        assertThat(actionOutcome(sender, "dm.message.send")).isEqualTo("USER_SANCTION_DENIED");

        Response receipt = sender.get("/api/v2/me/sanctions");
        assertThat(receipt.status()).as("处分期间本人仍可读取回执").isEqualTo(200);
        assertThat(receipt.body().path("items").size()).isPositive();

        WebSocket socket = client.newWebSocketBuilder().subprotocols(sender.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"), listener())
                .get(5, TimeUnit.SECONDS);
        try {
            String blockedClientMessageId = PublicId.random().value();
            socket.sendText(body().put("type", "chat.send").put("conversationId", conversationId)
                    .put("clientMessageId", blockedClientMessageId).put("kind", "TEXT")
                    .put("body", "处分期间不应发送").toString(), true).get(5, TimeUnit.SECONDS);
            JsonNode denied = nextFrame("chat.error", 10);
            assertThat(denied.path("clientMessageId").asText()).isEqualTo(blockedClientMessageId);
            assertThat(denied.path("details").path("reasonCode").asText()).isEqualTo("USER_SANCTION");
            assertThat(denied.path("details").path("recovery").asText()).isEqualTo("SCHOOL_SANCTIONS");
            assertThat(denied.path("details").path("recoveryPath").asText()).isEqualTo("/v2/pages/sanctions/index");

            Response revoked = admin.postWith("/api/v2/admin/users/" + sender.accountId + "/sanctions/"
                    + sanctionId + "/revoke", newKey("sanction-revoke"), body()
                            .put("expectedVersion", 1)
                            .put("sourceType", "ADMIN_USER_DIRECTORY")
                            .put("sourceId", sender.accountId)
                            .put("sourceRole", "SUBJECT")
                            .put("publicReason", "限制已解除")
                            .put("internalEvidence", "实时处分 WS 回归定向解除")
                            .put("caseReference", "case-ws-revoke")
                            .put("otpCode", adminCodes.next()));
            assertThat(revoked.status()).as("管理员通过真实定向解除 REST：%s", revoked.body()).isEqualTo(200);
            assertThat(revoked.body().path("sanctionId").asText()).isEqualTo(sanctionId);
            String allowedClientMessageId = PublicId.random().value();
            socket.sendText(body().put("type", "chat.send").put("conversationId", conversationId)
                    .put("clientMessageId", allowedClientMessageId).put("kind", "TEXT")
                    .put("body", "解除后下一帧可以发送").toString(), true).get(5, TimeUnit.SECONDS);
            JsonNode ack = nextFrame("chat.ack", 10);
            assertThat(ack.path("clientMessageId").asText()).isEqualTo(allowedClientMessageId);
        } finally {
            socket.abort();
        }
    }

    @Test
    @DisplayName("同账号双校处分按可信学校隔离，乙校换校令牌可继续发送 WS 消息")
    void sameAccountSanctionDoesNotLeakAcrossActiveSchoolMemberships() throws Exception {
        Session adminA = registerAndLoginAdmin(SCHOOL_A);
        Session adminB = registerAndLoginAdmin(SCHOOL_B);
        var adminCodesA = bindTotp(adminA);
        var adminCodesB = bindTotp(adminB);
        Session registeredA = registerAndLogin(SCHOOL_A);
        var accountId = PublicId.parse(registeredA.accountId);
        membershipRepository.insert(com.feige.v2.identity.domain.TenantMembership.grant(
                PublicId.random(), accountId, SCHOOL_B,
                com.feige.v2.contracts.tenant.ActorRole.STUDENT, accountId, Instant.now()));
        Session registeredForB = login(registeredA.phone, SCHOOL_A);
        Response switchedToB = registeredForB.post("/api/v2/auth/schools/switch",
                body().put("targetTenantId", String.valueOf(SCHOOL_B)));
        assertThat(switchedToB.status()).as("真实换校到乙校：%s", switchedToB.body()).isEqualTo(200);
        Session sessionB = new Session(registeredForB.phone, registeredForB.deviceId, switchedToB.body(), SCHOOL_B);
        Session sessionA = registeredA;
        assertThat(sessionA.accountId).isEqualTo(sessionB.accountId);
        assertThat(sessionA.get("/api/v2/auth/me").body().path("tenantId").asText())
                .as("甲校独立有效会话")
                .isEqualTo(String.valueOf(SCHOOL_A));
        assertThat(sessionB.get("/api/v2/auth/me").body().path("tenantId").asText())
                .as("乙校真实换校签发的有效会话")
                .isEqualTo(String.valueOf(SCHOOL_B));

        allowUnverifiedDirectMessages(adminA, adminCodesA, SCHOOL_A);
        allowUnverifiedDirectMessages(adminB, adminCodesB, SCHOOL_B);
        Response created = adminA.postWith("/api/v2/admin/users/" + sessionA.accountId + "/sanctions",
                newKey("cross-school-sanction"), sanctionCreateBody(sessionA.accountId, adminCodesA.next()));
        assertThat(created.status()).as("甲校处分真实建单：%s", created.body()).isEqualTo(201);
        assertThat(actionOutcome(sessionA, "dm.message.send")).isEqualTo("USER_SANCTION_DENIED");
        assertThat(actionOutcome(sessionB, "dm.message.send")).as("同账号乙校有效动作不受甲校处分影响")
                .isEqualTo("CONTINUE");

        Session receiverB = registerAndLogin(SCHOOL_B);
        Response opened = sessionB.post("/api/v2/dm/conversations",
                body().put("peerUserId", receiverB.accountId).put("source", "PROFILE"));
        assertThat(opened.status()).as("乙校会话：%s", opened.body()).isEqualTo(201);
        String conversationId = opened.body().required("id").asText();
        WebSocket socketB = client.newWebSocketBuilder().subprotocols(sessionB.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"), listener())
                .get(5, TimeUnit.SECONDS);
        try {
            String clientMessageId = PublicId.random().value();
            socketB.sendText(body().put("type", "chat.send").put("conversationId", conversationId)
                    .put("clientMessageId", clientMessageId).put("kind", "TEXT")
                    .put("body", "乙校处分隔离后的真实 WS 消息").toString(), true).get(5, TimeUnit.SECONDS);
            JsonNode ack = nextFrame("chat.ack", 10);
            assertThat(ack.path("clientMessageId").asText()).isEqualTo(clientMessageId);
        } finally {
            socketB.abort();
        }
    }

    // ------------------------------------------------------------------ 帧监听

    private WebSocket.Listener listener() {
        return new WebSocket.Listener() {
            private final StringBuilder fragments = new StringBuilder();

            @Override
            public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket,
                                                                  CharSequence data, boolean last) {
                fragments.append(data);
                if (last) {
                    receivedFrames.add(fragments.toString());
                    fragments.setLength(0);
                }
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
        return nextChatFrame(conversationId, null, timeoutSeconds);
    }

    /**
     * 消息投递按至少一次处理，旧事件重放帧可能晚于首次写入到达；按目标 messageId 等待，
     * 避免把上一条的重复帧误判成当前这条消息的投递结果。
     */
    private JsonNode nextChatFrame(String conversationId, String expectedMessageId, int timeoutSeconds)
            throws Exception {
        long deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame != null) {
                JsonNode node = json.readTree(frame);
                if ("chat.message".equals(node.path("type").asText())
                        && conversationId.equals(node.path("message").path("conversationId").asText())
                        && (expectedMessageId == null
                        || expectedMessageId.equals(node.path("message").path("messageId").asText()))) {
                    return node;
                }
                // 其它会话的帧：跳过继续等（同一连接只挂一个会话的用例里不该发生，入队序保守处理）
                continue;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("超时未收到会话 " + conversationId + " 的 chat.message 帧；已收帧=" + receivedFrames);
    }

    private JsonNode nextFrame(String type, int timeoutSeconds) throws Exception {
        long deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame != null) {
                JsonNode node = json.readTree(frame);
                if (type.equals(node.path("type").asText())) return node;
                continue;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("超时未收到 WS 帧 " + type + "；已收帧=" + receivedFrames);
    }

    private void allowUnverifiedDirectMessages(Session admin, TotpCodes codes, long schoolId) {
        String path = "/api/v2/admin/schools/" + schoolId + "/access-policy/workspace";
        Response workspace = admin.get(path);
        assertThat(workspace.status()).isEqualTo(200);
        long version = workspace.body().required("policyVersion").asLong();
        long draftVersion = workspace.body().path("draft").path("version").asLong(0);
        var actions = body().putObject("dm.message.send").put("unverified", "ALLOW").put("verified", "ALLOW");
        var save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", "WS 处分实时回归")
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        save.set("actions", body().set("dm.message.send", actions));
        Response saved = admin.post(path, save);
        assertThat(saved.status()).as("save direct-message action policy: %s", saved.body()).isEqualTo(200);
        Response published = admin.post(path, body().put("operation", "PUBLISH").put("expectedVersion", version)
                .put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", "WS 处分实时回归").put("otpCode", codes.next()));
        assertThat(published.status()).as("publish direct-message action policy: %s", published.body()).isEqualTo(200);
    }

    private tools.jackson.databind.node.ObjectNode sanctionCreateBody(String subjectId, String otpCode) {
        Instant startsAt = Instant.now().minusSeconds(1);
        var command = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", subjectId)
                .put("sourceRole", "SUBJECT");
        command.putArray("actions").add("dm.message.send");
        return command.put("startsAt", startsAt.toString())
                .put("endsAt", startsAt.plusSeconds(600).toString())
                .put("publicReason", "暂时限制发送私信")
                .put("internalEvidence", "仅用于实时处分回归")
                .put("caseReference", "case-ws-sanction")
                .put("otpCode", otpCode);
    }

    private String actionOutcome(Session actor, String action) {
        Response effective = actor.get("/api/v2/auth/me/effective-actions");
        assertThat(effective.status()).as("effective-action endpoint: %s", effective.body()).isEqualTo(200);
        for (JsonNode decision : effective.body().path("actions")) {
            if (action.equals(decision.path("action").asText())) return decision.path("outcome").asText();
        }
        throw new AssertionError("effective-actions omitted " + action);
    }
}
