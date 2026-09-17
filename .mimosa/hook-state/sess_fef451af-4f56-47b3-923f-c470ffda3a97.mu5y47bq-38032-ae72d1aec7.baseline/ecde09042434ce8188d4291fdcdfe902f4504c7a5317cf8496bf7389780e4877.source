package com.feige.web.ws;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P2-13: 标准化 WebSocket 消息格式
 * <p>
 * 所有通过 WebSocket 推送的消息都使用此格式，确保前端可以统一处理
 * </p>
 */
public class WebSocketMessage implements Serializable {

    private String type;
    private String title;
    private Object data;
    private String timestamp;

    public WebSocketMessage() {
        this.timestamp = LocalDateTime.now().toString();
    }

    public WebSocketMessage(String type, Object data) {
        this.type = type;
        this.data = data;
        this.timestamp = LocalDateTime.now().toString();
    }

    public WebSocketMessage(String type, String title, Object data) {
        this.type = type;
        this.title = title;
        this.data = data;
        this.timestamp = LocalDateTime.now().toString();
    }

    // === 消息类型常量 ===

    /** 聊天消息 */
    public static final String TYPE_CHAT = "chat";

    /** 提醒通知 */
    public static final String TYPE_REMIND = "remind";

    /** 点赞通知 */
    public static final String TYPE_LIKE = "like";

    /** 评论通知 */
    public static final String TYPE_COMMENT = "comment";

    /** 关注通知 */
    public static final String TYPE_FOLLOW = "follow";

    /** 系统通知 */
    public static final String TYPE_SYSTEM = "system";

    /** 跑腿订单通知 */
    public static final String TYPE_ERRAND = "errand";

    /** 支付通知 */
    public static final String TYPE_PAYMENT = "payment";

    /** 正在输入 */
    public static final String TYPE_TYPING = "typing";

    /** 消息已读 */
    public static final String TYPE_READ = "read";

    /** 心跳响应 */
    public static final String TYPE_PONG = "pong";

    /** 离线消息 */
    public static final String TYPE_OFFLINE = "offline";

    /** 未读计数 */
    public static final String TYPE_UNREAD_COUNT = "unread_count";

    // === 工厂方法 ===

    public static WebSocketMessage chat(String senderId, String content, String messageId) {
        return new WebSocketMessage(TYPE_CHAT, java.util.Map.of(
                "senderId", senderId,
                "content", content,
                "messageId", messageId
        ));
    }

    public static WebSocketMessage remind(String title, Object data) {
        return new WebSocketMessage(TYPE_REMIND, title, data);
    }

    public static WebSocketMessage like(String targetUserId, String contentId, String contentTitle) {
        return new WebSocketMessage(TYPE_LIKE, java.util.Map.of(
                "userId", targetUserId,
                "contentId", contentId,
                "contentTitle", contentTitle
        ));
    }

    public static WebSocketMessage comment(String contentId, String commentContent, String commenterId) {
        return new WebSocketMessage(TYPE_COMMENT, java.util.Map.of(
                "contentId", contentId,
                "commentContent", commentContent,
                "commenterId", commenterId
        ));
    }

    public static WebSocketMessage follow(String followerId, String followerName) {
        return new WebSocketMessage(TYPE_FOLLOW, java.util.Map.of(
                "followerId", followerId,
                "followerName", followerName
        ));
    }

    public static WebSocketMessage system(String title, Object data) {
        return new WebSocketMessage(TYPE_SYSTEM, title, data);
    }

    public static WebSocketMessage typing(String userId) {
        return new WebSocketMessage(TYPE_TYPING, java.util.Map.of("userId", userId));
    }

    public static WebSocketMessage pong() {
        return new WebSocketMessage(TYPE_PONG, null);
    }

    public static WebSocketMessage unreadCount(long count) {
        return new WebSocketMessage(TYPE_UNREAD_COUNT, java.util.Map.of("count", count));
    }

    /**
     * 通用工厂方法 — 构造自定义类型消息
     */
    public static WebSocketMessage of(String type, Object data) {
        return new WebSocketMessage(type, data);
    }

    /**
     * 通用工厂方法 — 构造自定义类型消息（含标题）
     */
    public static WebSocketMessage of(String type, String title, Object data) {
        return new WebSocketMessage(type, title, data);
    }

    // === Getters ===

    public String getType() { return type; }
    public String getTitle() { return title; }
    public Object getData() { return data; }
    public String getTimestamp() { return timestamp; }

    public void setType(String type) { this.type = type; }
    public void setTitle(String title) { this.title = title; }
    public void setData(Object data) { this.data = data; }
    public void setTimestamp(String timestamp) { this.timestamp = timestamp; }
}
