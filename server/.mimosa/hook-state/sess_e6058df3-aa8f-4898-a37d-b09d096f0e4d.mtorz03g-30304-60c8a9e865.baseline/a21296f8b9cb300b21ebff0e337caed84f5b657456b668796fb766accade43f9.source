package com.feige.web.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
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

    /** INFRA-022修复: 实例ID缓存 (IP + PID, 避免多实例碰撞) */
    private static final String INSTANCE_ID = initInstanceId();

    /**
     * INFRA-022修复: 使用 InetAddress.getLocalHost().getHostAddress() + PID 生成实例ID
     * 避免不同机器上 JVM 进程名碰撞 (如 "1@localhost" 在不同机器上会重复)
     */
    private static String initInstanceId() {
        String ip;
        try {
            ip = InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException e) {
            ip = "unknown";
        }
        String pid = java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split("@")[0];
        return ip + ":" + pid;
    }

    /** INFRA-048修复: Lua脚本 — LPUSH + LTRIM 原子操作, 避免离线消息丢失 */
    private static final String BUFFER_OFFLINE_LUA =
            "redis.call('LPUSH', KEYS[1], ARGV[1]) " +
            "local len = redis.call('LLEN', KEYS[1]) " +
            "if len > tonumber(ARGV[2]) then " +
            "  redis.call('LTRIM', KEYS[1], 0, tonumber(ARGV[2]) - 1) " +
            "end " +
            "redis.call('EXPIRE', KEYS[1], tonumber(ARGV[3])) " +
            "redis.call('INCR', KEYS[2]) " +
            "return len";

    private final DefaultRedisScript<Long> bufferOfflineScript = new DefaultRedisScript<>(BUFFER_OFFLINE_LUA, Long.class);

    /**
     * 注册用户连接
     */
    public void register(String userId, WebSocketSession session) {
        // SEC-REG-02修复: 检查是否已有旧 Session，如果有则先关闭旧连接
        WebSocketSession oldSession = localSessions.get(userId);
        if (oldSession != null && oldSession.isOpen() && !oldSession.getId().equals(session.getId())) {
            log.info("WebSocket用户快速重连，关闭旧连接: userId={}, oldSessionId={}, newSessionId={}",
                    userId, oldSession.getId(), session.getId());
            try {
                oldSession.close(CloseStatus.NORMAL);
            } catch (Exception e) {
                log.debug("关闭旧WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
            }
        }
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
     * INFRA-048修复: 缓冲离线消息到 Redis List — 使用Lua脚本原子操作
     * LPUSH + LTRIM + EXPIRE + INCR 原子执行, 避免非原子操作导致消息丢失
     */
    public void bufferOfflineMessage(String userId, String messageJson) {
        String key = OFFLINE_MESSAGE_QUEUE + userId;
        String unreadKey = UNREAD_COUNT_KEY + userId;
        try {
            redisTemplate.execute(
                    bufferOfflineScript,
                    List.of(key, unreadKey),
                    messageJson,
                    String.valueOf(MAX_OFFLINE_MESSAGES),
                    String.valueOf(OFFLINE_MESSAGE_TTL.getSeconds())
            );
        } catch (Exception e) {
            // 降级: Lua脚本失败时回退到分步操作
            log.warn("Lua脚本执行失败, 降级为分步操作: userId={}, err={}", userId, e.getMessage());
            redisTemplate.opsForList().leftPush(key, messageJson);
            Long size = redisTemplate.opsForList().size(key);
            if (size != null && size > MAX_OFFLINE_MESSAGES) {
                redisTemplate.opsForList().trim(key, 0, MAX_OFFLINE_MESSAGES - 1);
            }
            redisTemplate.expire(key, OFFLINE_MESSAGE_TTL);
            redisTemplate.opsForValue().increment(unreadKey);
        }
    }

    /**
     * 获取并清除离线消息
     * SEC-REG-01修复: 使用 Lua 脚本将 range + delete 合并为原子操作，防止 range 成功但 delete 失败导致重复投递
     */
    public java.util.List<String> drainOfflineMessages(String userId) {
        String key = OFFLINE_MESSAGE_QUEUE + userId;
        String unreadKey = UNREAD_COUNT_KEY + userId;
        // 使用 Lua 脚本原子性地获取所有消息并删除 key
        try {
            String script =
                "local msgs = redis.call('LRANGE', KEYS[1], 0, -1) " +
                "if #msgs > 0 then " +
                "  redis.call('DEL', KEYS[1]) " +
                "  redis.call('DEL', KEYS[2]) " +
                "end " +
                "return msgs";
            List<String> messages = redisTemplate.execute(
                new org.springframework.data.redis.core.script.DefaultRedisScript<>(script, java.util.List.class),
                java.util.List.of(key, unreadKey)
            );
            return messages != null ? messages : java.util.List.of();
        } catch (Exception e) {
            // 降级: Lua 脚本失败时回退到分步操作
            log.warn("drainOfflineMessages Lua 脚本失败, 降级为分步操作: userId={}, err={}", userId, e.getMessage());
            java.util.List<String> messages = redisTemplate.opsForList().range(key, 0, -1);
            if (messages != null && !messages.isEmpty()) {
                redisTemplate.delete(key);
                redisTemplate.delete(unreadKey);
            }
            return messages != null ? messages : java.util.List.of();
        }
    }

    /**
     * 获取未读消息数
     */
    public long getUnreadCount(String userId) {
        String count = redisTemplate.opsForValue().get(UNREAD_COUNT_KEY + userId);
        return count != null ? Long.parseLong(count) : 0;
    }

    /**
     * 获取当前实例 ID — INFRA-022修复: 使用 IP + PID, 避免实例碰撞
     */
    private String getInstanceId() {
        return INSTANCE_ID;
    }
}
