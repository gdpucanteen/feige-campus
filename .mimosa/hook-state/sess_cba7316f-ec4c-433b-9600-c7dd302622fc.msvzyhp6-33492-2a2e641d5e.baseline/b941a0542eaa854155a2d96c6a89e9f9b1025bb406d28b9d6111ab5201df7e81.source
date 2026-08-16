package com.feige.web.ws;

import com.fasterxml.jackson.core.type.TypeReference;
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
    // INFRA-021修复: 注入Spring管理的ObjectMapper Bean(含JavaTimeModule), 不再new ObjectMapper()
    private final ObjectMapper objectMapper;
    // BUG-P2-11: 注入WebSocketPushService用于离线消息补偿
    private final WebSocketPushService webSocketPushService;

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

        // BUG-P2-11: 用户重连时投递离线消息补偿
        try {
            int delivered = webSocketPushService.deliverOfflineMessages(userId);
            if (delivered > 0) {
                log.info("提醒WebSocket离线消息补偿: userId={}, count={}", userId, delivered);
            }
        } catch (Exception e) {
            log.warn("提醒WebSocket离线消息补偿失败: userId={}, err={}", userId, e.getMessage());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId == null) return;

        try {
            // 使用 TypeReference 实现类型安全的反序列化，消除 unchecked 警告
            Map<String, Object> msg = objectMapper.readValue(message.getPayload(),
                    new TypeReference<Map<String, Object>>() {});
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
     * BUG-P2-11: 用户离线时通过WebSocketPushService缓冲到Redis，重连后自动投递
     *
     * 历史问题修复:
     * 1. userId 为 null 时直接返回，避免 ConcurrentHashMap.get(null) 抛 NPE
     * 2. JSON 序列化提取到公共位置，避免在线/离线分支重复序列化
     */
    public void sendRemind(String userId, Object remind) {
        if (userId == null || userId.isBlank()) {
            log.warn("推送提醒失败: userId为空");
            return;
        }
        // 统一序列化，避免在线/离线分支重复调用
        String json;
        try {
            json = objectMapper.writeValueAsString(remind);
        } catch (Exception e) {
            log.error("提醒JSON序列化失败: userId={}, err={}", userId, e.getMessage());
            return;
        }

        WebSocketSession session = userSessions.get(userId);
        if (session != null && session.isOpen()) {
            try {
                session.sendMessage(new TextMessage(json));
            } catch (Exception e) {
                log.error("推送提醒失败: userId={}, err={}", userId, e.getMessage());
            }
        } else {
            // BUG-P2-11: 用户离线，消息缓冲到Redis队列
            // 使用bufferOffline而非pushRawToUser，避免registry中找到其他类型session导致跨端串投
            try {
                webSocketPushService.bufferOffline(userId, json);
                log.debug("用户离线，提醒已缓冲: userId={}", userId);
            } catch (Exception e) {
                log.error("离线提醒缓冲失败: userId={}, err={}", userId, e.getMessage());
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
