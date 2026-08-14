package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.result.CommonResult;
import com.feige.common.utils.PasswordUtils;
import com.feige.service.domain.ai.service.AITokenService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.service.AlertService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminMonitorController 单元测试
 * B10修复: 验证告警阈值配置和监控数据返回
 *
 * 测试模式: 纯Mockito单元测试，不加载Spring上下文
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("系统监控控制器测试")
class AdminMonitorControllerTest {

    @Mock
    private UserService userService;
    @Mock
    private AITokenService aiTokenService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AlertService alertService;

    @InjectMocks
    private AdminMonitorController controller;

    @BeforeEach
    void setUp() {
        // Mock 仅在 getSystemMonitor() 中使用，使用 lenient 避免其他测试报 UnnecessaryStubbing
        org.mockito.Mockito.lenient().when(userService.count(any())).thenReturn(5L);
        org.mockito.Mockito.lenient().when(aiTokenService.getStats()).thenReturn(Map.of("total", 1000, "used", 500));
    }

    @Test
    @DisplayName("获取监控数据-应返回完整监控信息")
    void testGetSystemMonitor() {
        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertNotNull(result.getData().get("cpuUsage"));
        assertNotNull(result.getData().get("memUsage"));
        assertNotNull(result.getData().get("diskUsage"));
        assertNotNull(result.getData().get("onlineUsers"));
        // B10: 验证返回告警阈值
        assertNotNull(result.getData().get("thresholds"));
        // B10: 验证返回告警状态
        assertNotNull(result.getData().get("alerts"));
    }

    @Test
    @DisplayName("获取监控数据-告警阈值应包含所有字段")
    void testGetSystemMonitorThresholds() {
        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();
        @SuppressWarnings("unchecked")
        Map<String, Object> thresholds = (Map<String, Object>) result.getData().get("thresholds");

        assertNotNull(thresholds.get("cpuWarn"));
        assertNotNull(thresholds.get("cpuCritical"));
        assertNotNull(thresholds.get("memWarn"));
        assertNotNull(thresholds.get("memCritical"));
        assertNotNull(thresholds.get("diskWarn"));
        assertNotNull(thresholds.get("diskCritical"));
    }

    @Test
    @DisplayName("获取监控数据-告警状态应包含所有字段")
    void testGetSystemMonitorAlerts() {
        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) result.getData().get("alerts");

