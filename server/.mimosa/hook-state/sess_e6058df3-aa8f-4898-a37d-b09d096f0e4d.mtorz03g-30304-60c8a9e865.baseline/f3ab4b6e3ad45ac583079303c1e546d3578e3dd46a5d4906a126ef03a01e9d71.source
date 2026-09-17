package com.feige.web.ws;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class WebSocketMessageTest {

    @Test
    void factoryMethodsCreateTypedPayloads() {
        WebSocketMessage chat = WebSocketMessage.chat("sender", "hello", "m1");
        assertEquals(WebSocketMessage.TYPE_CHAT, chat.getType());
        assertEquals("hello", ((Map<?, ?>) chat.getData()).get("content"));
        assertEquals("sender", ((Map<?, ?>) chat.getData()).get("senderId"));

        WebSocketMessage remind = WebSocketMessage.remind("Reminder", Map.of("id", 1));
        assertEquals("Reminder", remind.getTitle());
        assertEquals(1, ((Map<?, ?>) remind.getData()).get("id"));
        assertEquals("u1", ((Map<?, ?>) WebSocketMessage.like("u1", "c1", "title").getData()).get("userId"));
        assertEquals("text", ((Map<?, ?>) WebSocketMessage.comment("c1", "text", "u1").getData()).get("commentContent"));
        assertEquals("Alice", ((Map<?, ?>) WebSocketMessage.follow("u1", "Alice").getData()).get("followerName"));
        assertEquals(WebSocketMessage.TYPE_SYSTEM, WebSocketMessage.system("System", "data").getType());
        assertEquals("u1", ((Map<?, ?>) WebSocketMessage.typing("u1").getData()).get("userId"));
        assertEquals(WebSocketMessage.TYPE_PONG, WebSocketMessage.pong().getType());
        assertEquals(4L, ((Map<?, ?>) WebSocketMessage.unreadCount(4).getData()).get("count"));
        assertEquals("custom", WebSocketMessage.of("custom", "value").getType());
        assertNotNull(chat.getTimestamp());

        WebSocketMessage mutable = new WebSocketMessage();
        mutable.setType("t");
        mutable.setTitle("title");
        mutable.setData("data");
        mutable.setTimestamp("time");
        assertEquals("t", mutable.getType());
        assertEquals("title", mutable.getTitle());
        assertEquals("data", mutable.getData());
        assertEquals("time", mutable.getTimestamp());
        assertNull(WebSocketMessage.of("x", "title", null).getData());
    }
}
