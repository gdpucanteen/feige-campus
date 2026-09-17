package com.feige.service;

import com.feige.service.ai.AIModerationClient;
import com.feige.service.ai.ModerationResult;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WeChatModerationAndAiClientDeepCoverageTest {

    @Test
    void wechatModerationFailsClosedWhenCredentialsAreMissing() {
        WeChatProperties properties = new WeChatProperties();
        WeChatContentModerationService service = new WeChatContentModerationService(
                properties, new com.fasterxml.jackson.databind.ObjectMapper(), new OkHttpClient());

        WeChatContentModerationService.ModerationResult result = service.checkText("text", "openid");

        assertFalse(result.passed());
        assertTrue(result.message().contains("不可用"));
        assertNull(result.label());
    }

    @Test
    void wechatModerationParsesTokenAndTextDecisions() {
        WeChatProperties properties = new WeChatProperties();
        properties.getApp().setId("app-id");
        properties.getApp().setSecret("secret");
        AtomicInteger calls = new AtomicInteger();
        Interceptor interceptor = chain -> {
            int call = calls.getAndIncrement();
            String body = switch (call) {
                case 0 -> "{\"access_token\":\"token-1\",\"expires_in\":7200}";
                // BUG-1: version=2 的 suggest 为字符串语义（"risky"=拒绝）
                case 1 -> "{\"errcode\":0,\"detail\":[{\"strategy\":\"block\",\"suggest\":\"risky\",\"label\":\"porn\",\"keyword\":\"bad\"}]}";
                default -> "{\"errcode\":0,\"detail\":[]}";
            };
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(ResponseBody.create(body, MediaType.parse("application/json"))).build();
        };
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
        WeChatContentModerationService service = new WeChatContentModerationService(
                properties, new com.fasterxml.jackson.databind.ObjectMapper(), client);

        WeChatContentModerationService.ModerationResult blocked = service.checkText("bad", "openid");
        WeChatContentModerationService.ModerationResult passed = service.checkText("safe", null);

        assertFalse(blocked.passed());
        assertEquals("porn", blocked.label());
        assertTrue(passed.passed());
        assertEquals(3, calls.get());
    }

    @Test
    void wechatModerationHandlesApiErrorsMalformedResponsesAndTransportFailure() {
        WeChatProperties properties = new WeChatProperties();
        properties.getApp().setId("app-id");
        properties.getApp().setSecret("secret");
        AtomicInteger calls = new AtomicInteger();
        Interceptor interceptor = chain -> {
            int call = calls.getAndIncrement();
            String body = switch (call) {
                case 0 -> "{\"access_token\":\"token\"}";
                case 1 -> "{\"errcode\":40001,\"errmsg\":\"bad token\"}";
                case 2 -> "not-json";
                default -> "{\"errcode\":0}";
            };
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(ResponseBody.create(body, MediaType.parse("application/json"))).build();
        };
        WeChatContentModerationService service = new WeChatContentModerationService(properties,
                new com.fasterxml.jackson.databind.ObjectMapper(),
                new OkHttpClient.Builder().addInterceptor(interceptor).build());

        var apiError = service.checkText("text", "openid");
        assertFalse(apiError.passed());
        assertNull(apiError.label());

        ReflectionTestUtils.setField(service, "cachedAccessToken", null);
        var malformed = service.checkText("text", "openid");
        assertFalse(malformed.passed());

        WeChatContentModerationService transportFailure = new WeChatContentModerationService(properties,
                new com.fasterxml.jackson.databind.ObjectMapper(),
                new OkHttpClient.Builder().addInterceptor(chain -> { throw new java.io.IOException("down"); }).build());
        var failed = transportFailure.checkText("text", "openid");
        assertFalse(failed.passed());
    }

    @Test
    void aiClientReturnsApprovedWhenDisabledAndUsesSensitiveWordFallback() {
        AIModerationClient client = new AIModerationClient();
        ReflectionTestUtils.setField(client, "enabled", false);
        assertEquals(ModerationResult.Decision.APPROVED, client.moderate("赌博", "post").getDecision());

        ReflectionTestUtils.setField(client, "enabled", true);
        ReflectionTestUtils.setField(client, "restTemplate", null);
        assertEquals(ModerationResult.Decision.REJECTED, client.moderate("这里有赌博内容", "post").getDecision());
        assertEquals(ModerationResult.Decision.APPROVED, client.moderate(null, "post").getDecision());
        assertEquals(ModerationResult.Decision.APPROVED, client.moderate("普通内容", "post").getDecision());
    }

    @Test
    void aiClientMapsApiResponseAndUnknownDecisionSafely() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        AIModerationClient client = new AIModerationClient();
        ReflectionTestUtils.setField(client, "enabled", true);
        ReflectionTestUtils.setField(client, "apiKey", "key");
        ReflectionTestUtils.setField(client, "apiUrl", "https://moderation.test");
        ReflectionTestUtils.setField(client, "restTemplate", restTemplate);

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(Map.of(
                        "decision", "rejected",
                        "reason", "policy",
                        "confidence", 0.75,
                        "categories", List.of("spam", "ads")), HttpStatusCode.valueOf(200)))
                .thenReturn(new ResponseEntity<>(Map.of("decision", "mystery"), HttpStatusCode.valueOf(200)))
                .thenReturn(new ResponseEntity<>(null, HttpStatusCode.valueOf(503)));

        ModerationResult rejected = client.moderate("text", "post");
        assertEquals(ModerationResult.Decision.REJECTED, rejected.getDecision());
        assertEquals(0.75, rejected.getConfidence());
        assertArrayEquals(new String[]{"spam", "ads"}, rejected.getCategories());

        ModerationResult unknown = client.moderate("safe", "post");
        assertEquals(ModerationResult.Decision.NEED_REVIEW, unknown.getDecision());

        ModerationResult unavailable = client.moderate("赌博", "post");
        assertEquals(ModerationResult.Decision.REJECTED, unavailable.getDecision());
        verify(restTemplate, times(3)).exchange(anyString(), eq(HttpMethod.POST), any(), any(org.springframework.core.ParameterizedTypeReference.class));
    }
}
