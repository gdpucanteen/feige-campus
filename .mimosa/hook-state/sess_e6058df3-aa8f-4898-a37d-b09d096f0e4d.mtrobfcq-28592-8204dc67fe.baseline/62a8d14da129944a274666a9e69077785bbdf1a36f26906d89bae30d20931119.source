package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * WebSocketPushService：pushToUser/pushRawToUser/bufferOffline/deliverOfflineMessages 全分支
 */
class WebSocketPushServiceCoverageTest {

    @Mock private WebSocketSessionRegistry sessionRegistry;
    @Mock private WebSocketSession session;

    private WebSocketPushService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new WebSocketPushService(sessionRegistry, new ObjectMapper());
    }

    private WebSocketMessage msg() {
        return new WebSocketMessage("like", "title", "data");
    }

    @Test
    void pushToUser_branches() throws Exception {
        // 在线
        when(sessionRegistry.getLocalSession("u1")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        service.pushToUser("u1", msg());
        verify(session).sendMessage(any(TextMessage.class));

        // 离线 → 缓冲
        when(sessionRegistry.getLocalSession("u2")).thenReturn(null);
        service.pushToUser("u2", msg());
        verify(sessionRegistry).bufferOfflineMessage(eq("u2"), anyString());

        // 发送异常 → 吞
        doThrow(new RuntimeException("send fail")).when(session).sendMessage(any(TextMessage.class));
        service.pushToUser("u1", msg());
    }

    @Test
    void pushRawToUser_branches() throws Exception {
        when(sessionRegistry.getLocalSession("u1")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        service.pushRawToUser("u1", "{\"a\":1}");
        verify(session).sendMessage(any(TextMessage.class));

        when(sessionRegistry.getLocalSession("u2")).thenReturn(null);
        service.pushRawToUser("u2", "{\"a\":1}");
        verify(sessionRegistry).bufferOfflineMessage(eq("u2"), eq("{\"a\":1}"));

        doThrow(new RuntimeException("send fail")).when(session).sendMessage(any(TextMessage.class));
        service.pushRawToUser("u1", "{\"a\":1}");
    }

    @Test
    void bufferOffline_branches() {
        service.bufferOffline("u1", "json");
        verify(sessionRegistry).bufferOfflineMessage("u1", "json");
        doThrow(new RuntimeException("buffer fail")).when(sessionRegistry).bufferOfflineMessage(anyString(), anyString());
        service.bufferOffline("u1", "json");
    }

    @Test
    void delegates() {
        when(sessionRegistry.isUserOnline("u1")).thenReturn(true);
        when(sessionRegistry.getOnlineUserCount()).thenReturn(7L);
        when(sessionRegistry.getUnreadCount("u1")).thenReturn(3L);
        assertTrue(service.isUserOnline("u1"));
        assertEquals(7L, service.getOnlineUserCount());
        assertEquals(3L, service.getUnreadCount("u1"));
    }

    @Test
    void deliverOfflineMessages_byUserId() throws Exception {
        // 无离线消息
        when(sessionRegistry.drainOfflineMessages("u1")).thenReturn(List.of());
        assertEquals(0, service.deliverOfflineMessages("u1"));

        // 有消息但用户不在线 → 重新缓冲
        when(sessionRegistry.drainOfflineMessages("u2")).thenReturn(List.of("m1", "m2"));
        when(sessionRegistry.getLocalSession("u2")).thenReturn(null);
        assertEquals(0, service.deliverOfflineMessages("u2"));
        verify(sessionRegistry, times(2)).bufferOfflineMessage(eq("u2"), anyString());

        // 在线 → 投递 + 清零通知
        when(sessionRegistry.getLocalSession("u3")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        when(sessionRegistry.drainOfflineMessages("u3")).thenReturn(List.of("m1"));
        assertEquals(1, service.deliverOfflineMessages("u3"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("unread_count") || m.getPayload().contains("count")));

        // 单条投递失败 → 重新缓冲
        when(sessionRegistry.drainOfflineMessages("u4")).thenReturn(List.of("m1", "m2"));
        when(sessionRegistry.getLocalSession("u4")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        doThrow(new RuntimeException("send fail")).when(session).sendMessage(any(TextMessage.class));
        assertEquals(0, service.deliverOfflineMessages("u4"));
        verify(sessionRegistry, atLeast(2)).bufferOfflineMessage(eq("u4"), anyString());

        // 清零通知发送失败 → 吞
        doThrow(new RuntimeException("send fail")).when(session).sendMessage(any(TextMessage.class));
        when(sessionRegistry.drainOfflineMessages("u5")).thenReturn(List.of("m1"));
        when(sessionRegistry.getLocalSession("u5")).thenReturn(session);
        service.deliverOfflineMessages("u5");
    }

    @Test
    void deliverOfflineMessages_withSession() throws Exception {
        // session 为 null / 未打开 → 0
        assertEquals(0, service.deliverOfflineMessages("u1", null));
        when(session.isOpen()).thenReturn(false);
        assertEquals(0, service.deliverOfflineMessages("u1", session));

        // 无离线消息 → 0
        when(session.isOpen()).thenReturn(true);
        when(sessionRegistry.drainOfflineMessages("u1")).thenReturn(List.of());
        assertEquals(0, service.deliverOfflineMessages("u1", session));

        // 成功投递
        when(sessionRegistry.drainOfflineMessages("u1")).thenReturn(List.of("m1", "m2"));
        assertEquals(2, service.deliverOfflineMessages("u1", session));
        verify(session, times(3)).sendMessage(any(TextMessage.class));
    }
}
