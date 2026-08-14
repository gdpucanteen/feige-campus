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
}
