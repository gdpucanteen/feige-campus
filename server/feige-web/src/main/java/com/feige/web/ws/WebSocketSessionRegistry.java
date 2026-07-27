package com.feige.web.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.time.Duration;

/**
 * P2-13: WebSocket 会话注册中心 — Redis + 本地双层管理
 * <p>
 * 设计:
 * 1. 本地 ConcurrentHashMap 维护当前实例的 Session
 * 2. Redis Set 维护全局在线用户列表（支持多实例）
 * 3. Redis Pub/Sub 跨实例推送消息
 * 4. 用户连接时注册到 Redis，断开时注销
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSocketSessionRegistry {

    private final StringRedisTemplate redisTemplate;

    /** 本地: userId → WebSocketSession（当前实例的连接） */
    private final Map<String, WebSocketSession> localSessions = new ConcurrentHashMap<>();

    /** Redis Key: 在线用户集合 */
    private static final String ONLINE_USERS_KEY = "feige:ws:online_users";

    /** Redis Key: 用户 → 实例ID 映射 */
    private static final String USER_INSTANCE_KEY = "feige:ws:user_instance:";

    /** Redis Key: 离线消息缓冲队列 */
    private static final String OFFLINE_MESSAGE_QUEUE = "feige:ws:offline_messages:";

    /** Redis Key 前缀: 用户未读消息数 */
    private static final String UNREAD_COUNT_KEY = "feige:ws:unread_count:";

    /** 离线消息最大缓冲数 */
    private static final int MAX_OFFLINE_MESSAGES = 100;

    /** 离线消息过期时间 */
    private static final Duration OFFLINE_MESSAGE_TTL = Duration.ofDays(7);

    /**
     * 注册用户连接
     */
    public void register(String userId, WebSocketSession session) {
        localSessions.put(userId, session);
        redisTemplate.opsForSet().add(ONLINE_USERS_KEY, userId);
        redisTemplate.opsForValue().set(USER_INSTANCE_KEY + userId, getInstanceId());
        log.debug("WebSocket用户注册: userId={}, sessionId={}", userId, session.getId());
    }

    /**
     * 注销用户连接
     */
    public void unregister(String userId, WebSocketSession session) {
        WebSocketSession current = localSessions.get(userId);
        if (current != null && current.getId().equals(session.getId())) {
            localSessions.remove(userId);
            redisTemplate.opsForSet().remove(ONLINE_USERS_KEY, userId);
            redisTemplate.delete(USER_INSTANCE_KEY + userId);
            log.debug("WebSocket用户注销: userId={}", userId);
        }
    }

    /**
     * 获取本地 Session
     */
    public WebSocketSession getLocalSession(String userId) {
        WebSocketSession session = localSessions.get(userId);
        if (session != null && session.isOpen()) {
            return session;
        }
        return null;
    }

    /**
     * 检查用户是否在线（全局，跨实例）
     */
    public boolean isUserOnline(String userId) {
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(ONLINE_USERS_KEY, userId));
    }

    /**
     * 获取当前在线用户数
     */
    public long getOnlineUserCount() {
        Long count = redisTemplate.opsForSet().size(ONLINE_USERS_KEY);
        return count != null ? count : 0;
    }

    /**
     * 缓冲离线消息到 Redis List
     */
    public void bufferOfflineMessage(String userId, String messageJson) {
        String key = OFFLINE_MESSAGE_QUEUE + userId;
        redisTemplate.opsForList().rightPush(key, messageJson);

        // 限制缓冲数量，防止无限增长
        Long size = redisTemplate.opsForList().size(key);
        if (size != null && size > MAX_OFFLINE_MESSAGES) {
            redisTemplate.opsForList().trim(key, size - MAX_OFFLINE_MESSAGES, -1);
        }

        // 设置过期时间
        redisTemplate.expire(key, OFFLINE_MESSAGE_TTL);

        // 递增未读计数
        redisTemplate.opsForValue().increment(UNREAD_COUNT_KEY + userId);
    }

    /**
     * 获取并清除离线消息
     */
    public java.util.List<String> drainOfflineMessages(String userId) {
        String key = OFFLINE_MESSAGE_QUEUE + userId;
        java.util.List<String> messages = redisTemplate.opsForList().range(key, 0, -1);
        if (messages != null && !messages.isEmpty()) {
            redisTemplate.delete(key);
            redisTemplate.delete(UNREAD_COUNT_KEY + userId);
        }
        return messages != null ? messages : java.util.List.of();
    }

    /**
     * 获取未读消息数
     */
    public long getUnreadCount(String userId) {
        String count = redisTemplate.opsForValue().get(UNREAD_COUNT_KEY + userId);
        return count != null ? Long.parseLong(count) : 0;
    }

    /**
     * 获取当前实例 ID（使用 JVM 进程名）
     */
    private String getInstanceId() {
        return java.lang.management.ManagementFactory.getRuntimeMXBean().getName();
    }
}
