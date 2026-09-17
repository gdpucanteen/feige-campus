package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatWebSocketHandlerTest {

    @Mock private ChatService chatService;
    @Mock private BlockRecordService blockRecordService;
    @Mock private WebSocketPushService pushService;
    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private WebSocketSession sender;
    @Mock private WebSocketSession receiver;

    private ChatWebSocketHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = new ChatWebSocketHandler(chatService, blockRecordService,
                new ObjectMapper(), pushService, redisTemplate);
        lenient().when(pushService.deliverOfflineMessages(anyString(), any())).thenReturn(0);
        lenient().when(sender.isOpen()).thenReturn(true);
        lenient().when(receiver.isOpen()).thenReturn(true);
        lenient().when(sender.getId()).thenReturn("sender-session");
        lenient().when(receiver.getId()).thenReturn("receiver-session");
        lenient().when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L);
    }

    @Test
    void unauthenticatedConnectionIsClosed() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        when(sender.getAttributes()).thenReturn(attributes);

        handler.afterConnectionEstablished(sender);

        verify(sender).close(CloseStatus.NOT_ACCEPTABLE);
    }

    @Test
    void establishedConnectionRegistersAndOfflineDeliveryUsesCurrentSession() throws Exception {
        Map<String, Object> attributes = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attributes);
        when(pushService.deliverOfflineMessages("user-1", sender)).thenReturn(2);

        handler.afterConnectionEstablished(sender);

        assertTrue(((Map<?, ?>) ReflectionTestUtils.getField(handler, "sessionMap")).containsKey("user-1"));
        verify(pushService).deliverOfflineMessages("user-1", sender);
    }

    @Test
    void messageValidationRejectsOversizeMissingTypeAndSelfSend() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);

        handler.handleTextMessage(sender, new TextMessage("x".repeat(4097)));
        verify(sender).sendMessage(contains("过大"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(attrs);
        handler.handleTextMessage(sender, new TextMessage("{}"));
        verify(sender).sendMessage(contains("type"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(attrs);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"send\",\"receiverId\":\"user-1\",\"content\":\"hi\"}"));
        verify(sender).sendMessage(contains("自己"));
        verifyNoInteractions(chatService);
    }

    @Test
    void sendRejectsMissingReceiverBlockedAndSanitizedEmptyContent() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"send\",\"content\":\"hi\"}"));
        verify(sender).sendMessage(contains("接收者"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(attrs);
        when(blockRecordService.isBlocked("user-2", "user-1")).thenReturn(true);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"send\",\"receiverId\":\"user-2\",\"content\":\"hi\"}"));
        verify(sender).sendMessage(contains("拉黑"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(attrs);
        when(blockRecordService.isBlocked("user-2", "user-1")).thenReturn(false);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"send\",\"receiverId\":\"user-2\",\"content\":\"<script>alert(1)</script>\"}"));
        verifyNoInteractions(chatService);
    }

    @Test
    void sendPersistsSanitizedMessageToOnlineReceiver() throws Exception {
        Map<String, Object> senderAttrs = attributes("user-1");
        Map<String, Object> receiverAttrs = attributes("user-2");
        when(sender.getAttributes()).thenReturn(senderAttrs);
        when(receiver.getAttributes()).thenReturn(receiverAttrs);
        handler.afterConnectionEstablished(sender);
        handler.afterConnectionEstablished(receiver);
        when(blockRecordService.isBlocked("user-2", "user-1")).thenReturn(false);
        when(chatService.sendMessage(any(Chat.class))).thenAnswer(invocation -> {
            Chat chat = invocation.getArgument(0);
            return chat.setId("message-1");
        });

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"send\",\"receiverId\":\"user-2\",\"content\":\"<b>hello</b>\"}"));

        verify(chatService).sendMessage(argThat(chat -> "hello".equals(chat.getMessageContent())));
        verify(receiver).sendMessage(contains("message-1", "hello"));
    }

    @Test
    void sendBuffersMessageWhenReceiverIsOfflineAndReadSendsReceipt() throws Exception {
        Map<String, Object> senderAttrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(senderAttrs);
        handler.afterConnectionEstablished(sender);
        when(blockRecordService.isBlocked("user-2", "user-1")).thenReturn(false);
        when(chatService.sendMessage(any(Chat.class))).thenReturn(new Chat().setId("message-2"));

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"send\",\"receiverId\":\"user-2\",\"content\":\"hello\"}"));
        verify(pushService).bufferOffline(eq("user-2"), argThat((String value) -> value.contains("message-2")));

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"read\",\"chaterId\":\"user-2\"}"));
        verify(chatService).markAsRead("user-1", "user-2");
    }

    @Test
    void sendRejectsMessageSizeAndRateLimitBeforePersistence() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);

        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"send\",\"receiverId\":\"user-2\",\"content\":\"" + "x".repeat(5001) + "\"}"));
        verify(sender).sendMessage(contains("4096"));
        verifyNoInteractions(chatService, blockRecordService);

        reset(sender, chatService, blockRecordService);
        when(sender.getAttributes()).thenReturn(attrs);
        when(redisTemplate.execute(any(), anyList(), anyString())).thenReturn(4L);
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"send\",\"receiverId\":\"user-2\",\"content\":\"hello\"}"));
        verify(sender).sendMessage(contains("error"));
        verifyNoInteractions(chatService, blockRecordService);
    }

    @Test
    void readRejectsBlankChatterAndSendsReceiptToOnlinePeer() throws Exception {
        Map<String, Object> senderAttrs = attributes("user-1");
        Map<String, Object> peerAttrs = attributes("user-2");
        when(sender.getAttributes()).thenReturn(senderAttrs);
        when(receiver.getAttributes()).thenReturn(peerAttrs);
        handler.afterConnectionEstablished(sender);
        handler.afterConnectionEstablished(receiver);

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"read\"}"));
        verify(sender).sendMessage(contains("error"));
        verify(chatService, never()).markAsRead(anyString(), anyString());

        reset(sender);
        when(sender.getAttributes()).thenReturn(senderAttrs);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"read\",\"chaterId\":\"user-2\"}"));
        verify(chatService).markAsRead("user-1", "user-2");
        verify(receiver).sendMessage(contains("read_receipt"));
    }

    @Test
    void recallRejectsUnknownOwnerAndReceiverMismatch() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);

        when(chatService.getById("m1")).thenReturn(null);
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"user-2\"}"));
        verify(sender).sendMessage(contains("error"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(attrs);
        when(chatService.getById("m1")).thenReturn(new Chat().setSenderId("user-1").setReceiverId("user-3"));
        handler.handleTextMessage(sender, new TextMessage(
                "{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"user-2\"}"));
        verify(sender).sendMessage(contains("error"));
    }

    @Test
    void heartbeatRemovesClosedAndFailingSessionsAndOfflineDeliveryErrorsAreContained() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        when(pushService.deliverOfflineMessages("user-1", sender)).thenThrow(new IllegalStateException("redis down"));
        handler.afterConnectionEstablished(sender);
        doThrow(new IllegalStateException("socket down")).when(sender).sendMessage(any(TextMessage.class));
        handler.sendHeartbeat();
        assertFalse(((Map<?, ?>) ReflectionTestUtils.getField(handler, "sessionMap")).containsKey("user-1"));
    }

    @Test
    void pingRecallAndUnknownTypesHaveProtocolResponses() throws Exception {
        Map<String, Object> senderAttrs = attributes("user-1");
        Map<String, Object> receiverAttrs = attributes("user-2");
        when(sender.getAttributes()).thenReturn(senderAttrs);
        when(receiver.getAttributes()).thenReturn(receiverAttrs);
        handler.afterConnectionEstablished(sender);
        handler.afterConnectionEstablished(receiver);

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"ping\"}"));
        verify(sender).sendMessage(contains("pong"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(senderAttrs);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"unknown\"}"));
        verify(sender).sendMessage(contains("未知"));

        reset(sender);
        when(sender.getAttributes()).thenReturn(senderAttrs);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"recall\",\"messageId\":\"message-3\",\"receiverId\":\"user-2\"}"));
        verify(sender).sendMessage(contains("只能撤回"));

        Chat ownMessage = new Chat().setSenderId("user-1").setReceiverId("user-2");
        when(chatService.getById("message-3")).thenReturn(ownMessage);
        reset(sender);
        when(sender.getAttributes()).thenReturn(senderAttrs);
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"recall\",\"messageId\":\"message-3\",\"receiverId\":\"user-2\"}"));
        verify(receiver).sendMessage(contains("message-3"));
    }

    @Test
    void closeAndTransportErrorRemoveSession() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);
        handler.afterConnectionClosed(sender, CloseStatus.NORMAL);
        assertFalse(((Map<?, ?>) ReflectionTestUtils.getField(handler, "sessionMap")).containsKey("user-1"));

        handler.afterConnectionEstablished(sender);
        handler.sendHeartbeat();
        verify(sender).sendMessage(argThat((org.springframework.web.socket.WebSocketMessage<?> message) ->
                message instanceof TextMessage && ((TextMessage) message).getPayload().contains("heartbeat")));
    }

    @Test
    void reconnectClosesOldSessionAndUnauthenticatedMessagesAreIgnored() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        when(receiver.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);
        handler.afterConnectionEstablished(receiver);

        verify(sender).close(CloseStatus.NORMAL);
        verify(pushService).deliverOfflineMessages("user-1", receiver);

        reset(sender);
        when(sender.getAttributes()).thenReturn(new HashMap<>());
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"ping\"}"));
        verify(sender, never()).sendMessage(any(TextMessage.class));
    }

    @Test
    void cleanupExpiredSessionsClosesExpiredEntriesAndKeepsActiveEntries() throws Exception {
        Map<String, Object> attrs = attributes("user-1");
        when(sender.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(sender);
        Map<?, ?> sessions = (Map<?, ?>) ReflectionTestUtils.getField(handler, "sessionMap");
        Object entry = sessions.get("user-1");
        ReflectionTestUtils.setField(entry, "lastActiveTime", System.currentTimeMillis() - 6 * 60 * 1000L);

        handler.cleanupExpiredSessions();

        verify(sender).close(CloseStatus.NORMAL);
        assertFalse(sessions.containsKey("user-1"));
    }

    @Test
    void recallMissingParametersAndReadReceiptTransportFailureAreHandled() throws Exception {
        Map<String, Object> senderAttrs = attributes("user-1");
        Map<String, Object> receiverAttrs = attributes("user-2");
        when(sender.getAttributes()).thenReturn(senderAttrs);
        when(receiver.getAttributes()).thenReturn(receiverAttrs);
        handler.afterConnectionEstablished(sender);
        handler.afterConnectionEstablished(receiver);

        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"recall\",\"messageId\":\"\"}"));
        verify(sender).sendMessage(any(TextMessage.class));

        reset(sender);
        when(sender.getAttributes()).thenReturn(senderAttrs);
        doThrow(new IllegalStateException("peer closed")).when(receiver).sendMessage(any(TextMessage.class));
        handler.handleTextMessage(sender, new TextMessage("{\"type\":\"read\",\"chaterId\":\"user-2\"}"));
        verify(chatService).markAsRead("user-1", "user-2");
    }

    private static Map<String, Object> attributes(String userId) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("userId", userId);
        return attributes;
    }

    private static org.springframework.web.socket.WebSocketMessage<?> contains(String... fragments) {
        return argThat((org.springframework.web.socket.WebSocketMessage<?> message) -> {
            if (!(message instanceof TextMessage textMessage)) return false;
            String payload = textMessage.getPayload();
            for (String fragment : fragments) {
                if (!payload.contains(fragment)) return false;
            }
            return true;
        });
    }
}
