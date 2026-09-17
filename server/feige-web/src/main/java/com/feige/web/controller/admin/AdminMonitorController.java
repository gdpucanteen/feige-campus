package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.service.AlertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 管理后台 - 系统监控 & AI Token & 工具
 * 路径: /v1/admin/monitor/**, /v1/admin/ai-token/**
 *
 * BUG-002修复: AI Token统计接入AITokenService，替代硬编码0
 * COMPAT-003修复: 密码迁移工具已下线（POST /v1/admin/migrate-passwords 已删除），如仍有旧格式密码残留需通过数据库脚本或要求用户重置密码处理
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-系统监控", description = "系统监控/AI Token/工具接口")
public class AdminMonitorController {

    private final UserService userService;
    private final AITokenService aiTokenService;
    private final AlertService alertService;

    // B10修复: 可配置告警阈值（线程安全，支持运行时修改）
    private final ConcurrentHashMap<String, Double> alertThresholds = new ConcurrentHashMap<>();

    // B-7修复: 使用有界线程池替代裸new Thread()，防止OOM和线程泄漏
    private final ExecutorService alertExecutor = new ThreadPoolExecutor(
            1, 2, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(10),
            new ThreadPoolExecutor.CallerRunsPolicy()
    );
    private static final double DEFAULT_CPU_WARN = 70.0;
    private static final double DEFAULT_CPU_CRITICAL = 90.0;
    private static final double DEFAULT_MEM_WARN = 75.0;
    private static final double DEFAULT_MEM_CRITICAL = 90.0;
    private static final double DEFAULT_DISK_WARN = 80.0;
    private static final double DEFAULT_DISK_CRITICAL = 95.0;

    // ============ 系统监控 ============

    @Operation(summary = "系统监控数据")
    @GetMapping("/monitor")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Map<String, Object>> getSystemMonitor() {
        Map<String, Object> monitor = new HashMap<>();
        Runtime runtime = Runtime.getRuntime();
        long maxMemory = runtime.maxMemory();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();
        double usedPercent = (double)(totalMemory - freeMemory) / maxMemory * 100;

        double cpuUsage = getCpuUsage();
        double memUsage = Math.round(usedPercent * 100) / 100.0;
        double diskUsage = getDiskUsage();

        monitor.put("cpuUsage", cpuUsage);
        monitor.put("memUsage", memUsage);
        monitor.put("diskUsage", diskUsage);
        monitor.put("onlineUsers", getOnlineUserCount());
        monitor.put("jvmMaxMemory", maxMemory);
        monitor.put("jvmTotalMemory", totalMemory);
        monitor.put("jvmFreeMemory", freeMemory);

        Map<String, Object> thresholds = getThresholdsMap();
        monitor.put("thresholds", thresholds);
        Map<String, Object> alerts = getAlertStatusMap(cpuUsage, memUsage, diskUsage);
        monitor.put("alerts", alerts);

        // B-7: 告警渠道对接 — 当检测到critical级别时发送钉钉告警
        if ("critical".equals(alerts.get("overall"))) {
            sendCriticalAlerts(cpuUsage, memUsage, diskUsage, thresholds, monitor);
        }

        return CommonResult.ok(monitor);
    }

    // B10修复: 获取/设置告警阈值
    @Operation(summary = "获取告警阈值配置")
    @GetMapping("/monitor/thresholds")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Map<String, Object>> getAlertThresholds() {
        return CommonResult.ok(getThresholdsMap());
    }

    @Operation(summary = "更新告警阈值配置")
    @PutMapping("/monitor/thresholds")
    @PreAuthorize("hasRole('ADMIN')")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-update-thresholds")
    public CommonResult<Map<String, Object>> updateAlertThresholds(@RequestBody Map<String, Double> thresholds) {
        if (thresholds.containsKey("cpuWarn")) {
            double v = thresholds.get("cpuWarn");
            if (v > 0 && v < 100) alertThresholds.put("cpuWarn", v);
        }
        if (thresholds.containsKey("cpuCritical")) {
            double v = thresholds.get("cpuCritical");
            if (v > 0 && v <= 100) alertThresholds.put("cpuCritical", v);
        }
        if (thresholds.containsKey("memWarn")) {
            double v = thresholds.get("memWarn");
            if (v > 0 && v < 100) alertThresholds.put("memWarn", v);
        }
        if (thresholds.containsKey("memCritical")) {
            double v = thresholds.get("memCritical");
            if (v > 0 && v <= 100) alertThresholds.put("memCritical", v);
        }
        if (thresholds.containsKey("diskWarn")) {
            double v = thresholds.get("diskWarn");
            if (v > 0 && v < 100) alertThresholds.put("diskWarn", v);
        }
        if (thresholds.containsKey("diskCritical")) {
            double v = thresholds.get("diskCritical");
            if (v > 0 && v <= 100) alertThresholds.put("diskCritical", v);
        }
        log.info("告警阈值已更新: {}", alertThresholds);
        return CommonResult.ok(getThresholdsMap());
    }

    private Map<String, Object> getThresholdsMap() {
        Map<String, Object> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", alertThresholds.getOrDefault("cpuWarn", DEFAULT_CPU_WARN));
        thresholds.put("cpuCritical", alertThresholds.getOrDefault("cpuCritical", DEFAULT_CPU_CRITICAL));
        thresholds.put("memWarn", alertThresholds.getOrDefault("memWarn", DEFAULT_MEM_WARN));
        thresholds.put("memCritical", alertThresholds.getOrDefault("memCritical", DEFAULT_MEM_CRITICAL));
        thresholds.put("diskWarn", alertThresholds.getOrDefault("diskWarn", DEFAULT_DISK_WARN));
        thresholds.put("diskCritical", alertThresholds.getOrDefault("diskCritical", DEFAULT_DISK_CRITICAL));
        return thresholds;
    }

    private Map<String, Object> getAlertStatusMap(double cpuUsage, double memUsage, double diskUsage) {
        Map<String, Object> alerts = new HashMap<>();
        alerts.put("cpu", getAlertLevel(cpuUsage, "cpu"));
        alerts.put("memory", getAlertLevel(memUsage, "mem"));
        alerts.put("disk", getAlertLevel(diskUsage, "disk"));
        boolean hasCritical = "critical".equals(alerts.get("cpu")) ||
                "critical".equals(alerts.get("memory")) ||
                "critical".equals(alerts.get("disk"));
        boolean hasWarning = "warning".equals(alerts.get("cpu")) ||
                "warning".equals(alerts.get("memory")) ||
                "warning".equals(alerts.get("disk"));
        alerts.put("overall", hasCritical ? "critical" : (hasWarning ? "warning" : "normal"));
        return alerts;
    }

    private String getAlertLevel(double value, String prefix) {
        double warn = alertThresholds.getOrDefault(prefix + "Warn", prefix.equals("cpu") ? DEFAULT_CPU_WARN :
                prefix.equals("mem") ? DEFAULT_MEM_WARN : DEFAULT_DISK_WARN);
        double critical = alertThresholds.getOrDefault(prefix + "Critical", prefix.equals("cpu") ? DEFAULT_CPU_CRITICAL :
                prefix.equals("mem") ? DEFAULT_MEM_CRITICAL : DEFAULT_DISK_CRITICAL);
        if (value >= critical) return "critical";
        if (value >= warn) return "warning";
        return "normal";
    }

    // ============ AI Token管理 ============

    /**
     * AI Token统计
     * BUG-002修复: 接入AITokenService查询真实统计数据，替代硬编码0
     */
    @Operation(summary = "AI Token统计")
    @GetMapping("/ai-token/stats")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Map<String, Object>> getAITokenStats() {
        // BUG-P2-43修复: Controller 不再直接操作 Mapper，统计逻辑下沉到 Service 层
        return CommonResult.ok(aiTokenService.getStats());
    }

    /**
     * 管理端按用户 AI 用量分页查询
     * 租户过滤: 非超管强制按 JWT schoolId（bbs_ai_token 无 school_id，由 Service 经 User 表解析）；
     * 超管可用 schoolId 参数过滤或查看全量。
     */
    @Operation(summary = "按用户AI用量(管理)", description = "分页返回各用户AI积分余额/累计充值/累计消费，支持 userId/昵称模糊搜索")
    @GetMapping("/ai-token/usage")
    public CommonResult<com.feige.common.result.PageResult<java.util.Map<String, Object>>> getAITokenUsage(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer schoolId) {
        Integer effectiveSchoolId;
        if (com.feige.common.security.SecurityUtils.isSuperAdmin()) {
            effectiveSchoolId = schoolId;
        } else {
            Long jwtSchoolId = com.feige.common.security.SecurityUtils.getCurrentSchoolId();
            // 保持 Integer 类型，避免三元提升为 int 时对 schoolId 拆箱 NPE（JWT 无 schoolId 且未传参）
            effectiveSchoolId = jwtSchoolId != null ? Integer.valueOf(jwtSchoolId.intValue()) : schoolId;
        }
        var p = aiTokenService.pageUserUsage(page, pageSize, keyword, effectiveSchoolId);
        return CommonResult.ok(com.feige.common.result.PageResult.from(p));
    }

    // ============ 私有辅助方法 ============

    private double getCpuUsage() {
        try {
            java.lang.management.OperatingSystemMXBean osBean =
                    java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (osBean instanceof com.sun.management.OperatingSystemMXBean sunOsBean) {
                return Math.round(sunOsBean.getProcessCpuLoad() * 10000) / 100.0;
            }
        } catch (Exception e) {
            log.warn("获取CPU使用率失败: {}", e.getMessage());
        }
        return 0;
    }

    private double getDiskUsage() {
        try {
            java.io.File disk = new java.io.File(".");
            long totalSpace = disk.getTotalSpace();
            long freeSpace = disk.getFreeSpace();
            if (totalSpace > 0) {
                return Math.round((double)(totalSpace - freeSpace) / totalSpace * 10000) / 100.0;
            }
        } catch (Exception e) {
            log.warn("获取磁盘使用率失败: {}", e.getMessage());
        }
        return 0;
    }

    private long getOnlineUserCount() {
        // 最近30分钟有登录记录的用户视为在线
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(30);
        return userService.count(new LambdaQueryWrapper<User>()
                .ge(User::getLastLoginTime, threshold));
    }

    /**
     * B-7: 发送critical级别告警到钉钉Webhook
     * 异步发送，不阻塞监控接口返回
     */
    private void sendCriticalAlerts(double cpuUsage, double memUsage, double diskUsage,
                                     Map<String, Object> thresholds, Map<String, Object> monitorData) {
        // B-7修复: 使用有界线程池异步发送告警，不阻塞监控接口
        alertExecutor.submit(() -> {
            try {
                double cpuCritical = ((Number) thresholds.get("cpuCritical")).doubleValue();
                double memCritical = ((Number) thresholds.get("memCritical")).doubleValue();
                double diskCritical = ((Number) thresholds.get("diskCritical")).doubleValue();

                if (cpuUsage >= cpuCritical) {
                    alertService.sendAlert("cpu", "critical", cpuUsage, cpuCritical, monitorData);
                }
                if (memUsage >= memCritical) {
                    alertService.sendAlert("memory", "critical", memUsage, memCritical, monitorData);
                }
                if (diskUsage >= diskCritical) {
                    alertService.sendAlert("disk", "critical", diskUsage, diskCritical, monitorData);
                }
            } catch (Exception e) {
                log.warn("发送告警失败(不影响主流程): {}", e.getMessage());
            }
        });
    }

    /**
     * B-7修复: 应用关闭时优雅释放告警线程池资源
     */
    @jakarta.annotation.PreDestroy
    public void destroy() {
        log.info("AdminMonitor告警线程池正在关闭...");
        alertExecutor.shutdown();
        try {
            if (!alertExecutor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                alertExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            alertExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("AdminMonitor告警线程池已关闭");
    }
}
