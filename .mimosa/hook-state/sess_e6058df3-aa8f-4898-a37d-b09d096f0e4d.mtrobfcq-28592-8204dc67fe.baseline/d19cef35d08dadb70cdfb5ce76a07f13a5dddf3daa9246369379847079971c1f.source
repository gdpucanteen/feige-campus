package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AnalyticsController：埋点批量/单条/超限/异常 全分支
 */
class AnalyticsControllerCoverage2Test {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ListOperations<String, String> listOps;
    @Mock private HttpServletRequest request;

    private AnalyticsController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.rightPush(anyString(), anyString())).thenReturn(1L);
        controller = new AnalyticsController(redisTemplate);
        when(request.getAttribute("userId")).thenReturn("u1");
    }

    @Test
    void track_batch() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of(Map.of("type", "click", "page", "home")));
        controller.track(payload, request);
        verify(listOps, atLeastOnce()).rightPush(anyString(), contains("u1"));
        verify(redisTemplate).expire(anyString(), any());

        // 超批量上限
        java.util.List<Object> many = new java.util.ArrayList<>();
        for (int i = 0; i < 101; i++) many.add(Map.of("t", i));
        payload.put("events", many);
        assertEquals(400, controller.track(payload, request).getCode());

        // 非 Map 事件跳过
        payload.put("events", List.of("str"));
        controller.track(payload, request);

        // 非 List events
        payload.put("events", "not-list");
        controller.track(payload, request);
    }

    @Test
    void trackSingle_branches() {
        CommonResult<Void> r = controller.trackSingle(Map.of("type", "view"), request);
        verify(listOps).rightPush(anyString(), contains("u1"));
        assertEquals(200, r.getCode());
        // 超长事件 → 400
        Map<String, Object> big = Map.of("data", "x".repeat(3000));
        assertEquals(400, controller.trackSingle(big, request).getCode());
    }
}
