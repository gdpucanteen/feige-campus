package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.service.ClockInService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
@DisplayName("打卡控制器测试")
class ClockInControllerTest {

    @InjectMocks
    private ClockInController clockInController;

    @Mock
    private ClockInService clockInService;

    @Mock
    private HttpServletRequest request;

    @BeforeEach
    void setUpTenantContext() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        ClockInActivity activity = new ClockInActivity();
        activity.setSchoolId(1);
        when(clockInService.getActivityDetail(anyString())).thenReturn(activity);
    }

    private void setAdminContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setUserContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setNoAuthContext() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("活动详情不存在时返回404而不是触发空指针")
    void getActivityDetail_missing_returnsNotFound() {
        when(clockInService.getActivityDetail("missing")).thenReturn(null);

        CommonResult<ClockInActivity> result = clockInController.getActivityDetail("missing");
        assertEquals(404, result.getCode());
        // DIM-B2修复: 原乱码文案恢复为正确中文，断言锁定防止回归
        assertEquals("打卡活动不存在", result.getMessage());
    }

    @Test
    @DisplayName("正常场景 - 管理员创建打卡活动成功")
    void testCreateActivity_admin_success() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName("每日打卡");
        when(clockInService.createActivity(any(), eq("admin001"))).thenReturn(activity);

        CommonResult<ClockInActivity> result = clockInController.createActivity(activity, request);

        assertEquals(200, result.getCode());
        verify(clockInService).createActivity(any(), eq("admin001"));
    }

    @Test
    @DisplayName("租户隔离 - 管理员创建活动必须绑定当前学校")
    void testCreateActivity_missingSchool_throwsValidation() {
        setAdminContext();
        when(request.getAttribute("schoolId")).thenReturn(null);
        ClockInActivity activity = new ClockInActivity();
        activity.setActivityName("每日打卡");

        assertThrows(BusinessException.class, () ->
                clockInController.createActivity(activity, request));
        verify(clockInService, never()).createActivity(any(), anyString());
    }

    @Test
    @DisplayName("权限校验 - 非管理员创建活动抛出FORBIDDEN")
    void testCreateActivity_notAdmin_throwsForbidden() {
        setUserContext();
        when(request.getAttribute("userId")).thenReturn("user001");
        ClockInActivity activity = new ClockInActivity();

        assertThrows(BusinessException.class, () ->
                clockInController.createActivity(activity, request));
    }

    @Test
    @DisplayName("正常场景 - 获取打卡活动列表")
    void testGetActivityList_success() {
        when(clockInService.getActivityList(1)).thenReturn(List.of(new ClockInActivity()));

        CommonResult<List<ClockInActivity>> result = clockInController.getActivityList(1, request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 获取打卡活动详情")
    void testGetActivityDetail_success() {
        ClockInActivity activity = new ClockInActivity();
        activity.setId("act001");
        when(clockInService.getActivityDetail("act001")).thenReturn(activity);

        CommonResult<ClockInActivity> result = clockInController.getActivityDetail("act001");

        assertEquals(200, result.getCode());
        assertEquals("act001", result.getData().getId());
    }

    @Test
    @DisplayName("正常场景 - 打卡支付成功")
    void testPayClockIn_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("appId")).thenReturn("wxApp001");
        when(clockInService.payClockIn("user001", "act001", "wxApp001"))
                .thenReturn(Map.of("orderNum", "order001", "paySign", "abc"));

        CommonResult<Map<String, Object>> result = clockInController.payClockIn("act001", request);

        assertEquals(200, result.getCode());
        assertEquals("order001", result.getData().get("orderNum"));
    }

    @Test
    @DisplayName("租户隔离 - 不能支付其他学校的打卡活动")
    void testPayClockIn_crossSchool_throwsForbidden() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(2);

        assertThrows(BusinessException.class, () ->
                clockInController.payClockIn("act001", request));
        verify(clockInService, never()).payClockIn(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("正常场景 - 检查今日已打卡")
    void testCheckToday_clocked() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(clockInService.hasClockedToday("user001", "act001")).thenReturn(true);

        CommonResult<Map<String, Object>> result = clockInController.checkToday("act001", request);

        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("hasClocked"));
    }

    @Test
    @DisplayName("边界条件 - 检查今日未打卡")
    void testCheckToday_notClocked() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(clockInService.hasClockedToday("user001", "act001")).thenReturn(false);

        CommonResult<Map<String, Object>> result = clockInController.checkToday("act001", request);

        assertEquals(200, result.getCode());
        assertEquals(false, result.getData().get("hasClocked"));
    }

    @Test
    @DisplayName("正常场景 - 获取我的打卡记录")
    void testGetMyRecords_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(clockInService.getMyRecords("user001", "act001"))
                .thenReturn(List.of(new ClockInRecord()));

        CommonResult<List<ClockInRecord>> result = clockInController.getMyRecords("act001", request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("正常场景 - 管理员获取所有打卡记录")
    void testGetAllRecords_admin_success() {
        setAdminContext();
        when(clockInService.getAllRecords("act001", 1, 20))
                .thenReturn(Map.of("total", 10, "records", List.of()));

        CommonResult<Map<String, Object>> result = clockInController.getAllRecords("act001", 1, 20, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 非管理员获取所有记录抛出FORBIDDEN")
    void testGetAllRecords_notAdmin_throwsForbidden() {
        setUserContext();
        assertThrows(BusinessException.class, () ->
                clockInController.getAllRecords("act001", 1, 20, request));
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("权限校验 - 无认证信息创建活动抛出FORBIDDEN")
    void testCreateActivity_noAuth_throwsForbidden() {
        setNoAuthContext();
        when(request.getAttribute("userId")).thenReturn("user001");
        ClockInActivity activity = new ClockInActivity();
        assertThrows(BusinessException.class, () ->
                clockInController.createActivity(activity, request));
    }

    @Test
    @DisplayName("权限校验 - authorities为null创建活动抛出FORBIDDEN")
    void testCreateActivity_nullAuthorities_throwsForbidden() {
        org.springframework.security.core.context.SecurityContext ctx =
                SecurityContextHolder.createEmptyContext();
        Authentication auth = mock(Authentication.class);
        when(auth.getAuthorities()).thenReturn(null);
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        when(request.getAttribute("userId")).thenReturn("user001");
        ClockInActivity activity = new ClockInActivity();
        assertThrows(BusinessException.class, () ->
                clockInController.createActivity(activity, request));
    }
}
