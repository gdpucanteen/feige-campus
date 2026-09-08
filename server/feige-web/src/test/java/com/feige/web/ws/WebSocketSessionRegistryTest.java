package com.feige.web.ws;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.web.socket.WebSocketSession;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WebSocketSessionRegistryTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private SetOperations<String, String> setOperations;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private ListOperations<String, String> listOperations;
    @Mock
    private WebSocketSession oldSession;
    @Mock
    private WebSocketSession newSession;

    private WebSocketSessionRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new WebSocketSessionRegistry(redisTemplate);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(redisTemplate.opsForList()).thenReturn(listOperations);
    }

    @Test
    void registerClosesPreviousOpenSessionAndPublishesOnlineState() throws Exception {
        when(oldSession.isOpen()).thenReturn(true);
        when(oldSession.getId()).thenReturn("old");
        when(newSession.getId()).thenReturn("new");
        when(newSession.isOpen()).thenReturn(true);

        registry.register("user-1", oldSession);
        assertSame(oldSession, registry.getLocalSession("user-1"));
        registry.register("user-1", newSession);
        // R10-BUG-5修复: 注册中心改为按 sessionId 去重的多会话模型，
        // 关闭旧连接的职责移至 ChatWebSocketHandler（M6修复），register 不再关闭旧会话
        verify(oldSession, never()).close(any());
        // 端点关闭旧会话后注销之，getLocalSession 返回仍在册的新会话
        registry.unregister("user-1", oldSession);
        assertSame(newSession, registry.getLocalSession("user-1"));
        verify(setOperations, times(2)).add("feige:ws:online_users", "user-1");
        // 实例注册现在带 TTL 写入(默认7天，重启漂移自愈)
        verify(valueOperations, times(2)).set(eq("feige:ws:user_instance:user-1"),
                anyString(), any(java.time.Duration.class));
    }

    @Test
    void unregisterOnlyRemovesTheCurrentSession() {
        when(oldSession.getId()).thenReturn("old");
        when(newSession.getId()).thenReturn("new");
        when(newSession.isOpen()).thenReturn(true);

        registry.register("user-1", newSession);
        registry.unregister("user-1", oldSession);
        assertSame(newSession, registry.getLocalSession("user-1"));
        verify(setOperations, never()).remove(anyString(), anyString());

        registry.unregister("user-1", newSession);
        assertNull(registry.getLocalSession("user-1"));
        verify(setOperations).remove("feige:ws:online_users", "user-1");
        verify(redisTemplate).delete("feige:ws:user_instance:user-1");
    }

    @Test
    void localSessionReturnsNullWhenClosedAndOnlineCountHandlesNull() {
        when(newSession.getId()).thenReturn("new");
        when(newSession.isOpen()).thenReturn(false);
        registry.register("user-1", newSession);

        assertNull(registry.getLocalSession("user-1"));
        when(setOperations.size("feige:ws:online_users")).thenReturn(null);
        assertEquals(0, registry.getOnlineUserCount());
        when(setOperations.isMember("feige:ws:online_users", "user-1")).thenReturn(true);
        assertTrue(registry.isUserOnline("user-1"));
    }

    @Test
    void offlineMessageLuaPathAndDrainReturnMessages() {
        doReturn(1L).when(redisTemplate).execute(any(RedisScript.class), anyList(),
                anyString(), anyString(), anyString());
        registry.bufferOfflineMessage("user-1", "{\"id\":1}");
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of(
                "feige:ws:offline_messages:user-1", "feige:ws:unread_count:user-1")),
                eq("{\"id\":1}"), eq("100"), eq("604800"));

        doReturn(List.of("m1", "m2")).when(redisTemplate)
                .execute(any(RedisScript.class), eq(List.of(
                        "feige:ws:offline_messages:user-1", "feige:ws:unread_count:user-1")));
        assertEquals(List.of("m1", "m2"), registry.drainOfflineMessages("user-1"));
    }

    @Test
    void offlineMessageRedisFailureFallsBackToListOperations() {
        doThrow(new IllegalStateException("redis unavailable"))
                .when(redisTemplate).execute(any(RedisScript.class), anyList(),
                        anyString(), anyString(), anyString());
        when(listOperations.size("feige:ws:offline_messages:user-1")).thenReturn(101L);

        assertDoesNotThrow(() -> registry.bufferOfflineMessage("user-1", "m1"));
        verify(listOperations).leftPush("feige:ws:offline_messages:user-1", "m1");
        verify(listOperations).trim("feige:ws:offline_messages:user-1", 0, 99);
        verify(redisTemplate).expire(eq("feige:ws:offline_messages:user-1"), eq(Duration.ofDays(7)));
        verify(valueOperations).increment("feige:ws:unread_count:user-1");
    }

    @Test
    void drainFailureReturnsAndDeletesFallbackMessages() {
        doThrow(new IllegalStateException("redis unavailable"))
                .when(redisTemplate).execute(any(RedisScript.class), anyList());
        when(listOperations.range("feige:ws:offline_messages:user-1", 0, -1))
                .thenReturn(List.of("m1"));

        assertEquals(List.of("m1"), registry.drainOfflineMessages("user-1"));
        verify(redisTemplate).delete("feige:ws:offline_messages:user-1");
        verify(redisTemplate).delete("feige:ws:unread_count:user-1");
    }

    @Test
    void unreadCountParsesValueAndDefaultsWhenAbsent() {
        when(valueOperations.get("feige:ws:unread_count:user-1")).thenReturn("3", null);
        assertEquals(3, registry.getUnreadCount("user-1"));
        assertEquals(0, registry.getUnreadCount("user-1"));
    }
}
