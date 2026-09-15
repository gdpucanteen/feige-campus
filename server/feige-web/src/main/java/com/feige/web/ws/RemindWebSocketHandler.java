package com.feige.web.ws;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import com.feige.service.domain.operation.service.RemindService;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 *
 * Bug #189修复: Session Map支持多设备同时在线
 * - userId → Set<WebSocketSession> 一对多映射
 * - 不再关闭旧连接，而是保留所有设备连接
 * - 推送消息时遍历用户所有session发送
 *
 * Bug #188/BUG-338修复: WebSocket认证
 * - userId 从 session.getAttributes() 获取（由 JwtHandshakeInterceptor 注入）
 * - 不再从URL参数获取userId
 * - 未认证连接被拒绝
 *
 * ┌─ 防复发措施 (RC-1/RC-3) ──────────────────────────────────────┐
 * │ RC-1 外部输入未校验:                                           │
 * │   - type==null 时不匹配任何分支但也不报错 → 使用 WsInputValidator│
 * │   - remindId==null 时 Redis Set.add 抛异常 → 前置 null 检查    │
 * │                                                               │
 * │ RC-3 并发状态不一致:                                           │
 * │   - Map<String, Set<Session>> 多设备支持，不再覆盖旧连接       │
 * │   - handleTransportError 必须清理失效 Session 防内存泄漏      │
 * │   - sendRemind 遍历时先收集 toRemove → 批量删除               │
 * │   - @Scheduled 定时清理过期连接 (需 @EnableScheduling)        │
 * └───────────────────────────────────────────────────────────────┘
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
    // R10-BUG-5修复: 连接建立/关闭时注册/注销到会话注册中心，恢复事件实时推送链路
    private final WebSocketSessionRegistry sessionRegistry;
    private final RemindService remindService;

    /**
     * Bug #189修复: userId → Set<WebSocketSession> 一对多映射
     * 支持同一用户多设备同时在线，互不覆盖
     */
    private final Map<String, Set<WebSocketSession>> userSessions = new ConcurrentHashMap<>();

    /** Bug #192: Session空闲超时时间 5分钟 */
    private static final long SESSION_TIMEOUT_MS = 5 * 60 * 1000;

    // R10-BUG-6修复: 并发发送保护参数 — 发送超时5s、缓冲上限256KB(超限关闭不可靠连接)
    private static final int SEND_TIME_LIMIT_MS = 5000;
    private static final int SEND_BUFFER_SIZE_LIMIT = 256 * 1024;

    /** R10-BUG-10修复: remind:read:{userId} 已读集合滚动 TTL，防止无界增长 */
    private static final Duration REMIND_READ_TTL = Duration.ofDays(30);

    /**
     * R10-BUG-6修复: 用 ConcurrentWebSocketSessionDecorator 包装后入表 —
     * 心跳/清理线程、其他推送线程与业务线程并发写同一 session 会抛 IllegalStateException
     */
    private static WebSocketSession concurrentSafe(WebSocketSession session) {
        return new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_SIZE_LIMIT);
    }

    /** 按 sessionId 从注册表中取出并发安全的 session（找不到时回退裸 session） */
    private WebSocketSession findManagedSession(String userId, String sessionId) {
        Set<WebSocketSession> sessions = userSessions.get(userId);
        if (sessions != null) {
            for (WebSocketSession s : sessions) {
                if (java.util.Objects.equals(s.getId(), sessionId)) {
                    return s;
                }
            }
        }
        return null;
    }

    /**
     * V2复审修复(V2-4): 注册 session 到 userSessions。
     * computeIfAbsent 在 key 已存在时复用同一 Set 实例，而各清理路径的"isEmpty 判断 + 两参 remove"
     * 只比对引用 — 存在"T1 清空 Set → T2 复用同一 Set 加入新连接 → T1 误删映射"的竞态。
     * 对 Set 实例加监视器锁并在锁内校验映射关系闭合；映射已被并发移除时重试换新 Set。
     */
    private void registerSession(String userId, WebSocketSession managedSession) {
        while (true) {
            Set<WebSocketSession> sessions =
                    userSessions.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet());
            synchronized (sessions) {
                if (userSessions.get(userId) != sessions) {
                    continue;
                }
                sessions.add(managedSession);
                return;
            }
        }
    }

    /** V2复审修复(V2-4): 按 sessionId 注销 — 锁内移除，空集时条件移除映射（引用+锁双保险） */
    private void unregisterSession(String userId, String sessionId) {
        Set<WebSocketSession> sessions = userSessions.get(userId);
        if (sessions != null) {
            removeSessionsAndCleanup(userId, sessions, List.of(sessionId));
        }
    }

    /**
     * V2复审修复(V2-4): 锁内批量移除失效 session 并在空集时条件移除映射。
     * 映射已被并发 register 重试逻辑替换时跳过（旧集必然已空，新集由 register 维护）。
     */
    private void removeSessionsAndCleanup(String userId, Set<WebSocketSession> sessions,
                                          java.util.Collection<String> sessionIds) {
        synchronized (sessions) {
            if (userSessions.get(userId) != sessions) {
                return;
            }
            sessions.removeIf(s -> sessionIds.contains(s.getId()));
            if (sessions.isEmpty()) {
                userSessions.remove(userId, sessions);
            }
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId == null) {
            try { session.close(CloseStatus.NOT_ACCEPTABLE); } catch (IOException ignored) {}
            return;
        }
        // Bug #189修复: 不再关闭旧连接，而是添加到Set中支持多设备同时在线
        WebSocketSession managedSession = concurrentSafe(session);
        // V2复审修复(V2-4): 经锁保护的注册，防 Set 复用竞态
        registerSession(userId, managedSession);
        // Bug #192修复: 记录初始活跃时间
        session.getAttributes().put("lastActiveTime", System.currentTimeMillis());
        log.info("提醒WebSocket连接: userId={}, sessionId={}, deviceCount={}",
                userId, session.getId(), userSessions.get(userId).size());

        // R10-BUG-5修复: 注册到会话注册中心，使事件实时推送(getLocalSession)可用
        try {
            sessionRegistry.register(userId, managedSession);
        } catch (Exception e) {
            log.warn("提醒WebSocket注册中心注册失败(不影响连接): userId={}, err={}", userId, e.getMessage());
        }

        // BUG-P2-11: 用户重连时投递离线消息补偿
        try {
            int delivered = webSocketPushService.deliverOfflineMessages(userId, managedSession);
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

        // Bug #192修复: 更新最后活跃时间
        session.getAttributes().put("lastActiveTime", System.currentTimeMillis());

        // R10-BUG-6修复: 回包统一走注册表中的并发安全包装 session
        WebSocketSession self = findManagedSession(userId, session.getId());
        if (self == null) {
            self = session;
        }

        try {
            // 使用 TypeReference 实现类型安全的反序列化，消除 unchecked 警告
            Map<String, Object> msg = objectMapper.readValue(message.getPayload(),
                    new TypeReference<Map<String, Object>>() {});
            // 防复发(RC-1): 使用 WsInputValidator 统一校验 type 字段，防止 null/空导致逻辑遗漏
            String type;
            try {
                type = WsInputValidator.requireType(msg);
            } catch (WsInputValidator.WsValidationException e) {
                log.warn("提醒WebSocket消息校验失败: userId={}, err={}", userId, e.getMessage());
                self.sendMessage(new TextMessage(
                    objectMapper.writeValueAsString(Map.of("type", "error", "message", e.getMessage()))));
                return;
            }

            if ("markRead".equals(type)) {
                // 标记提醒已读
                String remindId = (String) msg.get("remindId");
                // 修复: remindId 为 null 时 Redis Set 会抛异常
                if (remindId == null || remindId.isEmpty()) {
                    log.warn("提醒已读标记失败: remindId为空, userId={}", userId);
                    return;
                }
                // REST and WebSocket must share the database state transition.
                // Redis remains an accelerator for the live connection path only.
                remindService.markAsRead(remindId, userId);
                String readKey = "feige:remind:read:" + userId;
                redisTemplate.opsForSet().add(readKey, remindId);
                // R10-BUG-10修复: 已读集合滚动 TTL — 原先每用户永久累积 remindId，内存无界增长
                redisTemplate.expire(readKey, REMIND_READ_TTL);
                log.info("提醒已读标记: userId={}, remindId={}", userId, remindId);
            } else if ("ping".equals(type)) {
                self.sendMessage(new TextMessage("{\"type\":\"pong\"}"));
            }
        } catch (Exception e) {
            log.warn("提醒WebSocket消息处理异常: userId={}, err={}", userId, e.getMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId != null) {
            // V2复审修复(V2-4): 锁内按 sessionId 移除 + 空集条件移除映射（原两参 remove 存在 Set 复用竞态）
            unregisterSession(userId, session.getId());
            log.info("提醒WebSocket断开: userId={}, status={}, remaining={}",
                    userId, status, userSessions.get(userId) != null ? userSessions.get(userId).size() : 0);
            // R10-BUG-5修复: 从注册中心注销（最后一条连接关闭时清理 Redis 在线标记）
            try {
                sessionRegistry.unregister(userId, session);
            } catch (Exception e) {
                log.warn("提醒WebSocket注册中心注销失败: userId={}, err={}", userId, e.getMessage());
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        String userId = (String) session.getAttributes().get("userId");
        // Bug #213修复: 使用SLF4J日志而非printStackTrace
        log.error("提醒WebSocket传输错误: userId={}, sessionId={}, err={}",
                userId, session.getId(), exception.getMessage(), exception);
        // 传输错误后关闭并清理session
        try {
            session.close(CloseStatus.SERVER_ERROR);
        } catch (IOException ignored) {
            // 忽略关闭异常
        }
        // 从userSessions中清理失效session，防止内存泄漏
        // V2复审修复(V2-4): 锁内按 sessionId 清理 + 空集条件移除映射（原两参 remove 存在 Set 复用竞态）
        if (userId != null) {
            unregisterSession(userId, session.getId());
            try {
                sessionRegistry.unregister(userId, session);
            } catch (Exception e) {
                log.debug("提醒WebSocket注册中心注销失败: userId={}, err={}", userId, e.getMessage());
            }
        }
    }

    /**
     * 向指定用户推送提醒（支持多设备同时接收）
     * Bug #189修复: 遍历用户所有设备session发送消息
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

        Set<WebSocketSession> sessions = userSessions.get(userId);
        boolean anySent = false;
        if (sessions != null && !sessions.isEmpty()) {
            // Bug #189修复: 遍历所有设备session推送
            // 先收集要移除的失效session
            List<WebSocketSession> toRemove = new ArrayList<>();
            for (WebSocketSession session : sessions) {
                if (session.isOpen()) {
                    try {
                        session.sendMessage(new TextMessage(json));
                        anySent = true;
                    } catch (Exception e) {
                        log.error("推送提醒失败: userId={}, sessionId={}, err={}",
                                userId, session.getId(), e.getMessage());
                        toRemove.add(session);
                    }
                } else {
                    toRemove.add(session);
                }
            }
            // 清理失效session
            // V2复审修复(V2-4): 锁内批量移除 + 空集条件移除映射（原两参 remove 存在 Set 复用竞态）
            removeSessionsAndCleanup(userId, sessions, toRemove.stream().map(WebSocketSession::getId).toList());
        }

        if (!anySent) {
            // BUG-P2-11: 用户离线（所有设备都不在线），消息缓冲到Redis队列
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
     * 检查用户是否在线（任一设备在线即在线）
     */
    public boolean isUserOnline(String userId) {
        Set<WebSocketSession> sessions = userSessions.get(userId);
        if (sessions == null || sessions.isEmpty()) {
            return false;
        }
        // 只要有任一session仍然open，即视为在线
        for (WebSocketSession session : sessions) {
            if (session.isOpen()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Bug #192修复: 定时清理过期WebSocket连接，防止内存泄漏
     * 每60秒执行一次，清理超过5分钟无活动的连接
     * R10-BUG-8修复: 两参条件 remove，防误删收集期间重连的新 Set
     */
    @Scheduled(fixedRate = 60000)
    public void cleanupExpiredSessions() {
        long now = System.currentTimeMillis();

        for (Map.Entry<String, Set<WebSocketSession>> entry : userSessions.entrySet()) {
            String userId = entry.getKey();
            Set<WebSocketSession> sessions = entry.getValue();

            List<WebSocketSession> toRemove = new ArrayList<>();
            for (WebSocketSession session : sessions) {
                if (!session.isOpen()) {
                    toRemove.add(session);
                    continue;
                }
                // 检查最后活跃时间（通过session attributes）
                Object lastActiveObj = session.getAttributes().get("lastActiveTime");
                long lastActive = lastActiveObj instanceof Long ? (Long) lastActiveObj : 0;
                if (lastActive == 0) {
                    // 没有记录活跃时间的，使用连接创建时间
                    lastActive = now;
                    session.getAttributes().put("lastActiveTime", now);
                }
                if (now - lastActive > SESSION_TIMEOUT_MS) {
                    try {
                        session.close(CloseStatus.NORMAL);
                    } catch (Exception e) {
                        log.warn("清理过期提醒WebSocket连接失败: userId={}, err={}", userId, e.getMessage());
                    }
                    toRemove.add(session);
                    log.info("清理过期提醒WebSocket连接: userId={}, sessionId={}", userId, session.getId());
                }
            }

            // V2复审修复(V2-4): 锁内批量移除过期连接 + 空集条件移除映射
            removeSessionsAndCleanup(userId, sessions, toRemove.stream().map(WebSocketSession::getId).toList());
        }
    }
}
