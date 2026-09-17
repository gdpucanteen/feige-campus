package com.feige.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.ai.entity.AIChatMessage;
import com.feige.service.domain.ai.service.AIChatSessionService;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.ai.service.impl.CozeServiceImpl;
import okhttp3.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CozeServiceImplTest {
    private RecordingTransport transport;
    private CozeServiceImpl service;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private AIChatSessionService aiChatSessionService;

    @BeforeEach
    void setUp() {
        transport = new RecordingTransport();
        service = new CozeServiceImpl(new OkHttpClient.Builder().addInterceptor(transport).build(), new ObjectMapper());
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(true);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        ReflectionTestUtils.setField(service, "cozeToken", "token");
        ReflectionTestUtils.setField(service, "botId", "bot");
        ReflectionTestUtils.setField(service, "apiUrl", "http://coze.test/v3/chat");
        // P0-1/P0-2: 会话持久化服务
        aiChatSessionService = mock(AIChatSessionService.class);
        ReflectionTestUtils.setField(service, "aiChatSessionService", aiChatSessionService);
    }

    @Test
    void chatStreamValidatesIdentityMessageLengthAndRateLimit() {
        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("hello", "", emitter);
        assertTrue(emitter.data.stream().anyMatch(s -> s.contains("用户身份")));

        emitter = new CapturingEmitter();
        service.chatStream(" ", "u1", emitter);
        assertTrue(emitter.data.stream().anyMatch(s -> s.contains("有效内容")));

        emitter = new CapturingEmitter();
        service.chatStream("x".repeat(2001), "u1", emitter);
        assertTrue(emitter.data.stream().anyMatch(s -> s.contains("过长")));

        when(values.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(false);
        emitter = new CapturingEmitter();
        service.chatStream("hello", "u1", emitter);
        assertTrue(emitter.data.stream().anyMatch(s -> s.contains("频繁")));
        verify(values).setIfAbsent(eq("ai:coze:rate:u1"), eq("1"), any(Duration.class));
    }

    @Test
    void chatStreamFallsBackWhenCozeNotConfiguredAndParsesSseDeltas() {
        ReflectionTestUtils.setField(service, "cozeToken", "");
        CapturingEmitter fallback = new CapturingEmitter();
        service.chatStream("hello", "u1", fallback);
        assertTrue(fallback.data.stream().anyMatch(s -> s.contains("hello")));
        assertTrue(transport.requests.isEmpty());

        ReflectionTestUtils.setField(service, "cozeToken", "token");
        // Coze v3 真实 SSE 格式: 事件名在 event: 行，增量内容在 data JSON 顶层 content（BUG-2 修复后）
        transport.body = "event: conversation.message.delta\n"
                + "data: {\"id\":\"1\",\"role\":\"assistant\",\"type\":\"answer\",\"content\":\"Hi\",\"content_type\":\"text\"}\n"
                + "event: conversation.message.delta\n"
                + "data: {\"id\":\"2\",\"role\":\"assistant\",\"type\":\"answer\",\"content\":\" there\"}\n"
                + "data: [DONE]\n";
        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("hello", "u1", emitter);
        assertEquals(List.of("Hi", " there"), emitter.data);
        assertEquals("POST", transport.last().method());
        assertEquals("Bearer token", transport.last().header("Authorization"));
    }

    @Test
    void chatStreamHandlesHttpFailureAndMalformedSseLine() {
        transport.code = 503;
        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("hello", "u1", emitter);
        assertTrue(emitter.data.stream().anyMatch(s -> s.contains("不可用")));

        transport.code = 200;
        transport.body = "data: not-json\ndata: {\"event\":\"other\"}\ndata: [DONE]\n";
        CapturingEmitter malformedEmitter = new CapturingEmitter();
        assertDoesNotThrow(() -> service.chatStream("hello", "u1", malformedEmitter));
        assertTrue(malformedEmitter.completed);
    }

    @Test
    void expandSearchKeywordsUsesFallbackAndParsesDeduplicatedLimitedResponse() {
        ReflectionTestUtils.setField(service, "cozeToken", "");
        assertEquals(List.of(" campus ".trim()), service.expandSearchKeywords(" campus "));
        assertTrue(service.expandSearchKeywords(" ").isEmpty());

        ReflectionTestUtils.setField(service, "cozeToken", "token");
        transport.body = "{\"data\":{\"content\":\"campus, library，study\\nexam, campus\"}}";
        List<String> expanded = service.expandSearchKeywords("campus");
        assertEquals("campus", expanded.get(0));
        assertTrue(expanded.contains("library"));
        assertTrue(expanded.contains("study"));
        assertEquals(expanded.size(), expanded.stream().distinct().count());
        assertTrue(expanded.size() <= 10);
        assertEquals("POST", transport.last().method());
    }

    @Test
    void expandSearchKeywordsSupportsAlternateResponseAndErrorFallback() {
        transport.body = "{\"data\":{\"messages\":[{\"content\":\"one,two\"}]}}";
        assertEquals(List.of("key", "one", "two"), service.expandSearchKeywords("key"));
        transport.body = "{\"content\":\"direct\"}";
        assertEquals(List.of("key", "direct"), service.expandSearchKeywords("key"));
        transport.code = 500;
        assertEquals(List.of("key"), service.expandSearchKeywords("key"));
        transport.code = 200;
        transport.body = "not-json";
        assertEquals(List.of("key"), service.expandSearchKeywords("key"));
    }

    // ========== P0-1/P0-2: 多轮上下文 + 会话持久化 ==========

    @Test
    void chatStreamWithSessionLoadsHistoryPersistsAndCapturesUsage() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0, 0);
        List<AIChatMessage> history = List.of(
                new AIChatMessage().setId("m1").setRole("user").setContent("第一问").setCreateTime(base),
                new AIChatMessage().setId("m2").setRole("assistant").setContent("第一答").setCreateTime(base.plusSeconds(1)));
        when(aiChatSessionService.getRecentMessages("s1", "u1", 10)).thenReturn(history);
        transport.body = "event: conversation.message.delta\n"
                + "data: {\"type\":\"answer\",\"content\":\"答\"}\n"
                + "event: conversation.chat.completed\n"
                + "data: {\"usage\":{\"token_count\":42}}\n"
                + "data: [DONE]\n";

        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("第二问", "u1", "s1", emitter);

        // 请求体应包含 历史 + 当前消息（历史在前当前在后）
        okio.Buffer buf = new okio.Buffer();
        transport.last().body().writeTo(buf);
        JsonNode body = new ObjectMapper().readTree(buf.readUtf8());
        JsonNode msgs = body.path("additional_messages");
        assertEquals(3, msgs.size());
        assertEquals("user", msgs.get(0).path("role").asText());
        assertEquals("第一问", msgs.get(0).path("content").asText());
        assertEquals("assistant", msgs.get(1).path("role").asText());
        assertEquals("第二问", msgs.get(2).path("content").asText());

        // 流式完成后异步落库 user/assistant 两条消息（带当轮tokens）
        verify(aiChatSessionService).recordExchangeAsync(eq("s1"), eq("u1"), eq("第二问"), eq("答"), eq(42));
        assertTrue(emitter.completed);
    }

    @Test
    void chatStreamWithoutSessionSkipsHistoryAndPersistence() throws Exception {
        transport.body = "event: conversation.message.delta\ndata: {\"type\":\"answer\",\"content\":\"hi\"}\ndata: [DONE]\n";
        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("hello", "u1", null, emitter);

        okio.Buffer buf = new okio.Buffer();
        transport.last().body().writeTo(buf);
        JsonNode body = new ObjectMapper().readTree(buf.readUtf8());
        assertEquals(1, body.path("additional_messages").size());
        verify(aiChatSessionService, never()).getRecentMessages(any(), any(), anyInt());
        verify(aiChatSessionService, never()).recordExchangeAsync(any(), any(), any(), any(), any());
    }

    @Test
    void chatStreamRejectsForeignSessionWithRefund() {
        when(aiChatSessionService.getRecentMessages("sOther", "u1", 10))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权限访问该会话"));

        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("hello", "u1", "sOther", emitter);

        assertTrue(emitter.data.stream().anyMatch(s -> s.contains("会话不存在或无权访问")));
        // 越权不提供服务必须退费，且不触发 Coze 调用与落库
        assertTrue(transport.requests.isEmpty());
        verify(aiChatSessionService, never()).recordExchangeAsync(any(), any(), any(), any(), any());
    }

    @Test
    void chatStreamDegradesGracefullyWhenHistoryReadFails() {
        when(aiChatSessionService.getRecentMessages(eq("s1"), eq("u1"), anyInt()))
                .thenThrow(new RuntimeException("redis/db glitch"));
        transport.body = "event: conversation.message.delta\ndata: {\"type\":\"answer\",\"content\":\"ok\"}\ndata: [DONE]\n";

        CapturingEmitter emitter = new CapturingEmitter();
        assertDoesNotThrow(() -> service.chatStream("hello", "u1", "s1", emitter));

        assertTrue(emitter.data.contains("ok"));
        // 历史读取降级不阻断聊天，落库仍执行
        verify(aiChatSessionService).recordExchangeAsync(eq("s1"), eq("u1"), eq("hello"), eq("ok"), eq(0));
    }

    @Test
    void chatStreamCompletesWhenPersistenceSubmitFails() {
        when(aiChatSessionService.getRecentMessages("s1", "u1", 10)).thenReturn(List.of());
        transport.body = "event: conversation.message.delta\ndata: {\"type\":\"answer\",\"content\":\"ok\"}\ndata: [DONE]\n";
        doThrow(new RuntimeException("queue rejected"))
                .when(aiChatSessionService).recordExchangeAsync(any(), any(), any(), any(), any());

        CapturingEmitter emitter = new CapturingEmitter();
        assertDoesNotThrow(() -> service.chatStream("hello", "u1", "s1", emitter));
        assertTrue(emitter.data.contains("ok"));
        assertTrue(emitter.completed);
    }

    @Test
    void chatStreamLegacyThreeArgSignatureStillWorks() {
        // 兼容旧调用方（无会话形态）
        transport.body = "event: conversation.message.delta\ndata: {\"type\":\"answer\",\"content\":\"hi\"}\ndata: [DONE]\n";
        CapturingEmitter emitter = new CapturingEmitter();
        service.chatStream("hello", "u1", emitter);
        assertTrue(emitter.data.contains("hi"));
        verify(aiChatSessionService, never()).recordExchangeAsync(any(), any(), any(), any(), any());
    }

    private static final class CapturingEmitter extends SseEmitter {
        final List<String> data = new ArrayList<>();
        boolean completed;
        @Override public void send(SseEventBuilder builder) throws java.io.IOException {
            for (var item : builder.build()) {
                if (item.getData() != null) {
                    String value = String.valueOf(item.getData());
                    if (!"data:".equals(value) && !"\n\n".equals(value) && !value.isBlank()) {
                        data.add(value);
                    }
                }
            }
            completed = false;
        }
        @Override public void complete() { completed = true; }
    }

    private static final class RecordingTransport implements Interceptor {
        final List<Request> requests = new ArrayList<>();
        int code = 200;
        String body = "{\"data\":{\"content\":\"fallback\"}}";
        @Override public Response intercept(Chain chain) throws java.io.IOException {
            requests.add(chain.request());
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message(code >= 400 ? "error" : "OK")
                    .body(ResponseBody.create(body, MediaType.parse("text/event-stream"))).build();
        }
        Request last() { return requests.get(requests.size() - 1); }
    }
}
