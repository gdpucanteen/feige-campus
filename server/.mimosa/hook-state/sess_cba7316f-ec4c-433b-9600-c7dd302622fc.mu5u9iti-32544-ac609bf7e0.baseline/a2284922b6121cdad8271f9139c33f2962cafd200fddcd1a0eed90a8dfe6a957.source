package com.feige.service;

import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * WeChatContentModerationService 覆盖补齐：
 * token 缓存/过期刷新、缺省 expires_in、文本审核 review 建议、detail 非数组、
 * 图片异步审核提交成功/参数校验/API错误/传输异常
 */
class WeChatContentModerationServiceCoverageTest {

    private WeChatProperties propsWithCredentials() {
        WeChatProperties properties = new WeChatProperties();
        properties.getApp().setId("app-id");
        properties.getApp().setSecret("secret");
        return properties;
    }

    private WeChatContentModerationService serviceWith(Interceptor interceptor) {
        return new WeChatContentModerationService(propsWithCredentials(),
                new com.fasterxml.jackson.databind.ObjectMapper(),
                new OkHttpClient.Builder().addInterceptor(interceptor).build());
    }

    private Response resp(String body) {
        return new Response.Builder().request(new okhttp3.Request.Builder().url("https://x").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(body, MediaType.parse("application/json"))).build();
    }

    @Test
    @DisplayName("token 缓存有效时文本审核不重复换取 token")
    void checkText_usesCachedToken() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService service = serviceWith(chain -> {
            int c = calls.getAndIncrement();
            String body = switch (c) {
                case 0 -> "{\"access_token\":\"t1\",\"expires_in\":7200}";
                default -> "{\"errcode\":0}";
            };
            return resp(body);
        });
        assertTrue(service.checkText("a", "o1").passed());
        assertTrue(service.checkText("b", "o2").passed());
        // 只有 1 次 token 请求 + 2 次审核请求
        assertEquals(3, calls.get());
    }

    @Test
    @DisplayName("token 缺失 expires_in 时应按默认 7200 秒缓存")
    void checkText_defaultExpiresIn() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService service = serviceWith(chain -> {
            int c = calls.getAndIncrement();
            String body = switch (c) {
                case 0 -> "{\"access_token\":\"t1\"}";
                default -> "{\"errcode\":0}";
            };
            return resp(body);
        });
        assertTrue(service.checkText("a", "o1").passed());
        assertEquals(2, calls.get());
    }

    private static boolean isTokenCall(okhttp3.Request request) {
        return request.url().toString().contains("/cgi-bin/token");
    }

    @Test
    @DisplayName("文本审核 suggest=pass 应视为通过")
    void checkText_suggestReviewPasses() {
        WeChatContentModerationService service = serviceWith(chain -> {
            if (isTokenCall(chain.request())) return resp("{\"access_token\":\"t\"}");
            // BUG-1: version=2 的 suggest 为字符串语义
            return resp("{\"errcode\":0,\"result\":{\"suggest\":\"pass\",\"label\":100},\"detail\":[{\"strategy\":\"review\",\"suggest\":\"pass\",\"label\":\"ad\"}]}");
        });
        var result = service.checkText("广告嫌疑", "o1");
        assertTrue(result.passed());
        assertNull(result.label());
    }

    @Test
    @DisplayName("文本审核 detail 非数组时应通过")
    void checkText_detailNotArrayPasses() {
        WeChatContentModerationService service = serviceWith(chain -> {
            if (isTokenCall(chain.request())) return resp("{\"access_token\":\"t\"}");
            return resp("{\"errcode\":0,\"detail\":\"not-an-array\"}");
        });
        var result = service.checkText("内容", null);
        assertTrue(result.passed());
    }

    @Test
    @DisplayName("图片异步审核成功应返回 trace_id（openid 为空也提交）")
    void submitImage_returnsTraceId() {
        WeChatContentModerationService service = serviceWith(chain -> {
            if (isTokenCall(chain.request())) return resp("{\"access_token\":\"t\"}");
            return resp("{\"errcode\":0,\"trace_id\":\"trace-abc\"}");
        });
        assertEquals("trace-abc", service.submitImageCheckAsync("https://cdn/x.png", null));
        assertEquals("trace-abc", service.submitImageCheckAsync("https://cdn/x.png", "openid-1"));
    }

    @Test
    @DisplayName("图片异步审核 mediaUrl 为空应直接返回 null")
    void submitImage_blankUrlReturnsNull() {
        WeChatContentModerationService service = serviceWith(chain -> resp("{}"));
        assertNull(service.submitImageCheckAsync("", "o1"));
        assertNull(service.submitImageCheckAsync(null, "o1"));
    }

    @Test
    @DisplayName("图片异步审核 API 返回错误码应返回 null")
    void submitImage_apiErrorReturnsNull() {
        WeChatContentModerationService service = serviceWith(chain -> {
            if (isTokenCall(chain.request())) return resp("{\"access_token\":\"t\"}");
            return resp("{\"errcode\":47001,\"errmsg\":\"bad\"}");
        });
        assertNull(service.submitImageCheckAsync("https://cdn/x.png", "o1"));
    }

    @Test
    @DisplayName("图片异步审核无 trace_id 应返回 null")
    void submitImage_missingTraceIdReturnsNull() {
        WeChatContentModerationService service = serviceWith(chain -> {
            if (isTokenCall(chain.request())) return resp("{\"access_token\":\"t\"}");
            return resp("{\"errcode\":0}");
        });
        assertNull(service.submitImageCheckAsync("https://cdn/x.png", "o1"));
    }

    @Test
    @DisplayName("图片异步审核传输异常应返回 null")
    void submitImage_transportFailureReturnsNull() {
        WeChatContentModerationService service = new WeChatContentModerationService(
                propsWithCredentials(), new com.fasterxml.jackson.databind.ObjectMapper(),
                new OkHttpClient.Builder().addInterceptor(chain -> { throw new java.io.IOException("down"); }).build());
        assertNull(service.submitImageCheckAsync("https://cdn/x.png", "o1"));
    }

    @Test
    @DisplayName("图片异步审核 token 不可用应返回 null")
    void submitImage_noTokenReturnsNull() {
        WeChatProperties properties = new WeChatProperties(); // 无凭据
        WeChatContentModerationService service = new WeChatContentModerationService(
                properties, new com.fasterxml.jackson.databind.ObjectMapper(), new OkHttpClient());
        assertNull(service.submitImageCheckAsync("https://cdn/x.png", "o1"));
    }

    @Test
    @DisplayName("token 响应体为空时应按失败处理")
    void checkText_nullBodyFailsClosed() {
        WeChatContentModerationService service = serviceWith(chain ->
                new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(ResponseBody.create("", MediaType.parse("application/json"))).build());
        assertFalse(service.checkText("x", "o1").passed());
    }
}
