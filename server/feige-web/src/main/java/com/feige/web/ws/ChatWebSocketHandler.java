package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.security.JwtUtils;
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
    private final ObjectMapper objectMapper = new ObjectMapper();

    // userId → WebSocketSession
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    // userId → 最后活跃时间（用于清理过期连接）
    private final Map<String, Long> lastActiveTime = new ConcurrentHashMap<>();

    private static final long SESSION_TIMEOUT_MS = 5 * 60 * 1000; // 5分钟无活动自动断开

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String userId = extractUserId(session);
        if (userId == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE);
            return;
        }
        // M6修复: 关闭同一用户的旧连接, 避免孤儿Session内存泄漏
        WebSocketSession existingSession = sessions.get(userId);
        if (existingSession != null && existingSession.isOpen()) {
            try {
                existingSession.close(CloseStatus.NORMAL);
            } catch (Exception e) {
                log.warn("关闭旧WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
            }
        }
        sessions.put(userId, session);
        lastActiveTime.put(userId, System.currentTimeMillis());
        log.info("WebSocket连接建立: userId={}, sessionId={}", userId, session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String userId = extractUserId(session);
        if (userId == null) return;

        // 更新最后活跃时间
        lastActiveTime.put(userId, System.currentTimeMillis());

        Map<String, Object> payload = objectMapper.readValue(message.getPayload(), Map.class);
        String type = (String) payload.get("type");

        switch (type) {
            case "send" -> {
                String receiverId = (String) payload.get("receiverId");
                String content = (String) payload.get("content");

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
                WebSocketSession receiverSession = sessions.get(receiverId);
                if (receiverSession != null && receiverSession.isOpen()) {
                    Map<String, Object> msg = Map.of(
                            "type", "message",
                            "messageId", chat.getId(),
                            "senderId", userId,
                            "content", sanitizedContent,
                            "timestamp", LocalDateTime.now().toString()
                    );
                    receiverSession.sendMessage(new TextMessage(objectMapper.writeValueAsString(msg)));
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
            sessions.remove(userId);
            lastActiveTime.remove(userId);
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
        for (Map.Entry<String, Long> entry : lastActiveTime.entrySet()) {
            String userId = entry.getKey();
            long lastActive = entry.getValue();
            if (now - lastActive > SESSION_TIMEOUT_MS) {
                WebSocketSession session = sessions.get(userId);
                if (session != null && session.isOpen()) {
                    try {
                        session.close(CloseStatus.NORMAL);
                    } catch (Exception e) {
                        log.warn("清理过期WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
                    }
                }
                sessions.remove(userId);
                lastActiveTime.remove(userId);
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
