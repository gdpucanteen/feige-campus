package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class WebSocketPushServiceTest {
    @Mock private WebSocketSessionRegistry registry;
    @Mock private ObjectMapper objectMapper;
    @Mock private WebSocketSession session;
    private WebSocketPushService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new WebSocketPushService(registry, objectMapper);
        lenient().when(objectMapper.writeValueAsString(any())).thenReturn("{\"type\":\"chat\"}");
    }

    @Test
    void pushesOnlineAndBuffersOfflineMessages() throws Exception {
        WebSocketMessage message = WebSocketMessage.chat("u1", "hello", "m1");
        when(registry.getLocalSession("u1")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        service.pushToUser("u1", message);
        verify(session).sendMessage(any(TextMessage.class));

        when(registry.getLocalSession("u2")).thenReturn(null);
        service.pushToUser("u2", message);
        verify(registry).bufferOfflineMessage("u2", "{\"type\":\"chat\"}");

        service.pushRawToUser("u2", "raw");
        verify(registry).bufferOfflineMessage("u2", "raw");
        service.bufferOffline("u2", "raw-2");
        verify(registry).bufferOfflineMessage("u2", "raw-2");
    }

    @Test
    void deliveryHandlesEmptyOfflineQueueOfflineSessionAndSendFailures() throws Exception {
        when(registry.drainOfflineMessages("u1")).thenReturn(List.of());
        assertEquals(0, service.deliverOfflineMessages("u1"));

        when(registry.drainOfflineMessages("u1")).thenReturn(List.of("a", "b"));
        when(registry.getLocalSession("u1")).thenReturn(null);
        assertEquals(0, service.deliverOfflineMessages("u1"));
        verify(registry).bufferOfflineMessage("u1", "a");
        verify(registry).bufferOfflineMessage("u1", "b");

        when(session.isOpen()).thenReturn(true);
        when(registry.drainOfflineMessages("u1")).thenReturn(List.of("a", "b"));
        doThrow(new RuntimeException("closed")).doNothing().when(session).sendMessage(any(TextMessage.class));
        assertEquals(1, service.deliverOfflineMessages("u1", session));
        verify(registry, org.mockito.Mockito.atLeastOnce()).bufferOfflineMessage("u1", "a");

        when(registry.isUserOnline("u1")).thenReturn(true);
        when(registry.getOnlineUserCount()).thenReturn(3L);
        when(registry.getUnreadCount("u1")).thenReturn(2L);
        assertEquals(true, service.isUserOnline("u1"));
        assertEquals(3L, service.getOnlineUserCount());
        assertEquals(2L, service.getUnreadCount("u1"));

        org.mockito.Mockito.clearInvocations(registry);
        when(session.isOpen()).thenReturn(false);
        assertEquals(0, service.deliverOfflineMessages("u1", session));
        verify(registry, never()).drainOfflineMessages("u1");
        doThrow(new RuntimeException("redis down")).when(registry).bufferOfflineMessage("u3", "bad");
        service.bufferOffline("u3", "bad");
    }

    @Test
    void pushToUserContainsSerializationAndTransportFailures() throws Exception {
        WebSocketMessage message = WebSocketMessage.chat("u1", "hello", "m1");
        when(registry.getLocalSession("u1")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        doThrow(new IllegalStateException("closed")).when(session).sendMessage(any(TextMessage.class));

        assertDoesNotThrow(() -> service.pushToUser("u1", message));
        verify(session).sendMessage(any(TextMessage.class));
    }

    @Test
    void pushToUserIgnoresSerializationFailureWithoutTouchingRegistry() throws Exception {
        WebSocketMessage message = WebSocketMessage.chat("u1", "hello", "m1");
        when(objectMapper.writeValueAsString(message)).thenThrow(new IllegalStateException("encode failed"));

        assertDoesNotThrow(() -> service.pushToUser("u1", message));
        verifyNoInteractions(registry);
    }

    @Test
    void rawPushBuffersClosedSessionAndIgnoresRegistryFailures() {
        when(registry.getLocalSession("u1")).thenReturn(session);
        when(session.isOpen()).thenReturn(false);
        service.pushRawToUser("u1", "raw");
        verify(registry).bufferOfflineMessage("u1", "raw");

        org.mockito.Mockito.reset(registry);
        doThrow(new IllegalStateException("redis down")).when(registry).bufferOfflineMessage("u2", "raw");
        assertDoesNotThrow(() -> service.pushRawToUser("u2", "raw"));
    }
}
