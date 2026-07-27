package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.result.CommonResult;
import com.feige.common.utils.PasswordUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.user.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 管理后台 - 系统监控 & AI Token & 工具
 * 路径: /v1/admin/monitor/**, /v1/admin/ai-token/**
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "管理后台-系统监控", description = "系统监控/AI Token/工具接口")
public class AdminMonitorController {

    private final UserService userService;
    private final AITokenService aiTokenService;
    private final PasswordEncoder passwordEncoder;

    // ============ 系统监控 ============

    @Operation(summary = "系统监控数据")
    @GetMapping("/v1/admin/monitor")
    public CommonResult<Map<String, Object>> getSystemMonitor() {
        Map<String, Object> monitor = new HashMap<>();
        Runtime runtime = Runtime.getRuntime();
        long maxMemory = runtime.maxMemory();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();
        double usedPercent = (double)(totalMemory - freeMemory) / maxMemory * 100;

        monitor.put("cpuUsage", getCpuUsage());
        monitor.put("memUsage", Math.round(usedPercent * 100) / 100.0);
        monitor.put("diskUsage", getDiskUsage());
        monitor.put("onlineUsers", getOnlineUserCount());
        monitor.put("jvmMaxMemory", maxMemory);
        monitor.put("jvmTotalMemory", totalMemory);
        monitor.put("jvmFreeMemory", freeMemory);
        return CommonResult.ok(monitor);
    }

    // ============ AI Token管理 ============

    @Operation(summary = "AI Token统计")
    @GetMapping("/v1/admin/ai-token/stats")
    public CommonResult<Map<String, Object>> getAITokenStats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("totalUsers", userService.count());
        stats.put("totalTokens", 0);
        stats.put("todayConsumed", 0);
        stats.put("todayRecharged", 0);
        // TODO(issue: #002): 接入AITokenService统计，当前返回默认值
        return CommonResult.ok(stats);
    }

    // ============ 密码迁移 ============

    /**
     * 密码BCrypt迁移 — 将旧系统明文密码迁移为BCrypt哈希
     *
     * 判断逻辑: BCrypt哈希以 $2a$/$2b$/$2y$ 开头，长度60字符
     * 非此格式的密码视为旧格式，使用BCrypt重新加密
     *
     * Bug Fix: 仅迁移明文密码，MD5格式的密码需在登录时渐进式迁移
     * — 对MD5密码直接BCrypt编码会导致用户无法登录（因为BCrypt(md5hash) != bcrypt(plaintext)）
     * — MD5密码应在AuthController登录流程中检测并渐进式迁移
     *
     * 注意: 此接口仅限管理员调用，且应在系统上线前执行一次
     */
    @Operation(summary = "迁移管理员密码为BCrypt格式")
    @PostMapping("/v1/admin/migrate-passwords")
    public CommonResult<Map<String, Object>> migratePasswords() {
        log.info("开始执行密码BCrypt迁移...");

        // 查询所有有密码的用户（userType >= 3 为管理员）
        var usersWithPassword = userService.list(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>()
                        .isNotNull(User::getPassword)
                        .ne(User::getPassword, "")
        );

        int migrated = 0;
        int skipped = 0;
        int md5Skipped = 0;
        int failed = 0;

        for (User user : usersWithPassword) {
            String currentPassword = user.getPassword();

            // 检查是否已经是BCrypt格式
            if (PasswordUtils.isBcryptHash(currentPassword)) {
                skipped++;
                continue;
            }

            // Bug Fix: 检测MD5格式并跳过 — MD5密码不能直接BCrypt编码
            if (PasswordUtils.isMd5Hash(currentPassword)) {
                md5Skipped++;
                log.warn("密码为MD5格式，跳过迁移（需登录时渐进式迁移）: userId={}", user.getUserId());
                continue;
            }

            try {
                // 将旧明文密码用BCrypt重新加密
                String bcryptHash = passwordEncoder.encode(currentPassword);
                user.setPassword(bcryptHash);
                user.setUpdateTime(java.time.LocalDateTime.now());
                userService.updateById(user);
                migrated++;
                log.info("密码迁移成功: userId={}", user.getUserId());
            } catch (Exception e) {
                failed++;
                log.error("密码迁移失败: userId={}, error={}", user.getUserId(), e.getMessage());
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("total", usersWithPassword.size());
        result.put("migrated", migrated);
        result.put("skipped (already BCrypt)", skipped);
        result.put("md5Skipped (needs login-time migration)", md5Skipped);
        result.put("failed", failed);

        log.info("密码BCrypt迁移完成: total={}, migrated={}, skipped={}, md5Skipped={}, failed={}",
                usersWithPassword.size(), migrated, skipped, md5Skipped, failed);
        return CommonResult.ok(result);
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
}