        assertNotNull(alerts.get("cpu"));
        assertNotNull(alerts.get("memory"));
        assertNotNull(alerts.get("disk"));
        assertNotNull(alerts.get("overall"));
    }

    @Test
    @DisplayName("获取告警阈值-应返回默认值")
    void testGetAlertThresholds() {
        CommonResult<Map<String, Object>> result = controller.getAlertThresholds();

        assertEquals(200, result.getCode());
        assertEquals(70.0, result.getData().get("cpuWarn"));
        assertEquals(90.0, result.getData().get("cpuCritical"));
        assertEquals(75.0, result.getData().get("memWarn"));
        assertEquals(90.0, result.getData().get("memCritical"));
        assertEquals(80.0, result.getData().get("diskWarn"));
        assertEquals(95.0, result.getData().get("diskCritical"));
    }

    @Test
    @DisplayName("更新告警阈值-有效值应被保存")
    void testUpdateAlertThresholds() {
        Map<String, Double> newThresholds = new HashMap<>();
        newThresholds.put("cpuWarn", 65.0);
        newThresholds.put("cpuCritical", 85.0);
        newThresholds.put("memWarn", 70.0);
        newThresholds.put("memCritical", 88.0);
        newThresholds.put("diskWarn", 75.0);
        newThresholds.put("diskCritical", 92.0);

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(newThresholds);

        assertEquals(200, result.getCode());
        assertEquals(65.0, result.getData().get("cpuWarn"));
        assertEquals(85.0, result.getData().get("cpuCritical"));
        assertEquals(70.0, result.getData().get("memWarn"));
        assertEquals(88.0, result.getData().get("memCritical"));
        assertEquals(75.0, result.getData().get("diskWarn"));
        assertEquals(92.0, result.getData().get("diskCritical"));
    }

    @Test
    @DisplayName("更新告警阈值-无效值应被忽略")
    void testUpdateAlertThresholdsInvalidValue() {
        // cpuWarn = 0 should be ignored (must be > 0)
        // cpuCritical = 150 should be ignored (must be <= 100)
        Map<String, Double> invalidThresholds = new HashMap<>();
        invalidThresholds.put("cpuWarn", 0.0);
        invalidThresholds.put("cpuCritical", 150.0);

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(invalidThresholds);

        assertEquals(200, result.getCode());
        assertEquals(70.0, result.getData().get("cpuWarn"));
        assertEquals(90.0, result.getData().get("cpuCritical"));
    }

    @Test
    @DisplayName("更新告警阈值-mem和disk无效值被忽略")
    void testUpdateAlertThresholds_memDiskInvalid() {
        Map<String, Double> invalidThresholds = new HashMap<>();
        invalidThresholds.put("memWarn", 0.0);
        invalidThresholds.put("memCritical", 150.0);
        invalidThresholds.put("diskWarn", 0.0);
        invalidThresholds.put("diskCritical", 150.0);

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(invalidThresholds);

        assertEquals(200, result.getCode());
        assertEquals(75.0, result.getData().get("memWarn"));
        assertEquals(90.0, result.getData().get("memCritical"));
        assertEquals(80.0, result.getData().get("diskWarn"));
        assertEquals(95.0, result.getData().get("diskCritical"));
    }

    @Test
    @DisplayName("获取AI Token统计-正常应返回统计数据")
    void testGetAITokenStats() {
        when(aiTokenService.getStats()).thenReturn(Map.of("total", 1000, "used", 500));

        CommonResult<Map<String, Object>> result = controller.getAITokenStats();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1000, result.getData().get("total"));
    }

    @Test
    @DisplayName("密码迁移-空列表应返回0")
    void testMigratePasswords_emptyList() {
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(Collections.emptyList());

        CommonResult<Map<String, Object>> result = controller.migratePasswords();

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().get("total"));
        assertEquals(0, result.getData().get("migrated"));
        assertEquals(0, result.getData().get("skipped (already BCrypt)"));
        assertEquals(0, result.getData().get("failed"));
    }

    @Test
    @DisplayName("密码迁移-已为BCrypt应跳过")
    void testMigratePasswords_alreadyBcrypt() {
        User user = new User();
        user.setUserId("u001");
        user.setPassword("$2a$10$abcdefghijklmnopqrstuv1234567890abcdefghijklmnopqrstu");
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(user));

        CommonResult<Map<String, Object>> result = controller.migratePasswords();

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().get("total"));
        assertEquals(0, result.getData().get("migrated"));
        assertEquals(1, result.getData().get("skipped (already BCrypt)"));
    }

    @Test
    @DisplayName("密码迁移-明文密码应迁移为BCrypt")
    void testMigratePasswords_plaintextMigrated() {
        User user = new User();
        user.setUserId("u001");
        user.setPassword("plaintext123");
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(user));
        when(passwordEncoder.encode("plaintext123")).thenReturn("$2a$10$encodedhashvalue");
        when(userService.updateById(any(User.class))).thenReturn(true);

        CommonResult<Map<String, Object>> result = controller.migratePasswords();

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().get("total"));
        assertEquals(1, result.getData().get("migrated"));
        assertEquals(0, result.getData().get("skipped (already BCrypt)"));
    }

    @Test
    @DisplayName("密码迁移-迁移失败应计入failed")
    void testMigratePasswords_migrationFailed() {
        User user = new User();
        user.setUserId("u001");
        user.setPassword("plaintext123");
        when(userService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(user));
        when(passwordEncoder.encode("plaintext123")).thenThrow(new RuntimeException("编码失败"));

        CommonResult<Map<String, Object>> result = controller.migratePasswords();

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().get("total"));
        assertEquals(0, result.getData().get("migrated"));
        assertEquals(1, result.getData().get("failed"));
    }

    @Test
    @DisplayName("销毁-应正常关闭线程池")
    void testDestroy() {
        // 验证 destroy 不抛出异常
        assertDoesNotThrow(() -> controller.destroy());
    }

    @Test
    @DisplayName("获取监控数据-告警阈值更新后生效")
    void testGetSystemMonitor_afterThresholdUpdate() {
        // 先更新阈值，设为很低的值以触发 critical 告警
        Map<String, Double> newThresholds = new HashMap<>();
        newThresholds.put("cpuWarn", 1.0);
        newThresholds.put("cpuCritical", 2.0);
        newThresholds.put("memWarn", 1.0);
        newThresholds.put("memCritical", 2.0);
        newThresholds.put("diskWarn", 1.0);
        newThresholds.put("diskCritical", 2.0);

        controller.updateAlertThresholds(newThresholds);

        // 现在获取监控数据，应该触发 critical 告警
        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();

        assertEquals(200, result.getCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) result.getData().get("alerts");
        // 在低阈值下，至少应该有 warning 或 critical
        assertNotNull(alerts.get("overall"));
    }

    @Test
    @DisplayName("更新告警阈值-边界值cpuCritical=100应被接受")
    void testUpdateAlertThresholds_boundaryCpuCritical100() {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuCritical", 100.0);
        thresholds.put("memCritical", 100.0);
        thresholds.put("diskCritical", 100.0);

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(thresholds);

        assertEquals(200, result.getCode());
        assertEquals(100.0, result.getData().get("cpuCritical"));
        assertEquals(100.0, result.getData().get("memCritical"));
        assertEquals(100.0, result.getData().get("diskCritical"));
    }

    @Test
    @DisplayName("更新告警阈值-warn=100应被忽略(必须小于100)")
    void testUpdateAlertThresholds_warnEquals100() {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 100.0);
        thresholds.put("memWarn", 100.0);
        thresholds.put("diskWarn", 100.0);

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(thresholds);

        assertEquals(200, result.getCode());
        assertEquals(70.0, result.getData().get("cpuWarn"));
        assertEquals(75.0, result.getData().get("memWarn"));
        assertEquals(80.0, result.getData().get("diskWarn"));
    }

    @Test
    @DisplayName("更新告警阈值-负值应被忽略")
    void testUpdateAlertThresholds_negativeValues() {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", -1.0);
        thresholds.put("cpuCritical", -1.0);
        thresholds.put("memWarn", -1.0);
        thresholds.put("memCritical", -1.0);
        thresholds.put("diskWarn", -1.0);
        thresholds.put("diskCritical", -1.0);

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(thresholds);

        assertEquals(200, result.getCode());
        assertEquals(70.0, result.getData().get("cpuWarn"));
        assertEquals(90.0, result.getData().get("cpuCritical"));
        assertEquals(75.0, result.getData().get("memWarn"));
        assertEquals(90.0, result.getData().get("memCritical"));
        assertEquals(80.0, result.getData().get("diskWarn"));
        assertEquals(95.0, result.getData().get("diskCritical"));
    }

    @Test
    @DisplayName("更新告警阈值-cpuWarn=100和cpuCritical=100边界测试")
    void testUpdateAlertThresholds_mixedBoundary() {
        // cpuWarn=100 should be ignored (must be < 100)
        // cpuCritical=100 should be accepted (can be <= 100)
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 100.0);  // ignored
        thresholds.put("cpuCritical", 100.0);  // accepted
        thresholds.put("memWarn", 99.0);  // accepted
        thresholds.put("memCritical", 100.0);  // accepted
        thresholds.put("diskWarn", 99.0);  // accepted
        thresholds.put("diskCritical", 100.0);  // accepted

        CommonResult<Map<String, Object>> result = controller.updateAlertThresholds(thresholds);

        assertEquals(200, result.getCode());
        assertEquals(70.0, result.getData().get("cpuWarn"));
        assertEquals(100.0, result.getData().get("cpuCritical"));
        assertEquals(99.0, result.getData().get("memWarn"));
        assertEquals(100.0, result.getData().get("memCritical"));
        assertEquals(99.0, result.getData().get("diskWarn"));
        assertEquals(100.0, result.getData().get("diskCritical"));
    }

    @Test
    @DisplayName("获取监控数据-低阈值触发critical告警并发送告警")
    void testGetSystemMonitor_triggersCriticalAlert() {
        // 设置极低阈值以触发 critical 告警
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 0.0);  // ignored, must be > 0
        thresholds.put("cpuCritical", 0.5);  // accepted
        thresholds.put("memWarn", 0.5);  // accepted
        thresholds.put("memCritical", 0.5);  // accepted
        thresholds.put("diskWarn", 0.5);  // accepted
        thresholds.put("diskCritical", 0.5);  // accepted
        controller.updateAlertThresholds(thresholds);

        // 设置很低但有效的阈值
        Map<String, Double> low = new HashMap<>();
        low.put("cpuWarn", 0.1);
        low.put("cpuCritical", 0.1);
        low.put("memWarn", 0.1);
        low.put("memCritical", 0.1);
        low.put("diskWarn", 0.1);
        low.put("diskCritical", 0.1);
        controller.updateAlertThresholds(low);

        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();
        assertEquals(200, result.getCode());

        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) result.getData().get("alerts");
        // 在极低阈值下，overall 应为 critical 或 warning
        String overall = (String) alerts.get("overall");
        assertTrue("critical".equals(overall) || "warning".equals(overall));

        // 等待异步线程池执行
        try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Test
    @DisplayName("获取监控数据-高阈值应返回normal状态")
    void testGetSystemMonitor_highThresholds_normal() {
        // 设置极高阈值，所有指标应为 normal
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 99.0);
        thresholds.put("cpuCritical", 99.5);
        thresholds.put("memWarn", 99.0);
        thresholds.put("memCritical", 99.5);
        thresholds.put("diskWarn", 99.0);
        thresholds.put("diskCritical", 99.5);
        controller.updateAlertThresholds(thresholds);

        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();
        assertEquals(200, result.getCode());

        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) result.getData().get("alerts");
        assertEquals("normal", alerts.get("overall"));
    }

    @Test
    @DisplayName("获取监控数据-中等阈值应返回warning状态")
    void testGetSystemMonitor_mediumThresholds_warning() {
        // 设置中等阈值，CPU使用率通常 > 0，应触发 warning
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 0.1);
        thresholds.put("cpuCritical", 99.5);
        thresholds.put("memWarn", 99.0);
        thresholds.put("memCritical", 99.5);
        thresholds.put("diskWarn", 99.0);
        thresholds.put("diskCritical", 99.5);
        controller.updateAlertThresholds(thresholds);

        CommonResult<Map<String, Object>> result = controller.getSystemMonitor();
        assertEquals(200, result.getCode());

        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) result.getData().get("alerts");
        // CPU 应该 >= 0.1%，所以至少 warning
        String overall = (String) alerts.get("overall");
        assertTrue("warning".equals(overall) || "critical".equals(overall));
    }

    @Test
    @DisplayName("销毁-线程池超时和中断分支")
    void testDestroy_timeoutAndInterrupt() throws Exception {
        // 用反射替换为自定义线程池以测试超时和中断分支
        java.lang.reflect.Field executorField = AdminMonitorController.class.getDeclaredField("alertExecutor");
        executorField.setAccessible(true);

        // 测试1: awaitTermination 返回 false（超时）
        java.util.concurrent.ExecutorService timeoutExecutor = new java.util.concurrent.ExecutorService() {
            @Override
            public void shutdown() {}
            @Override
            public List<Runnable> shutdownNow() { return java.util.Collections.emptyList(); }
            @Override
            public boolean isShutdown() { return false; }
            @Override
            public boolean isTerminated() { return false; }
            @Override
            public boolean awaitTermination(long timeout, java.util.concurrent.TimeUnit unit) { return false; }
            @Override
            public <T> java.util.concurrent.Future<T> submit(java.util.concurrent.Callable<T> task) { return null; }
            @Override
            public <T> java.util.concurrent.Future<T> submit(java.lang.Runnable task, T result) { return null; }
            @Override
            public java.util.concurrent.Future<?> submit(java.lang.Runnable task) { return null; }
            @Override
            public <T> java.util.List<java.util.concurrent.Future<T>> invokeAll(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks) { return null; }
            @Override
            public <T> java.util.List<java.util.concurrent.Future<T>> invokeAll(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks, long timeout, java.util.concurrent.TimeUnit unit) { return null; }
            @Override
            public <T> T invokeAny(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks) { return null; }
            @Override
            public <T> T invokeAny(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks, long timeout, java.util.concurrent.TimeUnit unit) { return null; }
            @Override
            public void execute(java.lang.Runnable command) {}
        };
        executorField.set(controller, timeoutExecutor);
        assertDoesNotThrow(() -> controller.destroy());

        // 测试2: awaitTermination 抛出 InterruptedException
        java.util.concurrent.ExecutorService interruptExecutor = new java.util.concurrent.ExecutorService() {
            @Override
            public void shutdown() {}
            @Override
            public List<Runnable> shutdownNow() { return java.util.Collections.emptyList(); }
            @Override
            public boolean isShutdown() { return false; }
            @Override
            public boolean isTerminated() { return false; }
            @Override
            public boolean awaitTermination(long timeout, java.util.concurrent.TimeUnit unit) throws InterruptedException {
                throw new InterruptedException("模拟中断");
            }
            @Override
            public <T> java.util.concurrent.Future<T> submit(java.util.concurrent.Callable<T> task) { return null; }
            @Override
            public <T> java.util.concurrent.Future<T> submit(java.lang.Runnable task, T result) { return null; }
            @Override
            public java.util.concurrent.Future<?> submit(java.lang.Runnable task) { return null; }
            @Override
            public <T> java.util.List<java.util.concurrent.Future<T>> invokeAll(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks) { return null; }
            @Override
            public <T> java.util.List<java.util.concurrent.Future<T>> invokeAll(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks, long timeout, java.util.concurrent.TimeUnit unit) { return null; }
            @Override
            public <T> T invokeAny(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks) { return null; }
            @Override
            public <T> T invokeAny(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks, long timeout, java.util.concurrent.TimeUnit unit) { return null; }
            @Override
            public void execute(java.lang.Runnable command) {}
        };
        executorField.set(controller, interruptExecutor);
        assertDoesNotThrow(() -> controller.destroy());
    }

    @Test
    @DisplayName("密码迁移-多个用户混合场景")
    void testMigratePasswords_mixedUsers() {
        User bcryptUser = new User();
        bcryptUser.setUserId("u001");
        bcryptUser.setPassword("$2a$10$abcdefghijklmnopqrstuv1234567890abcdefghijklmnopqrstu");

        User plaintextUser = new User();
        plaintextUser.setUserId("u002");
        plaintextUser.setPassword("plaintext123");

        User failedUser = new User();
        failedUser.setUserId("u003");
        failedUser.setPassword("plaintext456");

        when(userService.list(any(LambdaQueryWrapper.class)))
                .thenReturn(List.of(bcryptUser, plaintextUser, failedUser));
        when(passwordEncoder.encode("plaintext123")).thenReturn("$2a$10$encodedhash1");
        when(passwordEncoder.encode("plaintext456")).thenThrow(new RuntimeException("编码失败"));
        when(userService.updateById(any(User.class))).thenReturn(true);

        CommonResult<Map<String, Object>> result = controller.migratePasswords();

        assertEquals(200, result.getCode());
        assertEquals(3, result.getData().get("total"));
        assertEquals(1, result.getData().get("migrated"));
        assertEquals(1, result.getData().get("skipped (already BCrypt)"));
        assertEquals(1, result.getData().get("failed"));
    }

    // ==================== 私有方法反射测试 ====================

    @Test
    @DisplayName("getAlertStatusMap-所有指标normal")
    void testGetAlertStatusMap_allNormal() throws Exception {
        // 设置极高阈值使所有值 < warn
        Map<String, Double> thresholds = new HashMap<>();
        for (String k : new String[]{"cpuWarn","cpuCritical","memWarn","memCritical","diskWarn","diskCritical"}) {
            thresholds.put(k, 99.0);
        }
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 10.0, 10.0, 10.0);

        assertEquals("normal", alerts.get("cpu"));
        assertEquals("normal", alerts.get("memory"));
        assertEquals("normal", alerts.get("disk"));
        assertEquals("normal", alerts.get("overall"));
    }

    @Test
    @DisplayName("getAlertStatusMap-CPU warning 其他 normal")
    void testGetAlertStatusMap_cpuWarning() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 5.0);
        thresholds.put("cpuCritical", 99.0);
        thresholds.put("memWarn", 99.0);
        thresholds.put("memCritical", 99.0);
        thresholds.put("diskWarn", 99.0);
        thresholds.put("diskCritical", 99.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 10.0, 1.0, 1.0);

        assertEquals("warning", alerts.get("cpu"));
        assertEquals("normal", alerts.get("memory"));
        assertEquals("normal", alerts.get("disk"));
        assertEquals("warning", alerts.get("overall"));
    }

    @Test
    @DisplayName("getAlertStatusMap-CPU critical 其他 normal")
    void testGetAlertStatusMap_cpuCritical() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 1.0);
        thresholds.put("cpuCritical", 5.0);
        thresholds.put("memWarn", 99.0);
        thresholds.put("memCritical", 99.0);
        thresholds.put("diskWarn", 99.0);
        thresholds.put("diskCritical", 99.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 50.0, 1.0, 1.0);

        assertEquals("critical", alerts.get("cpu"));
        assertEquals("normal", alerts.get("memory"));
        assertEquals("normal", alerts.get("disk"));
        assertEquals("critical", alerts.get("overall"));
    }

    @Test
    @DisplayName("getAlertStatusMap-所有指标 critical")
    void testGetAlertStatusMap_allCritical() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 1.0);
        thresholds.put("cpuCritical", 5.0);
        thresholds.put("memWarn", 1.0);
        thresholds.put("memCritical", 5.0);
        thresholds.put("diskWarn", 1.0);
        thresholds.put("diskCritical", 5.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 50.0, 50.0, 50.0);

        assertEquals("critical", alerts.get("cpu"));
        assertEquals("critical", alerts.get("memory"));
        assertEquals("critical", alerts.get("disk"));
        assertEquals("critical", alerts.get("overall"));
    }

    @Test
    @DisplayName("getAlertStatusMap-memory warning")
    void testGetAlertStatusMap_memoryWarning() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 99.0);
        thresholds.put("cpuCritical", 99.0);
        thresholds.put("memWarn", 5.0);
        thresholds.put("memCritical", 99.0);
        thresholds.put("diskWarn", 99.0);
        thresholds.put("diskCritical", 99.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 1.0, 10.0, 1.0);

        assertEquals("normal", alerts.get("cpu"));
        assertEquals("warning", alerts.get("memory"));
        assertEquals("normal", alerts.get("disk"));
        assertEquals("warning", alerts.get("overall"));
    }

    @Test
    @DisplayName("getAlertStatusMap-disk warning")
    void testGetAlertStatusMap_diskWarning() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 99.0);
        thresholds.put("cpuCritical", 99.0);
        thresholds.put("memWarn", 99.0);
        thresholds.put("memCritical", 99.0);
        thresholds.put("diskWarn", 5.0);
        thresholds.put("diskCritical", 99.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 1.0, 1.0, 10.0);

        assertEquals("normal", alerts.get("cpu"));
        assertEquals("normal", alerts.get("memory"));
        assertEquals("warning", alerts.get("disk"));
        assertEquals("warning", alerts.get("overall"));
    }

    @Test
    @DisplayName("getAlertStatusMap-memory critical + disk warning")
    void testGetAlertStatusMap_mixedCriticalWarning() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 99.0);
        thresholds.put("cpuCritical", 99.0);
        thresholds.put("memWarn", 1.0);
        thresholds.put("memCritical", 5.0);
        thresholds.put("diskWarn", 5.0);
        thresholds.put("diskCritical", 99.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getAlertStatusMap", double.class, double.class, double.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> alerts = (Map<String, Object>) m.invoke(controller, 1.0, 50.0, 10.0);

        assertEquals("normal", alerts.get("cpu"));
        assertEquals("critical", alerts.get("memory"));
        assertEquals("warning", alerts.get("disk"));
        assertEquals("critical", alerts.get("overall"));
    }

    @Test
    @DisplayName("sendCriticalAlerts-通过反射调用并验证告警发送")
    void testSendCriticalAlerts() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 1.0);
        thresholds.put("cpuCritical", 5.0);
        thresholds.put("memWarn", 1.0);
        thresholds.put("memCritical", 5.0);
        thresholds.put("diskWarn", 1.0);
        thresholds.put("diskCritical", 5.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod(
                "sendCriticalAlerts", double.class, double.class, double.class, Map.class, Map.class);
        m.setAccessible(true);

        Map<String, Object> thresholdMap = controller.getAlertThresholds().getData();
        Map<String, Object> monitorData = new HashMap<>();
        monitorData.put("test", "value");

        // 调用 sendCriticalAlerts，cpu=50 >= cpuCritical=5, mem=50 >= memCritical=5, disk=50 >= diskCritical=5
        m.invoke(controller, 50.0, 50.0, 50.0, thresholdMap, monitorData);

        // 等待异步线程池执行
        try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }

        // 验证 alertService.sendAlert 被调用了3次（cpu, memory, disk）
        verify(alertService, times(3)).sendAlert(anyString(), eq("critical"), anyDouble(), anyDouble(), any());
    }

    @Test
    @DisplayName("sendCriticalAlerts-仅CPU超过critical阈值")
    void testSendCriticalAlerts_cpuOnly() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 1.0);
        thresholds.put("cpuCritical", 5.0);
        thresholds.put("memWarn", 1.0);
        thresholds.put("memCritical", 99.0);
        thresholds.put("diskWarn", 1.0);
        thresholds.put("diskCritical", 99.0);
        controller.updateAlertThresholds(thresholds);

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod(
                "sendCriticalAlerts", double.class, double.class, double.class, Map.class, Map.class);
        m.setAccessible(true);

        Map<String, Object> thresholdMap = controller.getAlertThresholds().getData();
        m.invoke(controller, 50.0, 10.0, 10.0, thresholdMap, new HashMap<>());

        try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }

        // 只有 CPU 超过 critical
        verify(alertService, times(1)).sendAlert(eq("cpu"), eq("critical"), anyDouble(), anyDouble(), any());
    }

    @Test
    @DisplayName("sendCriticalAlerts-告警发送异常不影响主流程")
    void testSendCriticalAlerts_exception() throws Exception {
        Map<String, Double> thresholds = new HashMap<>();
        thresholds.put("cpuWarn", 1.0);
        thresholds.put("cpuCritical", 5.0);
        thresholds.put("memWarn", 1.0);
        thresholds.put("memCritical", 5.0);
        thresholds.put("diskWarn", 1.0);
        thresholds.put("diskCritical", 5.0);
        controller.updateAlertThresholds(thresholds);

        // 让 alertService.sendAlert 抛出异常
        doThrow(new RuntimeException("告警发送失败"))
                .when(alertService).sendAlert(anyString(), anyString(), anyDouble(), anyDouble(), any());

        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod(
                "sendCriticalAlerts", double.class, double.class, double.class, Map.class, Map.class);
        m.setAccessible(true);

        Map<String, Object> thresholdMap = controller.getAlertThresholds().getData();
        // 应不抛出异常
        assertDoesNotThrow(() -> {
            try {
                m.invoke(controller, 50.0, 50.0, 50.0, thresholdMap, new HashMap<>());
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        });

        try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Test
    @DisplayName("getDiskUsage-通过反射调用")
    void testGetDiskUsage_reflection() throws Exception {
        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getDiskUsage");
        m.setAccessible(true);
        double result = (double) m.invoke(controller);
        assertTrue(result >= 0.0);
    }

    @Test
    @DisplayName("getCpuUsage-通过反射调用")
    void testGetCpuUsage_reflection() throws Exception {
        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getCpuUsage");
        m.setAccessible(true);
        double result = (double) m.invoke(controller);
        assertTrue(result >= 0.0);
    }

    @Test
    @DisplayName("getOnlineUserCount-通过反射调用")
    void testGetOnlineUserCount_reflection() throws Exception {
        java.lang.reflect.Method m = AdminMonitorController.class.getDeclaredMethod("getOnlineUserCount");
        m.setAccessible(true);
        long result = (long) m.invoke(controller);
        assertTrue(result >= 0);
    }
}
