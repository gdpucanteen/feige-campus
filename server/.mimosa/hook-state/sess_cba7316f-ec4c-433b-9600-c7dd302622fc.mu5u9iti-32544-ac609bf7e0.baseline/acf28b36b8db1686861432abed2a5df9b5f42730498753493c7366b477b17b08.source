package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.web.service.AdminDashboardService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * AdminDashboardController 单元测试
 * 覆盖: Dashboard统计数据/趋势数据/板块分布
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台-Dashboard控制器测试")
class AdminDashboardControllerTest {

    @Mock
    private AdminDashboardService adminDashboardService;

    @InjectMocks
    private AdminDashboardController controller;

    @Test
    @DisplayName("Dashboard统计-正常返回统计数据")
    void testGetDashboardStats_success() {
        Map<String, Object> stats = Map.of(
                "dau", 100,
                "todayPosts", 50,
                "todayComments", 200,
                "todayRevenue", 1500.50,
                "totalUsers", 5000,
                "totalPosts", 20000
        );
        when(adminDashboardService.getDashboardStats()).thenReturn(stats);

        CommonResult<Map<String, Object>> result = controller.getDashboardStats();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(100, result.getData().get("dau"));
        assertEquals(5000, result.getData().get("totalUsers"));
    }

    @Test
    @DisplayName("Dashboard统计-空数据应返回空Map")
    void testGetDashboardStats_emptyData() {
        when(adminDashboardService.getDashboardStats()).thenReturn(Map.of());

        CommonResult<Map<String, Object>> result = controller.getDashboardStats();

        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    @Test
    @DisplayName("Dashboard趋势-默认7天应返回趋势数据")
    void testGetDashboardTrend_defaultDays() {
        Map<String, Object> trend = Map.of(
                "dates", List.of("2024-01-01", "2024-01-02"),
                "posts", List.of(10, 20),
                "comments", List.of(5, 15),
                "newUsers", List.of(3, 7)
        );
        when(adminDashboardService.getDashboardTrend(7)).thenReturn(trend);

        CommonResult<Map<String, Object>> result = controller.getDashboardTrend(7);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(2, ((List<?>) result.getData().get("dates")).size());
    }

    @Test
    @DisplayName("Dashboard趋势-30天应返回趋势数据")
    void testGetDashboardTrend_30Days() {
        Map<String, Object> trend = Map.of("dates", List.of("day1", "day2", "day3"));
        when(adminDashboardService.getDashboardTrend(30)).thenReturn(trend);

        CommonResult<Map<String, Object>> result = controller.getDashboardTrend(30);

        assertEquals(200, result.getCode());
        assertEquals(3, ((List<?>) result.getData().get("dates")).size());
    }

    @Test
    @DisplayName("Dashboard趋势-1天应返回单日数据")
    void testGetDashboardTrend_oneDay() {
        Map<String, Object> trend = Map.of("dates", List.of("today"));
        when(adminDashboardService.getDashboardTrend(1)).thenReturn(trend);

        CommonResult<Map<String, Object>> result = controller.getDashboardTrend(1);

        assertEquals(200, result.getCode());
        assertEquals(1, ((List<?>) result.getData().get("dates")).size());
    }

    @Test
    @DisplayName("板块分布-正常返回分布数据")
    void testGetPlateDistribution_success() {
        List<Map<String, Object>> distribution = List.of(
                Map.of("plateId", "1", "count", 100, "plateName", "校园生活"),
                Map.of("plateId", "2", "count", 50, "plateName", "二手交易")
        );
        when(adminDashboardService.getPlateDistribution()).thenReturn(distribution);

        CommonResult<List<Map<String, Object>>> result = controller.getPlateDistribution();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(2, result.getData().size());
        assertEquals("校园生活", result.getData().get(0).get("plateName"));
    }

    @Test
    @DisplayName("板块分布-空数据应返回空列表")
    void testGetPlateDistribution_empty() {
        when(adminDashboardService.getPlateDistribution()).thenReturn(List.of());

        CommonResult<List<Map<String, Object>>> result = controller.getPlateDistribution();

        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    @Test
    @DisplayName("Dashboard统计-验证Service调用")
    void testGetDashboardStats_verifyServiceCall() {
        when(adminDashboardService.getDashboardStats()).thenReturn(Map.of("dau", 1));

        controller.getDashboardStats();

        verify(adminDashboardService, times(1)).getDashboardStats();
    }
}
