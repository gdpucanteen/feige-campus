package com.feige.web.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;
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

    /**
     * R10-BUG-5修复: 本地注册表改为 userId → Set<WebSocketSession> —
     * 同一用户会同时持有 /ws/chat 与 /ws/remind 两类连接，且提醒端点支持多设备。
     * register/unregister 现由 ChatWebSocketHandler / RemindWebSocketHandler 在
     * 连接建立/关闭时调用，事件推送(WebSocketEventListener/WebSocketPushService)由此恢复。
     */
    private final Map<String, Set<WebSocketSession>> localSessions = new ConcurrentHashMap<>();

    /** Redis Key: 在线用户集合 */
    private static final String ONLINE_USERS_KEY = "feige:ws:online_users";

    /** Redis Key: 用户 → 实例ID 映射 */
    private static final String USER_INSTANCE_KEY = "feige:ws:user_instance:";

    /** R10-BUG-10修复: user_instance 键滚动 TTL，防流失用户键永久驻留 */
    private static final Duration USER_INSTANCE_TTL = Duration.ofDays(7);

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

    /** INFRA-048修复: Lua脚本 — LPUSH + LTRIM + EXPIRE + INCR 原子操作, 避免离线消息丢失 */
    private static final String BUFFER_OFFLINE_LUA =
            "redis.call('LPUSH', KEYS[1], ARGV[1]) " +
            "local len = redis.call('LLEN', KEYS[1]) " +
            "if len > tonumber(ARGV[2]) then " +
            "  redis.call('LTRIM', KEYS[1], 0, tonumber(ARGV[2]) - 1) " +
            "end " +
            "redis.call('EXPIRE', KEYS[1], tonumber(ARGV[3])) " +
            "redis.call('INCR', KEYS[2]) " +
            // R10-BUG-10修复: unread_count 键滚动 TTL(与离线队列一致 7 天)，防流失用户计数键永久驻留
            "redis.call('EXPIRE', KEYS[2], tonumber(ARGV[3])) " +
            "return len";

    private final DefaultRedisScript<Long> bufferOfflineScript = new DefaultRedisScript<>(BUFFER_OFFLINE_LUA, Long.class);

    /**
     * 注册用户连接
     * R10-BUG-5修复: 由两个 WS Handler 在 afterConnectionEstablished 调用。
     * 同一用户可同时持有 chat/remind 多条连接（不再互相关闭——
     * Chat Handler 有自己的旧连接关闭逻辑，Remind 支持多设备）。
     * <p>
     * V2复审修复(V2-4): computeIfAbsent 在 key 已存在时会复用同一 Set 实例，而 unregister
     * 的"isEmpty 判断 + 两参 remove"只比对引用 — 存在竞态：T1 unregister 清空 Set →
     * T2 register 复用同一 Set 加入新连接 → T1 两参 remove 因引用相同而误删映射与在线标记。
     * 现对 Set 实例加监视器锁串行化 register/unregister 的临界区，并在锁内校验
     * "取到的 Set 仍是当前映射值"；若映射已被并发 unregister 移除则重试换新 Set。
     */
    public void register(String userId, WebSocketSession session) {
        while (true) {
            Set<WebSocketSession> sessions =
                    localSessions.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet());
            synchronized (sessions) {
                if (localSessions.get(userId) != sessions) {
                    // 取到的 Set 已脱离映射（并发 unregister 刚移除）— 重试由 computeIfAbsent 换新 Set
                    continue;
                }
                // 防 RPC 重复注册: 按 sessionId 去重
                sessions.removeIf(s -> java.util.Objects.equals(s.getId(), session.getId()));
                sessions.add(session);
            }
            redisTemplate.opsForSet().add(ONLINE_USERS_KEY, userId);
            redisTemplate.opsForValue().set(USER_INSTANCE_KEY + userId, getInstanceId(), USER_INSTANCE_TTL);
            log.debug("WebSocket用户注册: userId={}, sessionId={}, localSessions={}",
                    userId, session.getId(), sessions.size());
            break;
        }
    }

    /**
     * 注销用户连接
     * R10-BUG-5修复: 仅当该用户在本实例的最后一条连接关闭时才清理本地条目与 Redis 在线标记，
     * 防止另一端点(chat/remind)仍在线时被误判离线。
     * <p>
     * V2复审修复(V2-4): 与 register 共享同一 Set 监视器锁，锁内校验映射关系后再移除 —
     * 消除"清空 Set 后、条件 remove 前，register 复用同一 Set 加入新连接被连带误删"的窗口。
     */
    public void unregister(String userId, WebSocketSession session) {
        Set<WebSocketSession> sessions = localSessions.get(userId);
        if (sessions == null) {
            return;
        }
        synchronized (sessions) {
            if (localSessions.get(userId) != sessions) {
                // 映射已被并发 register 重试逻辑替换 — 本条旧连接的 Set 无需（也无法）在此清理
                return;
            }
            sessions.removeIf(s -> java.util.Objects.equals(s.getId(), session.getId()));
            if (sessions.isEmpty()) {
                localSessions.remove(userId, sessions);
                redisTemplate.opsForSet().remove(ONLINE_USERS_KEY, userId);
                redisTemplate.delete(USER_INSTANCE_KEY + userId);
                log.debug("WebSocket用户注销: userId={}", userId);
            }
        }
    }

    /**
     * 获取本地 Session
     */
    public WebSocketSession getLocalSession(String userId) {
        Set<WebSocketSession> sessions = localSessions.get(userId);
        if (sessions != null) {
            for (WebSocketSession session : sessions) {
                if (session.isOpen()) {
                    return session;
                }
            }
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
            // R10-BUG-10修复: 降级分支同样补 unread_count 滚动 TTL
            redisTemplate.expire(unreadKey, OFFLINE_MESSAGE_TTL);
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
