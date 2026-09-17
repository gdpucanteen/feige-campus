package com.feige.web.ws;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.service.ChatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天WebSocket Handler
 *
 * T4.3 协议规格（写入 api-contracts.md）:
 * 1. 连接: ws://host/ws/chat （鉴权: Authorization头 Bearer token 或 Sec-WebSocket-Protocol 子协议头）
 *    握手阶段由 JwtHandshakeInterceptor 校验 JWT 并注入 userId 到 session attributes
 *    未鉴权连接在握手阶段被拒绝（HTTP 401）
 * 2. 发送消息: {"type":"send","receiverId":"xxx","content":"xxx"}
 * 3. 接收消息: {"type":"message","messageId":"xxx","senderId":"xxx","content":"xxx","timestamp":"xxx"}
 * 4. 已读: {"type":"read","chaterId":"xxx"}
 * 5. 心跳: {"type":"ping"} → {"type":"pong"} （客户端发起）
 *    T4.3新增: 服务端每30s主动发 {"type":"heartbeat"} 保活，客户端收到后可不做响应
 * 6. 断线重连: 客户端指数退避重连，重连后服务端自动投递离线消息（Redis缓冲）
 *
 * 安全修复:
 * - M3: WebSocket消息内容XSS消毒（Jsoup.clean）
 * - M4: Session Map定期清理过期连接（防内存泄漏）
 * - M6/INFRA-006: JWT Token仅从握手属性获取，不在URL中传递
 * - T4.1: 自发自收在握手层和消息层双重拦截
 * - T4.3: 连接数上限保护
 *
 * ┌─ 防复发措施 (RC-1/RC-3) ──────────────────────────────────────┐
 * │ RC-1 外部输入未校验:                                           │
 * │   - type==null → switch NPE，必须前置 null 检查               │
 * │   - receiverId/chatterId/messageId 必须 null+blank 校验      │
 * │   - 消息内容大小限制 (4KB + 5000字)                           │
 * │                                                               │
 * │ RC-3 并发状态不一致:                                           │
 * │   - ConcurrentHashMap 遍历时禁止迭代中 remove                 │
 * │   - 统一模式: 先收集 toRemove List → 迭代后批量删除            │
 * │   - SessionEntry 合并 session+lastActiveTime 避免双Map不一致  │
 * └───────────────────────────────────────────────────────────────┘
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final ChatService chatService;
    private final BlockRecordService blockRecordService;
    // INFRA-021修复: 注入Spring管理的ObjectMapper Bean(含JavaTimeModule), 不再new ObjectMapper()
    private final ObjectMapper objectMapper;
    // BUG-P2-11: 注入WebSocketPushService用于离线消息补偿
    private final WebSocketPushService webSocketPushService;
    // P1修复: 注入RedisTemplate用于消息频率控制
    private final org.springframework.data.redis.core.RedisTemplate<String, String> redisTemplate;
    // R10-BUG-5修复: 注入会话注册中心 — 连接建立/关闭时注册/注销，
    // 使 WebSocketEventListener/WebSocketPushService 的事件实时推送链路生效
    private final WebSocketSessionRegistry sessionRegistry;

    // INFRA-034修复: 使用单一ConcurrentHashMap, 合并sessions和lastActiveTime, 避免Map不一致
    private static final class SessionEntry {
        final WebSocketSession session;
        volatile long lastActiveTime;

        SessionEntry(WebSocketSession session, long lastActiveTime) {
            this.session = session;
            this.lastActiveTime = lastActiveTime;
        }
    }
    // userId → SessionEntry (session + lastActiveTime)
    private final Map<String, SessionEntry> sessionMap = new ConcurrentHashMap<>();

    private static final long SESSION_TIMEOUT_MS = 5 * 60 * 1000; // 5分钟无活动自动断开

    /** T4.3: 最大并发连接数 */
    private static final int MAX_CONNECTIONS = 10000;

    private static final String HEARTBEAT_MSG = "{\"type\":\"heartbeat\"}";

    // R10-BUG-6修复: 并发发送保护参数 — 发送超时5s、缓冲上限256KB(超限关闭不可靠连接)
    private static final int SEND_TIME_LIMIT_MS = 5000;
    private static final int SEND_BUFFER_SIZE_LIMIT = 256 * 1024;

    // R10-BUG-9修复: bbs_chat.state 语义扩展 — 1=未读 2=已读 3=已撤回
    // （撤回落库已统一收敛到 ChatServiceImpl.recallMessage，状态常量随迁）

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String userId = extractUserId(session);
        if (userId == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE);
            return;
        }
        // M6修复: 关闭同一用户的旧连接, 避免孤儿Session内存泄漏
        // 先从map移除旧条目再检查连接上限，防止重连用户被误拒
        SessionEntry existingEntry = sessionMap.remove(userId);
        if (existingEntry != null && existingEntry.session.isOpen()) {
            try {
                existingEntry.session.close(CloseStatus.NORMAL);
            } catch (Exception e) {
                log.warn("关闭旧WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
            }
        }
        // T4.3: 连接数上限保护
        if (sessionMap.size() >= MAX_CONNECTIONS) {
            log.warn("WebSocket连接数已达上限{}，拒绝新连接: userId={}", MAX_CONNECTIONS, userId);
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        // R10-BUG-6修复: 用 ConcurrentWebSocketSessionDecorator 包装后再入表 —
        // 心跳定时线程、其他用户发送线程、事件推送线程可能并发写同一 session，
        // Tomcat 原生 WebSocketSession 非线程安全，并发写会抛 IllegalStateException
        WebSocketSession concurrentSession =
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_SIZE_LIMIT);
        sessionMap.put(userId, new SessionEntry(concurrentSession, System.currentTimeMillis()));
        log.info("WebSocket连接建立: userId={}, sessionId={}, online={}", userId, session.getId(), sessionMap.size());

        // R10-BUG-5修复: 注册到会话注册中心，使事件实时推送(getLocalSession)可用
        try {
            sessionRegistry.register(userId, concurrentSession);
        } catch (Exception e) {
            log.warn("WebSocket注册中心注册失败(不影响连接): userId={}, err={}", userId, e.getMessage());
        }

        // BUG-P2-11: 用户重连时投递离线消息补偿
        // 使用Handler自己的session投递，避免registry中找不到session导致死循环
        try {
            int delivered = webSocketPushService.deliverOfflineMessages(userId, concurrentSession);
            if (delivered > 0) {
                log.info("离线消息补偿投递: userId={}, count={}", userId, delivered);
            }
        } catch (Exception e) {
            log.warn("离线消息补偿投递失败: userId={}, err={}", userId, e.getMessage());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String userId = extractUserId(session);
        if (userId == null) return;

        // R10-BUG-6修复: 回包统一走注册表中的并发安全包装 session，
        // 避免读线程直写裸 session 与心跳/推送线程并发写冲突
        SessionEntry selfEntry = sessionMap.get(userId);
        WebSocketSession self = (selfEntry != null) ? selfEntry.session : session;

        // Bug #191修复: 消息大小限制 — 单条消息最大4KB，防滥用
        final int MAX_MESSAGE_SIZE = 4 * 1024; // 4KB
        if (message.getPayloadLength() > MAX_MESSAGE_SIZE) {
            Map<String, Object> errorMsg = Map.of(
                    "type", "error",
                    "message", "消息内容过大，最大允许 " + MAX_MESSAGE_SIZE + " 字节"
            );
            self.sendMessage(new TextMessage(objectMapper.writeValueAsString(errorMsg)));
            return;
        }

        // 更新最后活跃时间
        SessionEntry entry = sessionMap.get(userId);
        if (entry != null) {
            entry.lastActiveTime = System.currentTimeMillis();
        }

        // 使用 TypeReference 实现类型安全的反序列化，消除 unchecked 警告
        Map<String, Object> payload = objectMapper.readValue(message.getPayload(),
                new TypeReference<Map<String, Object>>() {});
        String type = (String) payload.get("type");

        // 防复发(RC-1): 使用 WsInputValidator 统一校验 type 字段，防止 switch(null) NPE
        if (type == null || type.isBlank()) {
            Map<String, Object> nullTypeMsg = Map.of(
                    "type", "error",
                    "message", "消息缺少type字段或type为空"
            );
            self.sendMessage(new TextMessage(objectMapper.writeValueAsString(nullTypeMsg)));
            return;
        }

        switch (type) {
            case "send" -> {
                String receiverId = (String) payload.get("receiverId");
                String content = (String) payload.get("content");

                // P1修复: 消息长度限制（防滥用刷屏/撑爆Redis离线队列）
                final int MAX_CONTENT_LENGTH = 5000;
                if (content != null && content.length() > MAX_CONTENT_LENGTH) {
                    Map<String, Object> errorMsg = Map.of(
                            "type", "error",
                            "message", "消息内容不能超过" + MAX_CONTENT_LENGTH + "字"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(errorMsg)));
                    return;
                }

                // P1修复: 频率控制 — 每用户每秒最多3条消息
                // SEC-WS-02修复: 使用 Lua 脚本将 increment 和 expire 合并为原子操作，防止 expire 失败导致永久限流
                String rateLimitKey = "chat_rate:" + userId;
                Long count = redisTemplate.execute(
                    new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                        "local c = redis.call('INCR', KEYS[1]) " +
                        "if c == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end " +
                        "return c", Long.class),
                    java.util.Collections.singletonList(rateLimitKey),
                    "1"
                );
                if (count != null && count > 3) {
                    Map<String, Object> rateMsg = Map.of(
                            "type", "error",
                            "message", "发送过于频繁，请稍后再试"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(rateMsg)));
                    return;
                }

                // T4.1修复: 仅当 senderId == receiverId 时拒绝自发自收
                if (userId.equals(receiverId)) {
                    log.warn("WebSocket自发自收被拦截: userId={}", userId);
                    Map<String, Object> errorMsg = Map.of(
                            "type", "error",
                            "message", "不能给自己发消息"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(errorMsg)));
                    return;
                }

                // 历史问题修复: receiverId 为 null 时拒绝发送，避免数据库写入异常和离线缓冲 key 异常
                if (receiverId == null || receiverId.isBlank()) {
                    log.warn("WebSocket消息接收者为空: userId={}", userId);
                    Map<String, Object> errorMsg = Map.of(
                            "type", "error",
                            "message", "消息接收者不能为空"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(errorMsg)));
                    return;
                }

                // INFRA-047修复: 校验发送者是否被接收者拉黑
                if (blockRecordService.isBlocked(receiverId, userId)) {
                    log.warn("消息发送被拦截: sender={} 被 receiver={} 拉黑", userId, receiverId);
                    Map<String, Object> blockMsg = Map.of(
                            "type", "blocked",
                            "message", "对方已将你拉黑，消息无法发送"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(blockMsg)));
                    return;
                }

                // M3修复: XSS消毒 — 清理WebSocket消息中的恶意HTML/JS
                String sanitizedContent = Jsoup.clean(content != null ? content : "", Safelist.none());

                if (sanitizedContent.isBlank()) {
                    log.warn("WebSocket消息被XSS过滤后为空: userId={}", userId);
                    return;
                }

                // 保存消息到数据库
                Chat chat = new Chat();
                chat.setSenderId(userId);
                chat.setReceiverId(receiverId);
                chat.setMessageContent(sanitizedContent);
                chat.setMessageType(1);
                chat = chatService.sendMessage(chat);

                // 推送给接收者（如果在线）
                SessionEntry receiverEntry = sessionMap.get(receiverId);
                Map<String, Object> msg = Map.of(
                        "type", "message",
                        "messageId", chat.getId(),
                        "senderId", userId,
                        "content", sanitizedContent,
                        "timestamp", LocalDateTime.now().toString()
                );
                String msgJson = objectMapper.writeValueAsString(msg);

                if (receiverEntry != null && receiverEntry.session.isOpen()) {
                    receiverEntry.session.sendMessage(new TextMessage(msgJson));
                } else {
                    // BUG-P2-11: 接收者离线时，消息缓冲到Redis队列，重连后自动投递
                    // 使用bufferOffline而非pushRawToUser，避免registry中找到其他类型session导致跨端串投
                    webSocketPushService.bufferOffline(receiverId, msgJson);
                    log.debug("接收者离线，消息已缓冲: receiverId={}, messageId={}", receiverId, chat.getId());
                }
            }
            case "read" -> {
                // S3修复: Java变量名改为chatterId，但JSON key保持chaterId(协议兼容)
                String chatterId = (String) payload.get("chaterId");
                // 历史问题修复: chatterId 为 null 时拒绝，避免 markAsRead NPE
                if (chatterId == null || chatterId.isBlank()) {
                    Map<String, Object> errorMsg = Map.of(
                            "type", "error",
                            "message", "已读标记缺少对话方ID"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(errorMsg)));
                    return;
                }
                chatService.markAsRead(userId, chatterId);

                // R2: 向发送方推送已读回执
                SessionEntry senderEntry = sessionMap.get(chatterId);
                if (senderEntry != null && senderEntry.session.isOpen()) {
                    try {
                        Map<String, Object> readReceipt = Map.of(
                                "type", "read_receipt",
                                "readerId", userId,
                                "timestamp", LocalDateTime.now().toString()
                        );
                        senderEntry.session.sendMessage(new TextMessage(objectMapper.writeValueAsString(readReceipt)));
                    } catch (Exception e) {
                        log.debug("已读回执推送失败: reader={}, sender={}, err={}", userId, chatterId, e.getMessage());
                    }
                }
            }
            case "ping" -> {
                self.sendMessage(new TextMessage("{\"type\":\"pong\"}"));
            }
            // AF2: 消息撤回协议
            // R10-BUG-9修复: 撤回先落库(state=3)再推送 — 防止接收者拉历史时消息"复活"；
            // 接收者离线时撤回通知缓冲到 Redis；处理完毕给发送者回执，消除 UI 状态不一致。
            case "recall" -> {
                String messageId = (String) payload.get("messageId");
                String receiverId = (String) payload.get("receiverId");
                if (messageId == null || messageId.isBlank() || receiverId == null || receiverId.isBlank()) {
                    Map<String, Object> badReqMsg = Map.of(
                            "type", "error",
                            "message", "撤回请求缺少必要参数"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(badReqMsg)));
                    return;
                }
                // SEC-WS-03修复: 实际校验 messageId 是否由当前用户发送，防止恶意撤回他人消息
                // 通过 ChatService 查询消息记录，确认 senderId == userId
                Chat chatMsg = chatService.getById(messageId);
                if (chatMsg == null || !userId.equals(chatMsg.getSenderId())) {
                    log.warn("SEC-WS-03: 消息撤回被拒绝(非发送者): userId={}, messageId={}, actualSender={}",
                            userId, messageId, chatMsg != null ? chatMsg.getSenderId() : "null");
                    Map<String, Object> denyMsg = Map.of(
                            "type", "error",
                            "message", "只能撤回自己发送的消息"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(denyMsg)));
                    return;
                }
                // 校验接收者一致性
                if (!receiverId.equals(chatMsg.getReceiverId())) {
                    log.warn("SEC-WS-03: 消息撤回接收者不一致: userId={}, messageId={}, expected={}, got={}",
                            userId, messageId, chatMsg.getReceiverId(), receiverId);
                    Map<String, Object> mismatchMsg = Map.of(
                            "type", "error",
                            "message", "撤回请求参数错误"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(mismatchMsg)));
                    return;
                }
                // R10-BUG-9修复: 撤回状态持久化 — bbs_chat.state 3=已撤回
                // V2复审修复(V2-1/V2-D2-06): bbs_chat 为"双方各存一份副本"设计（主键不同），
                // 原按主键单条 update 只置发送者副本，接收者副本 state 仍为 1/2，
                // 接收者拉历史时消息"复活"。统一改调 ChatService.recallMessage 同时撤回双副本
                // （方法内部含与上方等价的归属校验，双保险）。
                boolean recalled = chatService.recallMessage(messageId, userId);
                if (!recalled) {
                    log.warn("消息撤回落库失败: userId={}, messageId={}", userId, messageId);
                    Map<String, Object> failMsg = Map.of(
                            "type", "error",
                            "message", "撤回失败，请稍后重试"
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(failMsg)));
                    return;
                }
                log.info("消息撤回成功: sender={}, receiver={}, messageId={}", userId, receiverId, messageId);
                Map<String, Object> recallMsg = Map.of(
                        "type", "recall",
                        "messageId", messageId,
                        "recallerId", userId,
                        "timestamp", LocalDateTime.now().toString()
                );
                String recallJson = objectMapper.writeValueAsString(recallMsg);
                // 向接收方推送撤回通知（离线时缓冲，重连后投递）
                SessionEntry receiverEntry = sessionMap.get(receiverId);
                if (receiverEntry != null && receiverEntry.session.isOpen()) {
                    try {
                        receiverEntry.session.sendMessage(new TextMessage(recallJson));
                    } catch (Exception e) {
                        log.debug("撤回通知推送失败，转离线缓冲: sender={}, receiver={}, err={}",
                                userId, receiverId, e.getMessage());
                        webSocketPushService.bufferOffline(receiverId, recallJson);
                    }
                } else {
                    webSocketPushService.bufferOffline(receiverId, recallJson);
                }
                // 给发送者回执，客户端可确认撤回成功并更新 UI
                try {
                    Map<String, Object> ackMsg = Map.of(
                            "type", "recall_ack",
                            "messageId", messageId,
                            "timestamp", LocalDateTime.now().toString()
                    );
                    self.sendMessage(new TextMessage(objectMapper.writeValueAsString(ackMsg)));
                } catch (Exception e) {
                    log.debug("撤回回执推送失败: userId={}, messageId={}, err={}", userId, messageId, e.getMessage());
                }
            }
            default -> {
                // 历史问题修复: 未知消息类型返回错误，避免客户端无响应等待
                Map<String, Object> unknownMsg = Map.of(
                        "type", "error",
                        "message", "未知的消息类型: " + type
                );
                self.sendMessage(new TextMessage(objectMapper.writeValueAsString(unknownMsg)));
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        String userId = extractUserId(session);
        if (userId != null) {
            // P1修复/R10-BUG-6: 只有当当前 session 就是 map 中存储的那个时才移除。
            // map 中存放的是 ConcurrentWebSocketSessionDecorator，按 sessionId 对比
            // 防止重连场景：旧连接关闭时把新连接也踢出 map
            SessionEntry entry = sessionMap.get(userId);
            if (entry != null && java.util.Objects.equals(entry.session.getId(), session.getId())) {
                sessionMap.remove(userId, entry);
                log.info("WebSocket连接关闭: userId={}, status={}", userId, status);
            } else {
                log.debug("WebSocket旧连接关闭(已有新连接替代): userId={}, status={}", userId, status);
            }
            // R10-BUG-5修复: 从注册中心注销（最后一条连接关闭时清理 Redis 在线标记）
            try {
                sessionRegistry.unregister(userId, session);
            } catch (Exception e) {
                log.warn("WebSocket注册中心注销失败: userId={}, err={}", userId, e.getMessage());
            }
        }
    }

    /**
     * 审计P0-4②③修复: 供 WebSocketPushRelayConfig 中继调用——REST 落库的私信
     * （ChatServiceImpl 经 Redis pub/sub 发布）与通知类事件经此送达聊天连接。
     * 聊天连接只登记在本 handler 的 sessionMap（不进全局 registry），故中继必须直达本类；
     * 接收者离线时落入共享 Redis 离线缓冲，重连时由 deliverOfflineMessages 自动投递。
     */
    public void pushRawMessage(String userId, String json) {
        SessionEntry entry = sessionMap.get(userId);
        if (entry != null && entry.session.isOpen()) {
            try {
                entry.session.sendMessage(new TextMessage(json));
            } catch (Exception e) {
                log.warn("实时消息直投失败，转离线缓冲: userId={}, err={}", userId, e.getMessage());
                webSocketPushService.bufferOffline(userId, json);
            }
        } else {
            webSocketPushService.bufferOffline(userId, json);
        }
    }

    /**
     * T4.3: 服务端30s心跳 — 主动向所有在线连接发送heartbeat保活。
     * 客户端收到后无需响应（但可以回ping）；若连接已断开则从sessionMap移除。
     * R10-BUG-8修复: 使用 ConcurrentHashMap 两参条件 remove —
     * 旧实现 "收集key后 sessionMap::remove" 在收集与删除窗口期会把用户重连的新连接误删。
     */
    @Scheduled(fixedRate = 30000)
    public void sendHeartbeat() {
        if (sessionMap.isEmpty()) return;
        TextMessage heartbeat = new TextMessage(HEARTBEAT_MSG);
        // SEC-WS-01修复: 先收集要移除的 entry，迭代结束后统一条件删除，避免 weakly consistent 迭代器跳过 entry
        List<Map.Entry<String, SessionEntry>> toRemove = new ArrayList<>();
        for (Map.Entry<String, SessionEntry> entry : sessionMap.entrySet()) {
            SessionEntry se = entry.getValue();
            if (se.session.isOpen()) {
                try {
                    se.session.sendMessage(heartbeat);
                } catch (Exception e) {
                    log.debug("心跳发送失败，移除连接: userId={}, err={}", entry.getKey(), e.getMessage());
                    toRemove.add(entry);
                }
            } else {
                toRemove.add(entry);
            }
        }
        // 条件删除无效连接（仅当 key 仍映射到同一 entry 时才移除，保护重连新连接）
        for (Map.Entry<String, SessionEntry> entry : toRemove) {
            sessionMap.remove(entry.getKey(), entry.getValue());
        }
    }

    /**
     * M4修复: 定时清理过期WebSocket连接，防止内存泄漏
     * 每60秒执行一次，清理超过5分钟无活动的连接
     * R10-BUG-8修复: 两参条件 remove，防误删收集期间重连的新连接
     */
    @Scheduled(fixedRate = 60000)
    public void cleanupExpiredSessions() {
        long now = System.currentTimeMillis();
        // SEC-WS-01修复: 先收集要移除的 entry，避免迭代中 remove 跳过 entry
        List<Map.Entry<String, SessionEntry>> toRemove = new ArrayList<>();
        for (Map.Entry<String, SessionEntry> entry : sessionMap.entrySet()) {
            String userId = entry.getKey();
            SessionEntry sessionEntry = entry.getValue();
            if (now - sessionEntry.lastActiveTime > SESSION_TIMEOUT_MS) {
                if (sessionEntry.session.isOpen()) {
                    try {
                        sessionEntry.session.close(CloseStatus.NORMAL);
                    } catch (Exception e) {
                        log.warn("清理过期WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
                    }
                }
                toRemove.add(entry);
                log.info("清理过期WebSocket连接: userId={}", userId);
            }
        }
        // 条件删除（仅当 key 仍映射到同一 entry 时才移除，保护重连新连接）
        for (Map.Entry<String, SessionEntry> entry : toRemove) {
            sessionMap.remove(entry.getKey(), entry.getValue());
        }
    }

    /**
     * T4.1修复/M6修复/INFRA-006修复: 仅从握手属性提取userId。
     * JwtHandshakeInterceptor 在握手阶段已完成 JWT 验证并注入 userId 到 session attributes，
     * 不再从 URL query 参数解析 token（防止 token 通过 URL/日志/Referer/浏览器历史泄露）。
     * 未鉴权连接在握手阶段已被 JwtHandshakeInterceptor 拒绝，不会进入此方法。
     */
    private String extractUserId(WebSocketSession session) {
        Map<String, Object> attrs = session.getAttributes();
        Object userIdAttr = attrs.get("userId");
        if (userIdAttr instanceof String s && !s.isBlank()) {
            return s;
        }
        return null;
    }
}
