package com.feige.web.ws;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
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

    /**
     * Bug #189修复: userId → Set<WebSocketSession> 一对多映射
     * 支持同一用户多设备同时在线，互不覆盖
     */
    private final Map<String, Set<WebSocketSession>> userSessions = new ConcurrentHashMap<>();

    /** Bug #192: Session空闲超时时间 5分钟 */
    private static final long SESSION_TIMEOUT_MS = 5 * 60 * 1000;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String userId = (String) session.getAttributes().get("userId");
        if (userId == null) {
            try { session.close(CloseStatus.NOT_ACCEPTABLE); } catch (IOException ignored) {}
            return;
        }
        // Bug #189修复: 不再关闭旧连接，而是添加到Set中支持多设备同时在线
        userSessions.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(session);
        // Bug #192修复: 记录初始活跃时间
        session.getAttributes().put("lastActiveTime", System.currentTimeMillis());
        log.info("提醒WebSocket连接: userId={}, sessionId={}, deviceCount={}",
                userId, session.getId(), userSessions.get(userId).size());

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

        // Bug #192修复: 更新最后活跃时间
        session.getAttributes().put("lastActiveTime", System.currentTimeMillis());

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
                session.sendMessage(new TextMessage(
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
            Set<WebSocketSession> sessions = userSessions.get(userId);
            if (sessions != null) {
                sessions.remove(session);
                // 如果该用户已无任何连接，清理Map条目
                if (sessions.isEmpty()) {
                    userSessions.remove(userId);
                }
            }
            log.info("提醒WebSocket断开: userId={}, status={}, remaining={}",
                    userId, status, sessions != null ? sessions.size() : 0);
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
        if (userId != null) {
            Set<WebSocketSession> sessions = userSessions.get(userId);
            if (sessions != null) {
                sessions.remove(session);
                if (sessions.isEmpty()) {
                    userSessions.remove(userId);
                }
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
            for (WebSocketSession s : toRemove) {
                sessions.remove(s);
            }
            // 如果所有session都已失效，清理Map条目
            if (sessions.isEmpty()) {
                userSessions.remove(userId);
            }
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
     */
    @Scheduled(fixedRate = 60000)
    public void cleanupExpiredSessions() {
        long now = System.currentTimeMillis();
        List<String> emptyUsers = new ArrayList<>();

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

            for (WebSocketSession s : toRemove) {
                sessions.remove(s);
            }

            if (sessions.isEmpty()) {
                emptyUsers.add(userId);
            }
        }

        // 清理空的用户条目
        for (String userId : emptyUsers) {
            userSessions.remove(userId);
        }
    }
}
