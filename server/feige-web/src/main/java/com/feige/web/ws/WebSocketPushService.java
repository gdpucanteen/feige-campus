package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;

/**
 * P2-13: WebSocket 推送服务 — 统一的实时推送 API
 * <p>
 * 所有需要通过 WebSocket 推送消息的服务都应使用此服务，
 * 而不是直接操作 WebSocketSession。
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebSocketPushService {

    private final WebSocketSessionRegistry sessionRegistry;
    private final ObjectMapper objectMapper;

    /**
     * 向指定用户推送消息
     * - 用户在线: 直接推送
     * - 用户离线: 缓冲到 Redis，下次连接时推送
     *
     * @param userId  目标用户ID
     * @param message WebSocket 消息
     */
    public void pushToUser(String userId, WebSocketMessage message) {
        try {
            String json = objectMapper.writeValueAsString(message);
            WebSocketSession session = sessionRegistry.getLocalSession(userId);

            if (session != null && session.isOpen()) {
                session.sendMessage(new TextMessage(json));
                log.debug("WebSocket推送成功: userId={}, type={}", userId, message.getType());
            } else {
                sessionRegistry.bufferOfflineMessage(userId, json);
                log.debug("WebSocket离线缓冲: userId={}, type={}", userId, message.getType());
            }
        } catch (Exception e) {
            log.error("WebSocket推送失败: userId={}, type={}, err={}",
                    userId, message.getType(), e.getMessage());
        }
    }

    /**
     * 向指定用户推送原始 JSON 消息
     */
    public void pushRawToUser(String userId, String json) {
        try {
            WebSocketSession session = sessionRegistry.getLocalSession(userId);
            if (session != null && session.isOpen()) {
                session.sendMessage(new TextMessage(json));
                log.debug("WebSocket原始推送: userId={}", userId);
            } else {
                sessionRegistry.bufferOfflineMessage(userId, json);
                log.debug("WebSocket原始离线缓冲: userId={}", userId);
            }
        } catch (Exception e) {
            log.error("WebSocket原始推送失败: userId={}, err={}", userId, e.getMessage());
        }
    }

    /**
     * BUG-P2-11修复: 仅缓冲离线消息到Redis，不检查registry中的session
     * <p>
     * 用于Handler已有独立sessionMap的场景（如ChatWebSocketHandler/RemindWebSocketHandler），
     * 避免Handler自己的sessionMap判断离线后，pushRawToUser又在registry中找到其他类型
     * 的session（如提醒session收到聊天消息）导致跨端串投。
     *
     * @param userId 目标用户ID
     * @param json   原始JSON消息
     */
    public void bufferOffline(String userId, String json) {
        try {
            sessionRegistry.bufferOfflineMessage(userId, json);
            log.debug("WebSocket离线缓冲(直接): userId={}", userId);
        } catch (Exception e) {
            log.error("WebSocket离线缓冲失败: userId={}, err={}", userId, e.getMessage());
        }
    }

    /**
     * 检查用户是否在线
     */
    public boolean isUserOnline(String userId) {
        return sessionRegistry.isUserOnline(userId);
    }

    /**
     * 获取在线用户数
     */
    public long getOnlineUserCount() {
        return sessionRegistry.getOnlineUserCount();
    }

    /**
     * 获取用户未读消息数
     */
    public long getUnreadCount(String userId) {
        return sessionRegistry.getUnreadCount(userId);
    }

    /**
     * 获取并推送用户的离线消息
     * 用户重新连接时调用
     */
    public int deliverOfflineMessages(String userId) {
        List<String> messages = sessionRegistry.drainOfflineMessages(userId);
        if (messages.isEmpty()) {
            return 0;
        }

        WebSocketSession session = sessionRegistry.getLocalSession(userId);
        if (session == null || !session.isOpen()) {
            // 用户不在线，重新缓冲
            for (String msg : messages) {
                sessionRegistry.bufferOfflineMessage(userId, msg);
            }
            return 0;
        }

        int delivered = deliverMessages(userId, messages, session);
        log.info("离线消息投递完成(registry): userId={}, count={}", userId, delivered);
        return delivered;
    }

    /**
     * BUG-P2-11修复: 使用指定session投递离线消息
     * <p>
     * 用于Handler已有独立sessionMap的场景（如ChatWebSocketHandler/RemindWebSocketHandler），
     * 直接传入Handler自己的session进行投递，避免registry中找不到session导致死循环。
     *
     * @param userId  用户ID
     * @param session Handler自己的WebSocketSession
     * @return 成功投递的消息数
     */
    public int deliverOfflineMessages(String userId, WebSocketSession session) {
        if (session == null || !session.isOpen()) {
            return 0;
        }
        List<String> messages = sessionRegistry.drainOfflineMessages(userId);
        if (messages.isEmpty()) {
            return 0;
        }
        int delivered = deliverMessages(userId, messages, session);
        log.info("离线消息投递完成(handler-session): userId={}, count={}", userId, delivered);
        return delivered;
    }

    /**
     * 内部方法: 通过指定session投递消息列表
     */
    private int deliverMessages(String userId, List<String> messages, WebSocketSession session) {
        int delivered = 0;
        for (String msg : messages) {
            try {
                session.sendMessage(new TextMessage(msg));
                delivered++;
            } catch (Exception e) {
                log.warn("离线消息投递失败: userId={}, err={}", userId, e.getMessage());
                // 重新缓冲失败的消息
                sessionRegistry.bufferOfflineMessage(userId, msg);
            }
        }

        // 推送未读计数清零通知
        if (delivered > 0) {
            try {
                WebSocketMessage countMsg = WebSocketMessage.unreadCount(0);
                session.sendMessage(new TextMessage(objectMapper.writeValueAsString(countMsg)));
            } catch (Exception e) {
                log.debug("推送未读计数清零通知失败: {}", e.getMessage());
            }
        }
        return delivered;
    }
}
