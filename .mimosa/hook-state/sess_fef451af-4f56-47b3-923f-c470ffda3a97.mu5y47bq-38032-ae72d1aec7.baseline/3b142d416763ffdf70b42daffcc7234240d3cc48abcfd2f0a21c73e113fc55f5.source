package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.ai.service.impl.CozeServiceImpl;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CozeServiceImpl 剩余缺口覆盖（真实 OkHttp Response 构造）
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CozeServiceCoverage2Test {
    @Mock private OkHttpClient httpClient;
    @Mock private ObjectMapper objectMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private Call call;
    @Mock private SseEmitter emitter;

    private CozeServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        service = new CozeServiceImpl(httpClient, objectMapper);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(service, "cozeToken", "token");
        ReflectionTestUtils.setField(service, "botId", "bot1");
        ReflectionTestUtils.setField(service, "apiUrl", "https://api.coze.cn/v3/chat");
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(httpClient.newCall(any())).thenReturn(call);
    }

    private static Response resp(String body, int code) {
        Response.Builder b = new Response.Builder()
                .request(new Request.Builder().url("https://api.coze.cn/v3/chat").build())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(code)
                .message("msg");
        if (body != null) {
            b.body(ResponseBody.create(body, MediaType.parse("application/json")));
        }
        return b.build();
    }

    private static Response streamResp(String body) {
        return new Response.Builder()
                .request(new Request.Builder().url("https://api.coze.cn/v3/chat").build())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200)
                .message("ok")
                .body(ResponseBody.create(body, MediaType.parse("text/event-stream")))
                .build();
    }

    @Test
    void chatStream_validationBranches() throws Exception {
        service.chatStream("hi", null, emitter);
        service.chatStream("", "u1", emitter);
        service.chatStream("   ", "u1", emitter);
        service.chatStream("x".repeat(2001), "u1", emitter);
        // 每次 sendFallbackResponse 发送 6 个分块
        verify(emitter, times(32)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter, times(4)).complete();
    }

    @Test
    void chatStream_rateLimited() throws Exception {
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        service.chatStream("hi", "u1", emitter);
        verify(emitter, times(8)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
        verify(httpClient, never()).newCall(any());
    }

    @Test
    void chatStream_degradedWhenNotConfigured() throws Exception {
        ReflectionTestUtils.setField(service, "cozeToken", "");
        service.chatStream("hi", "u1", emitter);
        verify(emitter, times(8)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
        verify(httpClient, never()).newCall(any());
    }

    @Test
    void chatStream_streamingDelta() throws Exception {
        // Coze v3 真实 SSE 格式: 事件名在 event: 行（BUG-2 修复后）
        when(call.execute()).thenReturn(streamResp(
                "ping\n"
                + "event: conversation.chat.created\n"
                + "data: {\"id\":\"1\"}\n"
                + "event: conversation.message.delta\n"
                + "data: {\"id\":\"2\",\"type\":\"answer\",\"content\":\"hello\"}\n"
                + "data: garbage-json\n"
                + "event: conversation.message.delta\n"
                + "data: {\"id\":\"3\",\"type\":\"answer\",\"content\":\"\"}\n"
                + "data: [DONE]\n"));
        ObjectMapper om = new ObjectMapper();
        when(objectMapper.readTree(anyString()))
                .thenReturn(om.readTree("{\"id\":\"1\"}"))
                .thenReturn(om.readTree("{\"id\":\"2\",\"type\":\"answer\",\"content\":\"hello\"}"))
                .thenThrow(new RuntimeException("bad json"))
                .thenReturn(om.readTree("{\"id\":\"3\",\"type\":\"answer\",\"content\":\"\"}"));
        service.chatStream("hi", "u1", emitter);
        verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
    }

    @Test
    void chatStream_unSuccessfulResponse() throws Exception {
        when(call.execute()).thenReturn(resp("{\"error\":\"boom\"}", 500));
        service.chatStream("hi", "u1", emitter);
        verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
        verify(call).execute();
    }

    @Test
    void chatStream_exceptionPathWithSendFailure() throws Exception {
        when(call.execute()).thenThrow(new IOException("coze down"));
        doThrow(new IllegalStateException("send fail")).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        service.chatStream("hi", "u1", emitter);
        verify(emitter).complete();
    }

    @Test
    void expandSearchKeywords_validationAndDegrade() throws Exception {
        assertEquals(List.of(), service.expandSearchKeywords(null));
        assertEquals(List.of(), service.expandSearchKeywords("  "));
        ReflectionTestUtils.setField(service, "botId", "");
        assertEquals(List.of("考研"), service.expandSearchKeywords(" 考研 "));
        verify(httpClient, never()).newCall(any());
    }

    @Test
    void expandSearchKeywords_formats() throws Exception {
        when(call.execute()).thenReturn(
                resp("{\"data\":{\"content\":\"考研,研究僧,复习,备考\"}}", 200),
                resp("{\"data\":{\"messages\":[{\"content\":\"a,b,c\"}]}}", 200),
                resp("{\"content\":\"x,y\"}", 200),
                resp("{\"data\":{\"content\":\"考研, 考研, 复习\\n备考， 复试\"}}", 200),
                resp("{\"data\":{\"content\":\"1,2,3,4,5,6,7,8,9,10,11,12\"}}", 200));
        ObjectMapper om = new ObjectMapper();
        when(objectMapper.readTree(anyString()))
                .thenReturn(om.readTree("{\"data\":{\"content\":\"考研,研究僧,复习,备考\"}}"))
                .thenReturn(om.readTree("{\"data\":{\"messages\":[{\"content\":\"a,b,c\"}]}}"))
                .thenReturn(om.readTree("{\"content\":\"x,y\"}"))
                .thenReturn(om.readTree("{\"data\":{\"content\":\"考研, 考研, 复习\\n备考， 复试\"}}"))
                .thenReturn(om.readTree("{\"data\":{\"content\":\"1,2,3,4,5,6,7,8,9,10,11,12\"}}"));

        List<String> r1 = service.expandSearchKeywords("考研");
        assertEquals(4, r1.size());
        assertEquals("考研", r1.get(0));
        assertTrue(r1.contains("研究僧"));

        List<String> r2 = service.expandSearchKeywords("a");
        assertTrue(r2.contains("a") && r2.contains("b") && r2.contains("c"));

        List<String> r3 = service.expandSearchKeywords("x");
        assertEquals(2, r3.size());

        List<String> r4 = service.expandSearchKeywords("考研");
        assertTrue(r4.contains("备考"));
        assertTrue(r4.contains("复试"));

        List<String> r5 = service.expandSearchKeywords("1");
        assertEquals(10, r5.size());
    }

    @Test
    void expandSearchKeywords_failures() throws Exception {
        // 响应失败
        when(call.execute()).thenReturn(resp("{\"error\":\"boom\"}", 500));
        assertEquals(List.of("考研"), service.expandSearchKeywords("考研"));

        // 内容为空
        when(call.execute()).thenReturn(resp("{\"data\":{\"content\":\"\"}}", 200));
        when(objectMapper.readTree(anyString())).thenReturn(
                new ObjectMapper().readTree("{\"data\":{\"content\":\"\"}}"));
        assertEquals(List.of("考研"), service.expandSearchKeywords("考研"));

        // 解析异常
        when(objectMapper.readTree(anyString())).thenThrow(new RuntimeException("bad"));
        assertEquals(List.of("考研"), service.expandSearchKeywords("考研"));
    }

    @Test
    void expandSearchKeywords_sanitizesPrompt() throws Exception {
        when(call.execute()).thenReturn(resp("{\"data\":{\"content\":\"out\"}}", 200));
        when(objectMapper.readTree(anyString())).thenReturn(
                new ObjectMapper().readTree("{\"data\":{\"content\":\"out\"}}"));
        List<String> r = service.expandSearchKeywords("a\"b\nc\td");
        assertEquals(2, r.size());
        assertEquals("a\"b\nc\td", r.get(0));
    }
}
