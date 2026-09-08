package com.feige.web.ws;

import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.service.ChatService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ChatWebSocketHandler：afterConnectionEstablished / handleTextMessage 全协议分支
 * / 心跳 / 过期清理 / 连接关闭
 */
class ChatWebSocketHandlerCoverageTest {

    @Mock private ChatService chatService;
    @Mock private BlockRecordService blockRecordService;
    @Mock private WebSocketPushService webSocketPushService;
    @Mock private RedisTemplate<String, String> redisTemplate;
    // R10-BUG-5/6: handler 现在依赖会话注册中心
    @Mock private WebSocketSessionRegistry sessionRegistry;
    @Mock private WebSocketSession session;
    @Mock private WebSocketSession otherSession;

    private ChatWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        initChatTableInfo();
        handler = new ChatWebSocketHandler(chatService, blockRecordService, new ObjectMapper(),
                webSocketPushService, redisTemplate, sessionRegistry);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("userId", "u1");
        when(session.getAttributes()).thenReturn(attrs);
        Map<String, Object> attrs2 = new HashMap<>();
        attrs2.put("userId", "u2");
        when(otherSession.getAttributes()).thenReturn(attrs2);
    }

    /**
     * R10-BUG-9修复: 撤回改用 LambdaUpdateWrapper(Chat) 定向更新 state=3，
     * 纯 Mockito 环境无 MyBatis-Plus 启动流程，需手动注册 Chat 实体的 lambda 元数据
     */
    private static void initChatTableInfo() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new com.baomidou.mybatisplus.core.MybatisMapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                Chat.class);
    }

    @Test
    void afterConnectionEstablished_branches() throws Exception {
        // 无 userId → 拒绝
        Map<String, Object> empty = new HashMap<>();
        when(session.getAttributes()).thenReturn(empty);
        handler.afterConnectionEstablished(session);
        verify(session).close(CloseStatus.NOT_ACCEPTABLE);

        // 正常建立（新 mock 不受之前 close 影响）
        WebSocketSession fresh = org.mockito.Mockito.mock(WebSocketSession.class);
        Map<String, Object> attrsFresh = new HashMap<>();
        attrsFresh.put("userId", "u1");
        when(fresh.getAttributes()).thenReturn(attrsFresh);
        when(webSocketPushService.deliverOfflineMessages("u1", fresh)).thenReturn(0);
        handler.afterConnectionEstablished(fresh);
        verify(fresh, never()).close(any());

        // 旧连接在线 → 关闭旧连接（fresh 已在 map，u1 再连触发关旧）
        when(fresh.isOpen()).thenReturn(true);
        Map<String, Object> attrsSameUser = new HashMap<>();
        attrsSameUser.put("userId", "u1");
        when(otherSession.getAttributes()).thenReturn(attrsSameUser);
        handler.afterConnectionEstablished(otherSession);
        verify(fresh).close(CloseStatus.NORMAL);

        // 旧连接关闭抛异常 → 吞
        WebSocketSession third = org.mockito.Mockito.mock(WebSocketSession.class);
        when(third.getAttributes()).thenReturn(attrsSameUser);
        when(fresh.isOpen()).thenReturn(true);
        doThrow(new RuntimeException("close fail")).when(fresh).close(any());
        handler.afterConnectionEstablished(third);

        // 离线补偿抛异常 → 吞
        WebSocketSession fresh2 = org.mockito.Mockito.mock(WebSocketSession.class);
        when(fresh2.getAttributes()).thenReturn(attrsSameUser);
        doThrow(new RuntimeException("push fail")).when(webSocketPushService).deliverOfflineMessages("u1", fresh2);
        handler.afterConnectionEstablished(fresh2);
    }

    @Test
    void afterConnectionEstablished_connectionLimit() throws Exception {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("userId", "u9");
        when(session.getAttributes()).thenReturn(attrs);
        Map<String, SessionEntryLike> fake = new HashMap<>();
        for (int i = 0; i < 10001; i++) {
            fake.put("filler" + i, null);
        }
        ReflectionTestUtils.setField(handler, "sessionMap", fake);
        handler.afterConnectionEstablished(session);
        verify(session).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void handleTextMessage_oversizeAndNullType() throws Exception {
        handler.handleTextMessage(session, new TextMessage("x".repeat(4097)));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("消息内容过大")));

        handler.handleTextMessage(session, new TextMessage("{\"content\":\"hi\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("缺少type字段")));
    }

    @Test
    void handleTextMessage_send_branches() throws Exception {
        when(redisTemplate.execute(any(), anyList(), any())).thenReturn(1L);

        // 频率超限
        when(redisTemplate.execute(any(), anyList(), any())).thenReturn(4L);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"u2\",\"content\":\"hi\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("过于频繁")));

        // 自发自收
        when(redisTemplate.execute(any(), anyList(), any())).thenReturn(1L);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"u1\",\"content\":\"hi\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("不能给自己")));

        // receiverId 为空
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"\",\"content\":\"hi\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("接收者不能为空")));

        // 被拉黑
        when(blockRecordService.isBlocked("u2", "u1")).thenReturn(true);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"u2\",\"content\":\"hi\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("拉黑")));

        // XSS 过滤后为空
        when(blockRecordService.isBlocked("u2", "u1")).thenReturn(false);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"u2\",\"content\":\"<script>\"}"));
        verify(chatService, never()).sendMessage(any());
    }

    @Test
    void handleTextMessage_send_success_onlineAndOffline() throws Exception {
        when(redisTemplate.execute(any(), anyList(), any())).thenReturn(1L);
        when(blockRecordService.isBlocked("u2", "u1")).thenReturn(false);
        Chat saved = new Chat();
        saved.setId("m1");
        saved.setSenderId("u1");
        saved.setReceiverId("u2");
        when(chatService.sendMessage(any(Chat.class))).thenReturn(saved);

        // 接收者在线
        Map<String, Object> attrs2 = new HashMap<>();
        attrs2.put("userId", "u2");
        when(otherSession.getAttributes()).thenReturn(attrs2);
        when(otherSession.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(otherSession);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"u2\",\"content\":\"hello\"}"));
        verify(otherSession).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("\"type\":\"message\"")));
        verify(webSocketPushService, never()).bufferOffline(anyString(), anyString());

        // 接收者离线 → 缓冲
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"send\",\"receiverId\":\"u3\",\"content\":\"hi\"}"));
        verify(webSocketPushService).bufferOffline(eq("u3"), anyString());
        verify(chatService, times(2)).sendMessage(argThat((Chat c) -> c.getMessageContent().equals("hello") || c.getMessageContent().equals("hi")));
    }

    @Test
    void handleTextMessage_read_ping_recall_default() throws Exception {
        // read 缺 chaterId
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"read\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("缺少对话方ID")));

        // read 成功 → 回执
        Map<String, Object> attrs2 = new HashMap<>();
        attrs2.put("userId", "u2");
        when(otherSession.getAttributes()).thenReturn(attrs2);
        when(otherSession.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(otherSession);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"read\",\"chaterId\":\"u2\"}"));
        verify(chatService).markAsRead("u1", "u2");
        verify(otherSession).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("read_receipt")));

        // 回执推送异常被吞
        doThrow(new RuntimeException("push")).when(otherSession).sendMessage(any(TextMessage.class));
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"read\",\"chaterId\":\"u2\"}"));

        // ping → pong
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"ping\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> "{\"type\":\"pong\"}".equals(m.getPayload())));

        // recall 缺参
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"recall\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("缺少必要参数")));

        // 未知类型
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"unknown\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("未知的消息类型")));
    }

    @Test
    void handleTextMessage_recall_branches() throws Exception {
        // 消息不存在
        when(chatService.getById("m1")).thenReturn(null);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"u2\"}"));

        // 非发送者
        Chat c = new Chat();
        c.setId("m1");
        c.setSenderId("u9");
        c.setReceiverId("u2");
        when(chatService.getById("m1")).thenReturn(c);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"u2\"}"));
        verify(session, times(2)).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("只能撤回")));

        // 接收者不一致
        c.setSenderId("u1");
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"u5\"}"));
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("参数错误")));

        // 成功撤回 → 落库后推送接收方（V2-1: 撤回落库走 ChatService.recallMessage 双副本）
        when(chatService.recallMessage("m1", "u1")).thenReturn(true);
        Map<String, Object> attrs2 = new HashMap<>();
        attrs2.put("userId", "u2");
        when(otherSession.getAttributes()).thenReturn(attrs2);
        when(otherSession.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(otherSession);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"u2\"}"));
        verify(chatService).recallMessage("m1", "u1");
        verify(otherSession).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("\"type\":\"recall\"")));

        // 推送异常被吞 → 转离线缓冲
        doThrow(new RuntimeException("push")).when(otherSession).sendMessage(any(TextMessage.class));
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"recall\",\"messageId\":\"m1\",\"receiverId\":\"u2\"}"));
        verify(webSocketPushService).bufferOffline(eq("u2"), argThat((String value) -> value.contains("recall")));
    }

    @Test
    void afterConnectionClosed_andHeartbeat_andCleanup() throws Exception {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("userId", "u1");
        when(session.getAttributes()).thenReturn(attrs);
        handler.afterConnectionEstablished(session);

        // 旧 session 关闭 → 不移除
        Map<String, Object> attrs2 = new HashMap<>();
        attrs2.put("userId", "u1");
        when(otherSession.getAttributes()).thenReturn(attrs2);
        handler.afterConnectionClosed(otherSession, CloseStatus.NORMAL);

        // 同 session 关闭 → 移除
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        // 心跳：session 在线 → 发送
        handler.afterConnectionEstablished(session);
        when(session.isOpen()).thenReturn(true);
        handler.sendHeartbeat();
        verify(session).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("heartbeat")));

        // 心跳发送失败 → 移除
        doThrow(new RuntimeException("send fail")).when(session).sendMessage(any(TextMessage.class));
        handler.sendHeartbeat();

        // 清理：无过期（刚建）
        handler.cleanupExpiredSessions();
        assertFalse(sessionMapContains(handler, "u1"));

        // 过期 session（active 很久以前）→ 关闭并移除
        handler.afterConnectionEstablished(session);
        touchLastActive(handler, "u1", System.currentTimeMillis() - 10 * 60 * 1000);
        when(session.isOpen()).thenReturn(true);
        handler.cleanupExpiredSessions();
        verify(session).close(CloseStatus.NORMAL);
        assertFalse(sessionMapContains(handler, "u1"));

        // 过期且关闭抛异常 → 吞
        handler.afterConnectionEstablished(session);
        touchLastActive(handler, "u1", System.currentTimeMillis() - 10 * 60 * 1000);
        when(session.isOpen()).thenReturn(true);
        doThrow(new RuntimeException("close fail")).when(session).close(any());
        handler.cleanupExpiredSessions();
    }

    @SuppressWarnings("unchecked")
    private boolean sessionMapContains(ChatWebSocketHandler h, String userId) {
        Map<String, ?> map = (Map<String, ?>) ReflectionTestUtils.getField(h, "sessionMap");
        return map != null && map.containsKey(userId);
    }

    @SuppressWarnings("unchecked")
    private void touchLastActive(ChatWebSocketHandler h, String userId, long time) {
        Map<String, Object> map = (Map<String, Object>) ReflectionTestUtils.getField(h, "sessionMap");
        Object entry = map.get(userId);
        if (entry != null) {
            try {
                java.lang.reflect.Field f = entry.getClass().getDeclaredField("lastActiveTime");
                f.setAccessible(true);
                f.setLong(entry, time);
            } catch (Exception ignored) {
            }
        }
    }

    /** 占位类型，避免与内部类同名 */
    private static class SessionEntryLike {
    }
}
