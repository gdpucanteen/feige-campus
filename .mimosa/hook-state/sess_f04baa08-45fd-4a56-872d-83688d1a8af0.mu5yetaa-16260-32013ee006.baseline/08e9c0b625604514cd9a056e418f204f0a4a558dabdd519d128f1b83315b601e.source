package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * W2: 通知事件发布服务 — 统一管理通知的创建和推送
 *
 * 设计:
 * 1. 通知创建时同步写入 DB + 异步推送 WebSocket
 * 2. 使用 Redis 发布/订阅实现多实例间通知广播
 * 3. 支持多种通知类型（点赞、评论、关注、系统通知等）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationEventService {

    private final WebSocketPushService webSocketPushService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    private static final String CHANNEL_NAME = "feige:notifications";

    /**
     * 发布通知事件
     * @param receiverId 接收者ID
     * @param type 通知类型 (1=点赞 2=评论 3=关注 4=系统 5=收藏)
     * @param senderId 发送者ID
     * @param senderName 发送者昵称
     * @param content 通知内容摘要
     * @param relateId 关联ID（帖子ID/评论ID等）
     */
    public void publishNotification(
            String receiverId, int type,
            String senderId, String senderName,
            String content, String relateId
    ) {
        try {
            // 构建通知消息
            Map<String, Object> notification = Map.of(
                    "type", type,
                    "senderId", senderId != null ? senderId : "",
                    "senderName", senderName != null ? senderName : "",
                    "content", content != null ? content : "",
                    "relateId", relateId != null ? relateId : "",
                    "timestamp", LocalDateTime.now().toString()
            );

            // 1. 通过 WebSocket 实时推送（如果用户在线）
            WebSocketMessage wsMsg = WebSocketMessage.of("notification", notification);
            webSocketPushService.pushToUser(receiverId, wsMsg);

            // 2. 发布到 Redis 频道（其他实例可订阅并推送到本地连接）
            String json = objectMapper.writeValueAsString(Map.of(
                    "receiverId", receiverId,
                    "notification", notification
            ));
            redisTemplate.convertAndSend(CHANNEL_NAME, json);

            log.debug("通知事件已发布: receiver={}, type={}, sender={}", receiverId, type, senderId);
        } catch (Exception e) {
            log.error("发布通知事件失败: {}", e.getMessage());
        }
    }

    /**
     * 批量发布通知（系统通知场景）
     */
    public void publishBatchNotification(
            java.util.List<String> receiverIds, int type,
            String senderId, String senderName,
            String content, String relateId
    ) {
        for (String receiverId : receiverIds) {
            publishNotification(receiverId, type, senderId, senderName, content, relateId);
        }
    }
}
