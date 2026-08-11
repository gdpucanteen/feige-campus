package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.security.JwtUtils;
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

import java.net.URI;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天WebSocket Handler
 *
 * 协议:
 * 1. 连接: ws://host/ws/chat?token=xxx
 * 2. 发送消息: {"type":"send","receiverId":"xxx","content":"xxx"}
 * 3. 接收消息: {"type":"message","senderId":"xxx","content":"xxx","timestamp":"xxx"}
 * 4. 已读: {"type":"read","chaterId":"xxx"}
 * 5. 心跳: {"type":"ping"} → {"type":"pong"}
 *
 * 安全修复:
 * - M3: WebSocket消息内容XSS消毒（Jsoup.clean）
 * - M4: Session Map定期清理过期连接（防内存泄漏）
 * - M6: JWT Token从握手属性获取，不在日志中记录URL
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final JwtUtils jwtUtils;
    private final ChatService chatService;
    private final BlockRecordService blockRecordService;
    // INFRA-021修复: 注入Spring管理的ObjectMapper Bean(含JavaTimeModule), 不再new ObjectMapper()
    private final ObjectMapper objectMapper;
    // BUG-P2-11: 注入WebSocketPushService用于离线消息补偿
    private final WebSocketPushService webSocketPushService;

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

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String userId = extractUserId(session);
        if (userId == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE);
            return;
        }
        // M6修复: 关闭同一用户的旧连接, 避免孤儿Session内存泄漏
        SessionEntry existingEntry = sessionMap.get(userId);
        if (existingEntry != null && existingEntry.session.isOpen()) {
            try {
                existingEntry.session.close(CloseStatus.NORMAL);
            } catch (Exception e) {
                log.warn("关闭旧WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
            }
        }
        sessionMap.put(userId, new SessionEntry(session, System.currentTimeMillis()));
        log.info("WebSocket连接建立: userId={}, sessionId={}", userId, session.getId());

        // BUG-P2-11: 用户重连时投递离线消息补偿
        // 使用Handler自己的session投递，避免registry中找不到session导致死循环
        try {
            int delivered = webSocketPushService.deliverOfflineMessages(userId, session);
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

        // 更新最后活跃时间
        SessionEntry entry = sessionMap.get(userId);
        if (entry != null) {
            entry.lastActiveTime = System.currentTimeMillis();
        }

        Map<String, Object> payload = objectMapper.readValue(message.getPayload(), Map.class);
        String type = (String) payload.get("type");

        switch (type) {
            case "send" -> {
                String receiverId = (String) payload.get("receiverId");
                String content = (String) payload.get("content");

                // 历史问题修复: receiverId 为 null 时拒绝发送，避免数据库写入异常和离线缓冲 key 异常
                if (receiverId == null || receiverId.isBlank()) {
                    log.warn("WebSocket消息接收者为空: userId={}", userId);
                    Map<String, Object> errorMsg = Map.of(
                            "type", "error",
                            "message", "消息接收者不能为空"
                    );
                    session.sendMessage(new TextMessage(objectMapper.writeValueAsString(errorMsg)));
                    return;
                }

                // INFRA-047修复: 校验发送者是否被接收者拉黑
                if (blockRecordService.isBlocked(receiverId, userId)) {
                    log.warn("消息发送被拦截: sender={} 被 receiver={} 拉黑", userId, receiverId);
                    Map<String, Object> blockMsg = Map.of(
                            "type", "blocked",
                            "message", "对方已将你拉黑，消息无法发送"
                    );
                    session.sendMessage(new TextMessage(objectMapper.writeValueAsString(blockMsg)));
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
                chatService.markAsRead(userId, chatterId);
            }
            case "ping" -> {
                session.sendMessage(new TextMessage("{\"type\":\"pong\"}"));
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        String userId = extractUserId(session);
        if (userId != null) {
            sessionMap.remove(userId);
            log.info("WebSocket连接关闭: userId={}, status={}", userId, status);
        }
    }

    /**
     * M4修复: 定时清理过期WebSocket连接，防止内存泄漏
     * 每60秒执行一次，清理超过5分钟无活动的连接
     */
    @Scheduled(fixedRate = 60000)
    public void cleanupExpiredSessions() {
        long now = System.currentTimeMillis();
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
                sessionMap.remove(userId);
                log.info("清理过期WebSocket连接: userId={}", userId);
            }
        }
    }

    /**
     * M6修复: 从握手属性或URL query中提取userId，不在日志中记录完整URL
     */
    private String extractUserId(WebSocketSession session) {
        // 优先从握手属性获取（WebSocketInterceptor可能已设置）
        Map<String, Object> attrs = session.getAttributes();
        Object userIdAttr = attrs.get("userId");
        if (userIdAttr instanceof String s && !s.isBlank()) {
            return s;
        }

        // 降级: 从URL query参数解析token（不在日志中记录URL本身）
        URI uri = session.getUri();
        if (uri == null) return null;
        String query = uri.getQuery();
        if (query == null) return null;
        for (String param : query.split("&")) {
            String[] kv = param.split("=", 2);
            if ("token".equals(kv[0]) && kv.length == 2) {
                return jwtUtils.getUserId(kv[1]);
            }
        }
        return null;
    }
}
