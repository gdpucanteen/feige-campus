package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import com.feige.service.domain.operation.service.RemindService;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * RemindWebSocketHandler：连接/消息/断开/传输错误/sendRemind 多设备分支/在线判断/过期清理
 */
class RemindWebSocketHandlerCoverageTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private WebSocketPushService webSocketPushService;
    // R10-BUG-5/6: handler 现在依赖会话注册中心
    @Mock private WebSocketSessionRegistry sessionRegistry;
    @Mock private RemindService remindService;
    @Mock private WebSocketSession session;
    @Mock private SetOperations<String, String> setOps;

    private RemindWebSocketHandler handler;

    private Map<String, Object> attrs(String userId, Long lastActive) {
        Map<String, Object> a = new HashMap<>();
        a.put("userId", userId);
        if (lastActive != null) {
            a.put("lastActiveTime", lastActive);
        }
        return a;
    }

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        handler = new RemindWebSocketHandler(redisTemplate, new ObjectMapper(), webSocketPushService, sessionRegistry, remindService);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(session.getAttributes()).thenReturn(attrs("u1", System.currentTimeMillis()));
    }

    @Test
    void afterConnectionEstablished_branches() throws Exception {
        // 无 userId → 拒绝
        WebSocketSession anon = mock(WebSocketSession.class);
        when(anon.getAttributes()).thenReturn(new HashMap<>());
        handler.afterConnectionEstablished(anon);
        verify(anon).close(CloseStatus.NOT_ACCEPTABLE);

        // 关闭抛 IOException → 吞
        doThrow(new IOException("close")).when(anon).close(any());
        handler.afterConnectionEstablished(anon);

        // 正常建立 + 多设备
        when(webSocketPushService.deliverOfflineMessages("u1")).thenReturn(2);
        handler.afterConnectionEstablished(session);
        WebSocketSession second = mock(WebSocketSession.class);
        when(second.getAttributes()).thenReturn(attrs("u1", null));
        when(webSocketPushService.deliverOfflineMessages("u1")).thenReturn(0);
        handler.afterConnectionEstablished(second);
        assertEquals(2, userSessionsOf("u1").size());

        // 补偿抛异常 → 吞
        WebSocketSession third = mock(WebSocketSession.class);
        when(third.getAttributes()).thenReturn(attrs("u9", null));
        doThrow(new RuntimeException("push fail")).when(webSocketPushService).deliverOfflineMessages("u9");
        handler.afterConnectionEstablished(third);
    }

    @SuppressWarnings("unchecked")
    private Set<WebSocketSession> userSessionsOf(String userId) {
        Map<String, Set<WebSocketSession>> map =
                (Map<String, Set<WebSocketSession>>) ReflectionTestUtils.getField(handler, "userSessions");
        return map == null ? null : map.get(userId);
    }

    @Test
    void handleTextMessage_branches() throws Exception {
        // 无 userId → 直接返回
        WebSocketSession anon = mock(WebSocketSession.class);
        when(anon.getAttributes()).thenReturn(new HashMap<>());
        handler.handleTextMessage(anon, new TextMessage("{}"));

        // 非法 JSON → 异常被吞
        handler.handleTextMessage(session, new TextMessage("not json"));

        // type 缺失 → 校验错误响应
        handler.handleTextMessage(session, new TextMessage("{\"content\":\"x\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("error")));

        // markRead 成功
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"markRead\",\"remindId\":\"r1\"}"));
        verify(remindService).markAsRead("r1", "u1");
        verify(setOps).add("feige:remind:read:u1", "r1");

        // markRead remindId 空 → 跳过
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"markRead\",\"remindId\":\"\"}"));

        // ping → pong
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"ping\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> "{\"type\":\"pong\"}".equals(m.getPayload())));

        // sendMessage 抛异常（校验错误响应发送失败）→ 吞
        doThrow(new RuntimeException("send fail")).when(session).sendMessage(any(TextMessage.class));
        handler.handleTextMessage(session, new TextMessage("{\"content\":\"x\"}"));
    }

    @Test
    void afterConnectionClosed_andTransportError() throws Exception {
        // V2-4后按 sessionId 精确注销（List.of(sessionId) 不接受 null），需桩 getId
        when(session.getId()).thenReturn("s-u1");
        handler.afterConnectionEstablished(session);
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertNull(userSessionsOf("u1"));

        // 传输错误清理
        handler.afterConnectionEstablished(session);
        handler.handleTransportError(session, new RuntimeException("boom"));
        assertNull(userSessionsOf("u1"));

        // 传输错误 close 抛 IOException → 吞
        handler.afterConnectionEstablished(session);
        doThrow(new IOException("close")).when(session).close(any());
        handler.handleTransportError(session, new RuntimeException("boom"));

        // 传输错误 userId 为空
        WebSocketSession anon = mock(WebSocketSession.class);
        when(anon.getAttributes()).thenReturn(new HashMap<>());
        handler.handleTransportError(anon, new RuntimeException("x"));
    }

    @Test
    void sendRemind_branches() throws Exception {
        // userId 空 → 返回
        handler.sendRemind("", "data");
        handler.sendRemind(null, "data");

        // 序列化失败 → 返回
        handler.sendRemind("u1", new Object() {
            @Override
            public String toString() {
                throw new RuntimeException("boom");
            }
        });

        // 离线（无 session）→ 缓冲
        handler.sendRemind("u1", Map.of("type", "like"));
        verify(webSocketPushService).bufferOffline(eq("u1"), anyString());

        // 缓冲异常 → 吞
        doThrow(new RuntimeException("buffer fail")).when(webSocketPushService).bufferOffline(anyString(), anyString());
        handler.sendRemind("u1", Map.of("type", "like"));

        // 在线 → 直接推送（两个设备）
        WebSocketSession s1 = mock(WebSocketSession.class);
        when(s1.getAttributes()).thenReturn(attrs("u1", null));
        when(s1.getId()).thenReturn("device-1");
        WebSocketSession s2 = mock(WebSocketSession.class);
        when(s2.getAttributes()).thenReturn(attrs("u1", null));
        when(s2.getId()).thenReturn("device-2");
        handler.afterConnectionEstablished(s1);
        handler.afterConnectionEstablished(s2);
        when(s1.isOpen()).thenReturn(true);
        when(s2.isOpen()).thenReturn(true);
        handler.sendRemind("u1", Map.of("type", "like"));
        verify(s1).sendMessage(any(TextMessage.class));
        verify(s2).sendMessage(any(TextMessage.class));
        // 之前的离线+缓冲异常场景已调用 2 次，在线场景不再调用
        verify(webSocketPushService, times(2)).bufferOffline(eq("u1"), anyString());

        // 一个设备发送失败 → 移除，另一个成功
        doThrow(new RuntimeException("push fail")).when(s1).sendMessage(any(TextMessage.class));
        handler.sendRemind("u1", Map.of("type", "like"));
        assertEquals(1, userSessionsOf("u1").size());

        // 全部失效 → 清理 map
        when(s2.isOpen()).thenReturn(false);
        handler.sendRemind("u1", Map.of("type", "like"));
        assertNull(userSessionsOf("u1"));
    }

    @Test
    void isUserOnline() {
        assertFalse(handler.isUserOnline("u1"));
        WebSocketSession s1 = mock(WebSocketSession.class);
        when(s1.getAttributes()).thenReturn(attrs("u1", null));
        handler.afterConnectionEstablished(s1);
        when(s1.isOpen()).thenReturn(true);
        assertTrue(handler.isUserOnline("u1"));
        when(s1.isOpen()).thenReturn(false);
        assertFalse(handler.isUserOnline("u1"));
    }

    @Test
    void cleanupExpiredSessions() throws Exception {
        // 无记录
        handler.cleanupExpiredSessions();

        // 已关闭 session → 移除
        WebSocketSession closed = mock(WebSocketSession.class);
        when(closed.getAttributes()).thenReturn(attrs("u1", null));
        when(closed.isOpen()).thenReturn(false);
        handler.afterConnectionEstablished(closed);
        handler.cleanupExpiredSessions();
        assertNull(userSessionsOf("u1"));

        // 无 lastActiveTime → 记录 now，不清理
        WebSocketSession fresh = mock(WebSocketSession.class);
        Map<String, Object> freshAttrs = attrs("u2", null);
        when(fresh.getAttributes()).thenReturn(freshAttrs);
        when(fresh.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(fresh);
        handler.cleanupExpiredSessions();
        assertEquals(1, userSessionsOf("u2").size());

        // 过期 → 关闭并移除
        freshAttrs.put("lastActiveTime", System.currentTimeMillis() - 10 * 60 * 1000L);
        handler.cleanupExpiredSessions();
        assertNull(userSessionsOf("u2"));

        // 过期且关闭抛异常 → 吞
        WebSocketSession exp = mock(WebSocketSession.class);
        Map<String, Object> expAttrs = attrs("u3", System.currentTimeMillis() - 10 * 60 * 1000L);
        when(exp.getAttributes()).thenReturn(expAttrs);
        when(exp.isOpen()).thenReturn(true);
        doThrow(new RuntimeException("close fail")).when(exp).close(any());
        handler.afterConnectionEstablished(exp);
        expAttrs.put("lastActiveTime", System.currentTimeMillis() - 10 * 60 * 1000L);
        handler.cleanupExpiredSessions();
        assertNull(userSessionsOf("u3"));
    }
}
