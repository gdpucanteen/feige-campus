package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.ai.service.impl.CozeServiceImpl;
import okhttp3.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

import java.time.Duration;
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
