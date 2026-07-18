package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提醒推送 WebSocket Handler
 * 任务 #12: 迁移 RemindWSSController
 * 端点: /ws/remind
 * 
 * 功能:
 * 1. 用户连接后接收实时提醒推送(点赞/评论/关注/系统通知)
 * 2. 支持已读标记
 * 3. 定时清理过期Session
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RemindWebSocketHandler extends TextWebSocketHandler {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** userId → WebSocketSession */
    private final Map<String, WebSocketSession> userSessions = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId == null) {
            try { session.close(CloseStatus.NOT_ACCEPTABLE); } catch (IOException ignored) {}
            return;
        }
        // 支持多设备: 关闭旧连接，保留新连接
        WebSocketSession old = userSessions.put(userId, session);
        if (old != null && old.isOpen()) {
            try { old.close(CloseStatus.NORMAL); } catch (IOException ignored) {}
        }
        log.info("提醒WebSocket连接: userId={}, sessionId={}", userId, session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId == null) return;

        try {
            Map<String, Object> msg = objectMapper.readValue(message.getPayload(), Map.class);
            String type = (String) msg.get("type");

            if ("markRead".equals(type)) {
                // 标记提醒已读
                String remindId = (String) msg.get("remindId");
                // 修复: remindId 为 null 时 Redis Set 会抛异常
                if (remindId == null || remindId.isEmpty()) {
                    log.warn("提醒已读标记失败: remindId为空, userId={}", userId);
                    return;
                }
                redisTemplate.opsForSet().add("feige:remind:read:" + userId, remindId);
                log.info("提醒已读标记: userId={}, remindId={}", userId, remindId);
            } else if ("ping".equals(type)) {
                session.sendMessage(new TextMessage("{\"type\":\"pong\"}"));
            }
        } catch (Exception e) {
            log.warn("提醒WebSocket消息处理异常: userId={}, err={}", userId, e.getMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId != null) {
            // 仅当当前session是注册的那个时才移除
            WebSocketSession current = userSessions.get(userId);
            if (current != null && current.getId().equals(session.getId())) {
                userSessions.remove(userId);
            }
            log.info("提醒WebSocket断开: userId={}, status={}", userId, status);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        String userId = (String) session.getAttributes().get("userId");
        log.error("提醒WebSocket传输错误: userId={}, err={}", userId, exception.getMessage());
    }

    /**
     * 向指定用户推送提醒
     */
    public void sendRemind(String userId, Object remind) {
        WebSocketSession session = userSessions.get(userId);
        if (session != null && session.isOpen()) {
            try {
                String json = objectMapper.writeValueAsString(remind);
                session.sendMessage(new TextMessage(json));
            } catch (Exception e) {
                log.error("推送提醒失败: userId={}, err={}", userId, e.getMessage());
            }
        }
    }

    /**
     * 检查用户是否在线
     */
    public boolean isUserOnline(String userId) {
        WebSocketSession session = userSessions.get(userId);
        return session != null && session.isOpen();
    }
}
