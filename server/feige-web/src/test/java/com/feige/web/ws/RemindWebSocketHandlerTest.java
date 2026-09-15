package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import com.feige.service.domain.operation.service.RemindService;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RemindWebSocketHandlerTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private WebSocketPushService pushService;
    // R10-BUG-5/6: handler 现在依赖会话注册中心，并对 session 做 Concurrent 包装
    @Mock private WebSocketSessionRegistry sessionRegistry;
    @Mock private RemindService remindService;
    @Mock private WebSocketSession first;
    @Mock private WebSocketSession second;

    private RemindWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        handler = new RemindWebSocketHandler(redisTemplate, new ObjectMapper(), pushService, sessionRegistry, remindService);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(first.isOpen()).thenReturn(true);
        lenient().when(second.isOpen()).thenReturn(true);
        lenient().when(first.getId()).thenReturn("first");
        lenient().when(second.getId()).thenReturn("second");
        lenient().when(pushService.deliverOfflineMessages(anyString(), any())).thenReturn(0);
    }

    @Test
    void unauthenticatedConnectionIsRejected() throws Exception {
        when(first.getAttributes()).thenReturn(new HashMap<>());

        handler.afterConnectionEstablished(first);

        verify(first).close(CloseStatus.NOT_ACCEPTABLE);
        assertFalse(handler.isUserOnline("missing"));
    }

    @Test
    void multipleDevicesStayOnlineAndClosingOneKeepsTheOther() {
        Map<String, Object> firstAttrs = attributes("user-1");
        Map<String, Object> secondAttrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(firstAttrs);
        when(second.getAttributes()).thenReturn(secondAttrs);

        handler.afterConnectionEstablished(first);
        handler.afterConnectionEstablished(second);

        assertTrue(handler.isUserOnline("user-1"));
        assertTrue(firstAttrs.get("lastActiveTime") instanceof Long);
        assertTrue(secondAttrs.get("lastActiveTime") instanceof Long);
        handler.afterConnectionClosed(first, CloseStatus.NORMAL);
        assertTrue(handler.isUserOnline("user-1"));
        handler.afterConnectionClosed(second, CloseStatus.NORMAL);
        assertFalse(handler.isUserOnline("user-1"));
    }

    @Test
    void markReadRequiresIdAndStoresValidId() {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);

        handler.handleTextMessage(first, new TextMessage("{\"type\":\"markRead\"}"));
        verify(setOperations, never()).add(anyString(), anyString());

        handler.handleTextMessage(first, new TextMessage("{\"type\":\"markRead\",\"remindId\":\"r-1\"}"));
        verify(remindService).markAsRead("r-1", "user-1");
        verify(setOperations).add("feige:remind:read:user-1", "r-1");
    }

    @Test
    void pingAndMalformedMessagesAreHandledWithoutPropagatingErrors() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);

        handler.handleTextMessage(first, new TextMessage("{\"type\":\"ping\"}"));
        verify(first).sendMessage(messageContaining("pong"));

        reset(first);
        when(first.getAttributes()).thenReturn(attrs);
        handler.handleTextMessage(first, new TextMessage("{}"));
        verify(first).sendMessage(messageContaining("type"));

        reset(first);
        when(first.getAttributes()).thenReturn(attrs);
        assertDoesNotThrow(() -> handler.handleTextMessage(first, new TextMessage("not-json")));
        verify(first, never()).sendMessage(any());
    }

    @Test
    void sendRemindBroadcastsToOpenDevicesAndBuffersWhenOffline() throws Exception {
        Map<String, Object> firstAttrs = attributes("user-1");
        Map<String, Object> secondAttrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(firstAttrs);
        when(second.getAttributes()).thenReturn(secondAttrs);
        handler.afterConnectionEstablished(first);
        handler.afterConnectionEstablished(second);

        handler.sendRemind("user-1", Map.of("id", "r-1"));
        verify(first).sendMessage(messageContaining("r-1"));
        verify(second).sendMessage(messageContaining("r-1"));
        verify(pushService, never()).bufferOffline(anyString(), anyString());

        handler.afterConnectionClosed(first, CloseStatus.NORMAL);
        handler.afterConnectionClosed(second, CloseStatus.NORMAL);
        handler.sendRemind("user-1", Map.of("id", "r-2"));
        verify(pushService).bufferOffline(eq("user-1"), argThat((String value) -> value.contains("r-2")));
        handler.sendRemind("", Map.of("id", "ignored"));
    }

    @Test
    void sendRemindRemovesClosedSessionsAndHandlesSerializationFailure() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        when(first.isOpen()).thenReturn(false);
        handler.afterConnectionEstablished(first);
        handler.sendRemind("user-1", Map.of("id", "r-1"));
        verify(pushService).bufferOffline(eq("user-1"), anyString());

        handler.sendRemind("user-1", new Object() {
            public Object self() { return this; }
        });
        verify(pushService, times(1)).bufferOffline(eq("user-1"), anyString());
    }

    @Test
    void transportErrorClosesAndRemovesSession() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);

        handler.handleTransportError(first, new IllegalStateException("broken"));

        verify(first).close(CloseStatus.SERVER_ERROR);
        assertFalse(handler.isUserOnline("user-1"));
    }

    @Test
    void cleanupExpiredSessionsClosesIdleConnection() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        attrs.put("lastActiveTime", System.currentTimeMillis() - 6 * 60 * 1000L);
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);
        attrs.put("lastActiveTime", System.currentTimeMillis() - 6 * 60 * 1000L);

        handler.cleanupExpiredSessions();

        verify(first).close(CloseStatus.NORMAL);
        assertFalse(handler.isUserOnline("user-1"));
    }

    @Test
    void transportErrorClosesAndRemovesOnlyTheFailedSession() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);

        handler.handleTransportError(first, new IllegalStateException("broken"));

        verify(first).close(CloseStatus.SERVER_ERROR);
        assertFalse(handler.isUserOnline("user-1"));
    }

    @Test
    void cleanupRemovesClosedSessionWithoutAttemptingToCloseItAgain() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);
        when(first.isOpen()).thenReturn(false);

        handler.cleanupExpiredSessions();

        assertFalse(handler.isUserOnline("user-1"));
        verify(first, never()).close(any(CloseStatus.class));
    }

    @Test
    void pingTransportFailureIsContained() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(first.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(first);
        doThrow(new IllegalStateException("socket closed")).when(first).sendMessage(any(TextMessage.class));

        assertDoesNotThrow(() -> handler.handleTextMessage(first, new TextMessage("{\"type\":\"ping\"}")));
    }

    private static Map<String, Object> attributes(String userId) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("userId", userId);
        return attributes;
    }

    private static WebSocketMessage<?> messageContaining(String fragment) {
        return argThat((WebSocketMessage<?> message) ->
                message instanceof TextMessage && ((TextMessage) message).getPayload().contains(fragment));
    }
}
