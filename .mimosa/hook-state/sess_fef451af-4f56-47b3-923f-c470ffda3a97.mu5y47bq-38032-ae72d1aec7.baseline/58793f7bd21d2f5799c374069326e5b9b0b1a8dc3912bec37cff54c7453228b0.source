package com.feige.service;

import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.social.entity.SubscriptionLog;
import com.feige.service.domain.social.mapper.SubscriptionLogMapper;
import com.feige.service.domain.social.service.impl.WeChatSubscribeServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * WeChatSubscribeServiceImpl 剩余缺口：getTemplateIds 全部 kind 分支、extractErrCode 各类型、
 * logSubscription 截断与失败、getSubscriptionQuota 配额/异常分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WeChatSubscribeCoverage2Test {
    @Mock private WeChatProperties weChatProperties;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> values;
    @Mock private SubscriptionLogMapper subscriptionLogMapper;
    @Mock private RestTemplate restTemplate;

    private WeChatSubscribeServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WeChatSubscribeServiceImpl(weChatProperties, redisTemplate,
                subscriptionLogMapper, restTemplate, new ObjectMapper());
        ReflectionTestUtils.setField(service, "templateIdOrder", "T1");
        ReflectionTestUtils.setField(service, "templateIdOrderContent", "T5");
        ReflectionTestUtils.setField(service, "templateIdComment", "T7");
        ReflectionTestUtils.setField(service, "templateIdInteraction", "T8");
        ReflectionTestUtils.setField(service, "templateIdActivity", "T9");
        ReflectionTestUtils.setField(service, "templateIdCommon", "T10");
        ReflectionTestUtils.setField(service, "templateIdFinishRemind", "TF");
        lenient().when(redisTemplate.opsForValue()).thenReturn(values);
    }

    private Map<String, Object> okResponse() {
        Map<String, Object> r = new HashMap<>();
        r.put("errcode", 0);
        return r;
    }

    @Test
    void getTemplateIds_allKinds() {
        when(values.get("wechat:access_token")).thenReturn("tok");
        Map<String, Object> resp = okResponse();
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(resp));

        Map<String, String> data = Map.of("thing1", "v");
        assertTrue(service.sendSubscribeMessage("u", 1, data));
        assertTrue(service.sendSubscribeMessage("u", 5, data));
        assertTrue(service.sendSubscribeMessage("u", 7, data));
        assertTrue(service.sendSubscribeMessage("u", 8, data));
        assertTrue(service.sendSubscribeMessage("u", 9, data));
        assertTrue(service.sendSubscribeMessage("u", 10, data));
        assertFalse(service.sendSubscribeMessage("u", 99, data));
        assertTrue(service.sendSubscribeMessage("u", 7, null)); // data null → 空 map，仍成功

        verify(subscriptionLogMapper, atLeast(6)).insert(any(SubscriptionLog.class));
    }

    @Test
    void sendSubscribeMessage_allTemplatesFailLogsFirstTemplate() {
        when(values.get("wechat:access_token")).thenReturn("tok");
        Map<String, Object> resp = new HashMap<>();
        resp.put("errcode", 43101);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(resp));
        assertFalse(service.sendSubscribeMessage("u", 1, Map.of("k", "v")));
        verify(subscriptionLogMapper, times(1)).insert(any(SubscriptionLog.class));
    }

    @Test
    void extractErrCode_variants() throws Exception {
        when(values.get("wechat:access_token")).thenReturn("tok");
        // String errcode
        Map<String, Object> strErr = new HashMap<>();
        strErr.put("errcode", "0");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(strErr));
        assertTrue(service.sendSubscribeMessage("u", 1, Map.of("k", "v")));

        // Number errcode (Long)
        Map<String, Object> longErr = new HashMap<>();
        longErr.put("errcode", 0L);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(longErr));
        assertTrue(service.sendSubscribeMessage("u", 1, Map.of("k", "v")));

        // 非法数字字符串 → -1 → 失败
        Map<String, Object> badStr = new HashMap<>();
        badStr.put("errcode", "abc");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(badStr));
        assertFalse(service.sendSubscribeMessage("u", 1, Map.of("k", "v")));

        // 无 errcode → -1
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(new HashMap<>()));
        assertFalse(service.sendSubscribeMessage("u", 1, Map.of("k", "v")));
    }

    @Test
    void logSubscription_truncatesLongContentAndSwallowsInsertFailure() {
        when(values.get("wechat:access_token")).thenReturn("tok");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(okResponse()));
        String longValue = "x".repeat(600);
        assertTrue(service.sendSubscribeMessage("u", 1, Map.of("thing1", longValue)));
        org.mockito.ArgumentCaptor<SubscriptionLog> cap =
                org.mockito.ArgumentCaptor.forClass(SubscriptionLog.class);
        verify(subscriptionLogMapper).insert(cap.capture());
        String c = cap.getValue().getContent();
        assertTrue(c != null && c.length() <= 500);

        // insert 失败被吞
        doThrow(new RuntimeException("db down")).when(subscriptionLogMapper).insert(any(SubscriptionLog.class));
        assertTrue(service.sendSubscribeMessage("u", 1, Map.of("k", "v")));
    }

    @Test
    void getSubscriptionQuota_branches() {
        // 本地无记录 + 远程配额
        when(values.get("wechat:subscription_count:u1")).thenReturn(null);
        when(values.get("wechat:access_token")).thenReturn("tok");
        List<Map<String, Object>> categories = new ArrayList<>();
        Map<String, Object> cat = new HashMap<>();
        cat.put("quota", 8);
        categories.add(cat);
        Map<String, Object> body = new HashMap<>();
        body.put("errcode", 0);
        body.put("category_list", categories);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(body));
        assertEquals(8, service.getSubscriptionQuota("u1", "T1"));

        // 本地更大 → 取本地（远程无配额返回）
        when(values.get("wechat:subscription_count:u2")).thenReturn("5");
        Map<String, Object> errBody0 = new HashMap<>();
        errBody0.put("errcode", 40001);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(errBody0));
        assertEquals(5, service.getSubscriptionQuota("u2", "T1"));

        // categoryList null
        when(values.get("wechat:subscription_count:u3")).thenReturn("3");
        Map<String, Object> noCat = new HashMap<>();
        noCat.put("errcode", 0);
        noCat.put("category_list", null);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(noCat));
        assertEquals(3, service.getSubscriptionQuota("u3", "T1"));

        // errcode 非 0
        Map<String, Object> errBody = new HashMap<>();
        errBody.put("errcode", 40001);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(errBody));
        assertEquals(3, service.getSubscriptionQuota("u3", "T1"));

        // 远程异常 → 降级本地
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), isNull(), any(ParameterizedTypeReference.class)))
                .thenThrow(new RuntimeException("net down"));
        assertEquals(3, service.getSubscriptionQuota("u3", "T1"));
    }

    @Test
    void recordSubscription_increments() {
        service.recordSubscription("u9", 2);
        verify(values).increment("wechat:subscription_count:u9", 2);
    }
}
