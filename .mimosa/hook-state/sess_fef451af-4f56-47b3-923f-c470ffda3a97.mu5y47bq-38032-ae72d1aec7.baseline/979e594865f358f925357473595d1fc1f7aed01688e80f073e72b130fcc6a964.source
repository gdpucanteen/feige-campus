package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.web.security.RateLimit;
import com.feige.web.service.AdminDashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 管理后台 - Dashboard 统计
 * 路径: /v1/admin/dashboard/**
 *
 * BUG-P1-10修复: 统计逻辑全部下沉到 AdminDashboardService，
 * Controller 仅负责接收请求和返回结果，不再直接操作 BaseMapper。
 * BUG-P3-1修复: Controller 中不含任何业务逻辑。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/dashboard")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-Dashboard", description = "Dashboard统计接口")
public class AdminDashboardController {

    private final AdminDashboardService adminDashboardService;

    @Operation(summary = "Dashboard统计数据")
    @GetMapping("/stats")
    @PreAuthorize("hasRole('ADMIN')")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "dashboard-stats")
    public CommonResult<Map<String, Object>> getDashboardStats() {
        return CommonResult.ok(adminDashboardService.getDashboardStats());
    }

    @Operation(summary = "Dashboard趋势数据")
    @GetMapping("/trend")
    @PreAuthorize("hasRole('ADMIN')")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "dashboard-trend")
    public CommonResult<Map<String, Object>> getDashboardTrend(
            @RequestParam(defaultValue = "7") int days) {
        return CommonResult.ok(adminDashboardService.getDashboardTrend(days));
    }

    @Operation(summary = "Dashboard板块分布")
    @GetMapping("/plate-distribution")
    @PreAuthorize("hasRole('ADMIN')")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "dashboard-plate")
    public CommonResult<List<Map<String, Object>>> getPlateDistribution() {
        return CommonResult.ok(adminDashboardService.getPlateDistribution());
    }
}
