package com.feige.service;

import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.social.entity.SubscriptionLog;
import com.feige.service.domain.social.mapper.SubscriptionLogMapper;
import com.feige.service.domain.social.service.impl.WeChatSubscribeServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WeChatSubscribeServiceImplTest {
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private SubscriptionLogMapper logMapper;
    @Mock private RestTemplate restTemplate;

    private WeChatProperties properties;
    private WeChatSubscribeServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new WeChatProperties();
        properties.getApp().setId("app-id");
        properties.getApp().setSecret("app-secret");
        when(redis.opsForValue()).thenReturn(values);
        service = new WeChatSubscribeServiceImpl(properties, redis, logMapper, restTemplate,
                new com.fasterxml.jackson.databind.ObjectMapper());
        ReflectionTestUtils.setField(service, "templateIdComment", "comment-template");
        ReflectionTestUtils.setField(service, "templateIdFinishRemind", "finish-template");
        // BUG-11修复: kind=7 降级链为 comment → comment-2 → comment-3（未配置项自动剔除）。
        // 配置 comment-2 使降级链含两个模板，保证"失败后降级重试"语义可验证
        ReflectionTestUtils.setField(service, "templateIdComment2", "comment-template-2");
    }

    @Test
    void accessTokenUsesCacheAndStoresRemoteToken() {
        when(values.get("wechat:access_token")).thenReturn("cached-token");
        assertEquals("cached-token", service.getAccessToken());
        verify(restTemplate, never()).exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class));

        when(values.get("wechat:access_token")).thenReturn(null);
        Map<String, Object> response = new HashMap<>();
        response.put("access_token", "remote-token");
        response.put("expires_in", 7200);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(response, HttpStatus.OK));
        assertEquals("remote-token", service.getAccessToken());
        verify(values).set(eq("wechat:access_token"), eq("remote-token"), any());
    }

    @Test
    void accessTokenReturnsNullForMalformedResponseOrHttpFailure() {
        when(values.get("wechat:access_token")).thenReturn(null);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(Map.of("errcode", 40013), HttpStatus.OK));
        assertNull(service.getAccessToken());

        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenThrow(new RuntimeException("network down"));
        assertNull(service.getAccessToken());
    }

    @Test
    void subscribeMessageValidatesKindTokenAndRetriesTemplateFallback() {
        assertFalse(service.sendSubscribeMessage("u1", 99, Map.of("thing", "x")));
        verify(values, never()).get("wechat:access_token");

        when(values.get("wechat:access_token")).thenReturn(null);
        assertFalse(service.sendSubscribeMessage("u1", 1, null));
        verify(logMapper).insert(any(SubscriptionLog.class));

        when(values.get("wechat:access_token")).thenReturn("token");
        Map<String, Object> failed = Map.of("errcode", 40001, "errmsg", "bad template");
        Map<String, Object> success = Map.of("errcode", 0);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(failed, HttpStatus.OK))
                .thenReturn(new ResponseEntity<>(success, HttpStatus.OK));

        assertTrue(service.sendSubscribeMessage("u1", 7, Map.of("thing", "hello")));
        verify(restTemplate, org.mockito.Mockito.times(2)).exchange(anyString(), eq(HttpMethod.POST),
                any(HttpEntity.class), any(ParameterizedTypeReference.class));
    }

    @Test
    void subscribeMessageHandlesNullResponseAndHttpException() {
        when(values.get("wechat:access_token")).thenReturn("token");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(null, HttpStatus.OK));
        assertFalse(service.sendSubscribeMessage("u1", 1, Map.of("field", "x")));

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), any(ParameterizedTypeReference.class)))
                .thenThrow(new RuntimeException("http error"));
        assertFalse(service.sendSubscribeMessage("u1", 1, Map.of("field", "x")));
    }

    @Test
    void finishReminderBuildsPayloadAndRecordsOutcomes() {
        when(values.get("wechat:access_token")).thenReturn(null);
        assertFalse(service.sendFinishRemind("u1", "order", "ready", "2026-09-05"));

        when(values.get("wechat:access_token")).thenReturn("token");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(Map.of("errcode", 0), HttpStatus.OK));
        assertTrue(service.sendFinishRemind("u1", null, null, null));

        ArgumentCaptor<HttpEntity> entity = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(anyString(), eq(HttpMethod.POST), entity.capture(), any(ParameterizedTypeReference.class));
        Map<?, ?> body = (Map<?, ?>) entity.getValue().getBody();
        Map<?, ?> data = (Map<?, ?>) body.get("data");
        assertEquals("", ((Map<?, ?>) data.get("thing1")).get("value"));

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(Map.of("errcode", "400"), HttpStatus.OK));
        assertFalse(service.sendFinishRemind("u1", "order", "ready", "now"));

        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), any(ParameterizedTypeReference.class)))
                .thenThrow(new RuntimeException("http error"));
        assertFalse(service.sendFinishRemind("u1", "order", "ready", "now"));
    }

    @Test
    void quotaUsesLocalCountAndRemoteMaximumWithFallback() {
        when(values.get("wechat:subscription_count:u1")).thenReturn("3");
        when(values.get("wechat:access_token")).thenReturn("token");
        List<Map<String, Object>> categories = List.of(Map.of("quota", 8));
        Map<String, Object> response = new HashMap<>();
        response.put("errcode", 0);
        response.put("category_list", categories);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(response, HttpStatus.OK));
        assertEquals(8, service.getSubscriptionQuota("u1", "template"));

        when(values.get("wechat:subscription_count:u1")).thenReturn("3");
        when(values.get("wechat:access_token")).thenReturn(null);
        assertEquals(3, service.getSubscriptionQuota("u1", "template"));

        when(values.get("wechat:subscription_count:u1")).thenReturn("bad");
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class,
                () -> service.getSubscriptionQuota("u1", "template"));
    }

    @Test
    void recordsSubscriptionCountAndContinuesWhenLogInsertFails() {
        service.recordSubscription("u1", 2);
        verify(values).increment("wechat:subscription_count:u1", 2);

        when(values.get("wechat:access_token")).thenReturn(null);
        doThrow(new RuntimeException("db unavailable")).when(logMapper).insert(any(SubscriptionLog.class));
        assertFalse(service.sendSubscribeMessage("u1", 1, Map.of("field", "x")));
    }
}
