package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("埋点数据控制器测试")
class AnalyticsControllerTest {

    @InjectMocks
    private AnalyticsController analyticsController;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ListOperations<String, String> listOps;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 批量上报埋点事件")
    void testTrack_success() {
        when(redisTemplate.opsForList()).thenReturn(listOps);

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of(
                Map.of("event", "click", "page", "home"),
                Map.of("event", "view", "page", "detail")
        ));

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verify(listOps, times(2)).rightPush(any(String.class), any(String.class));
    }

    @Test
    @DisplayName("埋点必须以合法 JSON 存储，而不是 Map.toString")
    void testTrack_storesValidJson() throws Exception {
        when(redisTemplate.opsForList()).thenReturn(listOps);

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of(Map.of("event", "click", "page", "home")));

        analyticsController.track(payload, request);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(listOps).rightPush(any(String.class), captor.capture());
        assertDoesNotThrow(() -> new com.fasterxml.jackson.databind.ObjectMapper().readTree(captor.getValue()));
    }

    @Test
    @DisplayName("边界条件 - 批量上报空事件列表")
    void testTrack_emptyEvents() {
        when(redisTemplate.opsForList()).thenReturn(listOps);

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of());

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verify(listOps, never()).rightPush(any(), any());
    }

    @Test
    @DisplayName("边界条件 - 批量上报events字段不存在")
    void testTrack_noEventsField() {
        Map<String, Object> payload = new HashMap<>();

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上报单个埋点事件")
    void testTrackSingle_success() {
        when(redisTemplate.opsForList()).thenReturn(listOps);

        Map<String, Object> event = Map.of("event", "click", "page", "home");

        CommonResult<Void> result = analyticsController.trackSingle(event, request);

        assertEquals(200, result.getCode());
        verify(listOps).rightPush(any(String.class), any(String.class));
    }

    @Test
    @DisplayName("边界条件 - trackSingle Redis写入失败不影响返回")
    void testTrackSingle_redisError_noException() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        doThrow(new RuntimeException("Redis不可用"))
                .when(listOps).rightPush(any(), any());

        Map<String, Object> event = Map.of("event", "click");

        CommonResult<Void> result = analyticsController.trackSingle(event, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 批量上报中含非Map类型事件被跳过")
    void testTrack_nonMapEvent_skipped() {
        when(redisTemplate.opsForList()).thenReturn(listOps);

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of(
                "string_event", // 非Map类型，应被跳过
                Map.of("event", "view")
        ));

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verify(listOps, times(1)).rightPush(any(), any());
    }

    @Test
    @DisplayName("异常处理 - 批量上报Redis写入异常不抛出")
    void testTrack_redisError_noException() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        doThrow(new RuntimeException("Redis不可用"))
                .when(listOps).rightPush(any(), any());

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of(
                Map.of("event", "click", "page", "home")
        ));

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verify(listOps, times(1)).rightPush(any(), any());
    }

    @Test
    @DisplayName("边界条件 - events值为null")
    void testTrack_eventsNull() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("events", null);

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verifyNoInteractions(listOps);
    }

    @Test
    @DisplayName("边界条件 - events值类型不是List")
    void testTrack_eventsNotList() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("events", "not_a_list");

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verifyNoInteractions(listOps);
    }

    @Test
    @DisplayName("边界条件 - trackSingle传入null不影响返回")
    void testTrackSingle_nullEvent() {
        when(redisTemplate.opsForList()).thenReturn(listOps);
        doThrow(new RuntimeException("NPE模拟"))
                .when(listOps).rightPush(any(), any());

        Map<String, Object> event = null;

        CommonResult<Void> result = analyticsController.trackSingle(event, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常处理 - trackSingle中opsForList抛出异常")
    void testTrackSingle_opsForListError() {
        when(redisTemplate.opsForList()).thenThrow(new RuntimeException("Redis连接失败"));

        Map<String, Object> event = Map.of("event", "click");

        CommonResult<Void> result = analyticsController.trackSingle(event, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常处理 - track中opsForList抛出异常")
    void testTrack_opsForListError() {
        when(redisTemplate.opsForList()).thenThrow(new RuntimeException("Redis连接失败"));

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", List.of(
                Map.of("event", "click", "page", "home")
        ));

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 批量上报混合事件类型含null元素")
    void testTrack_mixedEventsWithNullElement() {
        when(redisTemplate.opsForList()).thenReturn(listOps);

        List<Object> events = new ArrayList<>();
        events.add(null);
        events.add(Map.of("event", "view"));
        events.add("string_event");
        events.add(Map.of("event", "click", "page", "detail"));

        Map<String, Object> payload = new HashMap<>();
        payload.put("events", events);

        CommonResult<Void> result = analyticsController.track(payload, request);

        assertEquals(200, result.getCode());
        verify(listOps, times(2)).rightPush(any(), any());
    }
}
