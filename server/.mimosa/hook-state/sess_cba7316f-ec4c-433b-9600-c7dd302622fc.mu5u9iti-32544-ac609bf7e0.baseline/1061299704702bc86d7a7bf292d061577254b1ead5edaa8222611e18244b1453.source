package com.feige.service;

import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * WeChatContentModerationService 剩余分支：detail suggest=2、API 错误、传输异常、异步提交成功/失败
 */
class WeChatContentModerationCoverage2Test {

    private WeChatProperties props() {
        WeChatProperties p = new WeChatProperties();
        p.getApp().setId("app-id");
        p.getApp().setSecret("secret");
        return p;
    }

    private WeChatContentModerationService service(Interceptor interceptor) {
        return new WeChatContentModerationService(props(),
                new com.fasterxml.jackson.databind.ObjectMapper(),
                new OkHttpClient.Builder().addInterceptor(interceptor).build());
    }

    private static Response resp(String body) {
        return new Response.Builder().request(new okhttp3.Request.Builder().url("https://x").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(body, MediaType.parse("application/json"))).build();
    }

    private WeChatContentModerationService tokenFirst(AtomicInteger calls, String firstBody) {
        return service(chain -> {
            int c = calls.getAndIncrement();
            if (c == 0) return resp(firstBody);
            String url = chain.request().url().toString();
            if (url.contains("/cgi-bin/token")) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            return resp("{\"errcode\":0}");
        });
    }

    @Test
    void checkText_suggestBlock_returnsNotPassed() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService svc = service(chain -> {
            int c = calls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            // BUG-1: version=2 的 suggest 为字符串（"pass"/"review"/"risky"），
            // 原实现的整数比较(2=block)导致违规内容全部放行
            return resp("{\"errcode\":0,\"detail\":[{\"strategy\":\"s1\",\"suggest\":\"risky\",\"label\":\"porn\",\"keyword\":\"x\"}]}");
        });
        WeChatContentModerationService.ModerationResult r = svc.checkText("bad", "o1");
        assertFalse(r.passed());
        assertEquals("porn", r.label());
    }

    @Test
    void checkText_suggestReview_failClosed() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService svc = service(chain -> {
            int c = calls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            // BUG-1: review 语义为需人审，发布链路 Fail-Closed 不放行
            return resp("{\"errcode\":0,\"detail\":[{\"strategy\":\"s1\",\"suggest\":\"review\"}]}");
        });
        assertFalse(svc.checkText("ok", "o1").passed());
    }

    @Test
    void checkText_topLevelResultRisky_failClosed() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService svc = service(chain -> {
            int c = calls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            // BUG-1: 顶层 result.suggest 整体结论为 risky 时拒绝
            return resp("{\"errcode\":0,\"result\":{\"suggest\":\"risky\",\"label\":20001},\"detail\":[]}");
        });
        WeChatContentModerationService.ModerationResult r = svc.checkText("bad", "o1");
        assertFalse(r.passed());
    }

    @Test
    void checkText_apiError_failClosed() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService svc = service(chain -> {
            int c = calls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            return resp("{\"errcode\":87014,\"errmsg\":\"risky content\"}");
        });
        assertFalse(svc.checkText("t", "o1").passed());
    }

    @Test
    void checkText_transportException_failClosed() {
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService svc = service(chain -> {
            int c = calls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            throw new java.io.IOException("timeout");
        });
        assertFalse(svc.checkText("t", "o1").passed());
    }

    @Test
    void checkText_noCredentials_failClosed() {
        WeChatProperties empty = new WeChatProperties();
        WeChatContentModerationService svc = new WeChatContentModerationService(empty,
                new com.fasterxml.jackson.databind.ObjectMapper(), new OkHttpClient());
        assertFalse(svc.checkText("t", "o1").passed());
    }

    @Test
    void submitImageCheckAsync_branches() {
        // 无凭证 → null
        WeChatProperties empty = new WeChatProperties();
        WeChatContentModerationService noCred = new WeChatContentModerationService(empty,
                new com.fasterxml.jackson.databind.ObjectMapper(), new OkHttpClient());
        assertNull(noCred.submitImageCheckAsync("http://img", "o1"));

        // 空 URL → null
        AtomicInteger calls = new AtomicInteger();
        WeChatContentModerationService svc = tokenFirst(calls, "{\"access_token\":\"t1\",\"expires_in\":7200}");
        assertNull(svc.submitImageCheckAsync("", "o1"));
        assertNull(svc.submitImageCheckAsync(null, "o1"));

        // 成功 → trace_id
        AtomicInteger okCalls = new AtomicInteger();
        WeChatContentModerationService ok = service(chain -> {
            int c = okCalls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            return resp("{\"errcode\":0,\"trace_id\":\"trace-1\"}");
        });
        assertEquals("trace-1", ok.submitImageCheckAsync("http://img/a.jpg", "o1"));

        // errcode != 0 → null
        AtomicInteger errCalls = new AtomicInteger();
        WeChatContentModerationService err = service(chain -> {
            int c = errCalls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            return resp("{\"errcode\":40001,\"errmsg\":\"invalid\"}");
        });
        assertNull(err.submitImageCheckAsync("http://img/a.jpg", "o1"));

        // 传输异常 → null
        AtomicInteger exCalls = new AtomicInteger();
        WeChatContentModerationService ex = service(chain -> {
            int c = exCalls.getAndIncrement();
            if (c == 0) return resp("{\"access_token\":\"t1\",\"expires_in\":7200}");
            throw new java.io.IOException("boom");
        });
        assertNull(ex.submitImageCheckAsync("http://img/a.jpg", "o1"));
    }
}
