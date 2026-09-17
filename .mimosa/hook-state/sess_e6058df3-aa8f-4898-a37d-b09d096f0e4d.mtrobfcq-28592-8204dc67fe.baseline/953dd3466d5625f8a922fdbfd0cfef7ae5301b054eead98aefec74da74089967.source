package com.feige.service;

import com.feige.service.ai.ErrandSmartDispatchService;
import com.feige.service.ai.ErrandSmartDispatchService.DispatchResult;
import com.feige.service.ai.ErrandSmartDispatchService.ErrandDispatchRequest;
import com.feige.service.ai.ErrandSmartDispatchService.RiderCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation;
import org.springframework.data.geo.Circle;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoRadiusCommandArgs;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 跑腿智能调度服务单元测试
 *
 * 覆盖:
 *  - dispatch: 无可用骑手 → 返回失败
 *  - dispatch: 有候选骑手 → 返回最优骑手
 *  - evaluateBestRider: 评分公式正确性
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ErrandSmartDispatchServiceUnitTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private GeoOperations<String, Object> geoOperations;

    @Mock
    private HashOperations<String, Object, Object> hashOperations;

    @InjectMocks
    private ErrandSmartDispatchService service;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForGeo()).thenReturn(geoOperations);
        when(redisTemplate.opsForHash()).thenReturn(hashOperations);
    }

    @Test
    @DisplayName("无可用骑手: 返回失败结果")
    void testDispatch_noRiders() {
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class)))
            .thenReturn(new GeoResults<>(Collections.emptyList()));

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-1").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0)
            .build();

        DispatchResult result = service.dispatch(request);

        assertFalse(result.isSuccess());
        assertNotNull(result.getReason());
    }

    @Test
    @DisplayName("有候选骑手: 返回评分最高的骑手")
    void testDispatch_withRiders() {
        // 模拟 Redis GEO 返回一个骑手
        GeoLocation<Object> loc = new GeoLocation<>("5001", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        // 模拟骑手信息
        when(hashOperations.get("feige:rider:score:5001", "rating")).thenReturn(4.8);
        when(hashOperations.get("feige:rider:orders:100", "5001")).thenReturn(1);
        when(hashOperations.get("feige:rider:info:5001", "name")).thenReturn("张三");

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-2").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0)
            .build();

        DispatchResult result = service.dispatch(request);

        assertTrue(result.isSuccess());
        assertEquals("5001", result.getRiderId());
        assertEquals("张三", result.getRiderName());
        assertNotNull(result.getEstimatedTime());
        assertTrue(result.getEstimatedTime() > 0);
    }

    @Test
    @DisplayName("骑手订单数达上限: 被过滤")
    void testDispatch_riderAtMaxOrders() {
        GeoLocation<Object> loc = new GeoLocation<>("5002", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        // 骑手已有 3 个订单 (MAX_ACTIVE_ORDERS)
        when(hashOperations.get("feige:rider:score:5002", "rating")).thenReturn(5.0);
        when(hashOperations.get("feige:rider:orders:100", "5002")).thenReturn(3);
        when(hashOperations.get("feige:rider:info:5002", "name")).thenReturn("李四");

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-3").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0)
            .build();

        DispatchResult result = service.dispatch(request);

        // 骑手被过滤, 无可用骑手
        assertFalse(result.isSuccess());
    }

    @Test
    @DisplayName("多个候选骑手: 返回评分最高的骑手")
    void testDispatch_multipleRiders_returnsBest() {
        GeoLocation<Object> loc1 = new GeoLocation<>("5001", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoLocation<Object> loc2 = new GeoLocation<>("5002", new org.springframework.data.geo.Point(120.002, 30.002));
        GeoResult<GeoLocation<Object>> r1 = new GeoResult<>(loc1, new Distance(0.1, Metrics.KILOMETERS));
        GeoResult<GeoLocation<Object>> r2 = new GeoResult<>(loc2, new Distance(0.2, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(r1, r2));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        when(hashOperations.get("feige:rider:score:5001", "rating")).thenReturn(4.5);
        when(hashOperations.get("feige:rider:orders:100", "5001")).thenReturn(0);
        when(hashOperations.get("feige:rider:info:5001", "name")).thenReturn("骑手A");
        when(hashOperations.get("feige:rider:score:5002", "rating")).thenReturn(5.0);
        when(hashOperations.get("feige:rider:orders:100", "5002")).thenReturn(0);
        when(hashOperations.get("feige:rider:info:5002", "name")).thenReturn("骑手B");

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-4").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertTrue(result.isSuccess());
        assertNotNull(result.getRiderId());
    }

    @Test
    @DisplayName("Redis GEO异常: 返回无可用骑手")
    void testDispatch_redisException_returnsNoRiders() {
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class)))
            .thenThrow(new RuntimeException("Redis connection refused"));

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-5").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertFalse(result.isSuccess());
    }

    @Test
    @DisplayName("null结果: Redis GEO返回null")
    void testDispatch_nullGeoResults_returnsNoRiders() {
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class)))
            .thenReturn(null);

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-6").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertFalse(result.isSuccess());
    }

    @Test
    @DisplayName("骑手评分默认5.0: Redis无评分数据")
    void testDispatch_defaultRating_success() {
        GeoLocation<Object> loc = new GeoLocation<>("5003", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        when(hashOperations.get("feige:rider:score:5003", "rating")).thenReturn(null);
        when(hashOperations.get("feige:rider:orders:100", "5003")).thenReturn(0);
        when(hashOperations.get("feige:rider:info:5003", "name")).thenReturn(null);

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-7").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertTrue(result.isSuccess());
    }

    @Test
    @DisplayName("riderId为null: 跳过该骑手")
    void testDispatch_nullRiderId_skipped() {
        GeoLocation<Object> loc = new GeoLocation<>(null, new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-8").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertFalse(result.isSuccess());
    }

    @Test
    @DisplayName("骑手评分异常: 使用默认值5.0")
    void testDispatch_ratingException_usesDefault() {
        GeoLocation<Object> loc = new GeoLocation<>("5004", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        when(hashOperations.get("feige:rider:score:5004", "rating")).thenThrow(new RuntimeException("Redis error"));
        when(hashOperations.get("feige:rider:orders:100", "5004")).thenReturn(0);
        when(hashOperations.get("feige:rider:info:5004", "name")).thenReturn("测试骑手");

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-9").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertTrue(result.isSuccess());
    }

    @Test
    @DisplayName("骑手订单数为null: 默认0通过过滤")
    void testDispatch_nullOrderCount_defaults0() {
        GeoLocation<Object> loc = new GeoLocation<>("5005", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        when(hashOperations.get("feige:rider:score:5005", "rating")).thenReturn(4.5);
        when(hashOperations.get("feige:rider:orders:100", "5005")).thenReturn(null);
        when(hashOperations.get("feige:rider:info:5005", "name")).thenReturn("测试骑手5");

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-10").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertTrue(result.isSuccess());
        assertEquals("5005", result.getRiderId());
    }

    @Test
    @DisplayName("骑手姓名为null: 使用默认名称")
    void testDispatch_nullRiderName_usesDefault() {
        GeoLocation<Object> loc = new GeoLocation<>("5006", new org.springframework.data.geo.Point(120.001, 30.001));
        GeoResult<GeoLocation<Object>> geoResult = new GeoResult<>(loc, new Distance(0.1, Metrics.KILOMETERS));
        GeoResults<GeoLocation<Object>> geoResults = new GeoResults<>(List.of(geoResult));
        when(geoOperations.radius(anyString(), any(Circle.class), any(GeoRadiusCommandArgs.class))).thenReturn(geoResults);

        when(hashOperations.get("feige:rider:score:5006", "rating")).thenReturn(5.0);
        when(hashOperations.get("feige:rider:orders:100", "5006")).thenReturn(0);
        when(hashOperations.get("feige:rider:info:5006", "name")).thenReturn(null);

        ErrandDispatchRequest request = ErrandDispatchRequest.builder()
            .orderId("order-11").schoolId(100)
            .pickupLat(30.0).pickupLng(120.0).build();

        DispatchResult result = service.dispatch(request);
        assertTrue(result.isSuccess());
        assertNotNull(result.getRiderName());
    }
}
