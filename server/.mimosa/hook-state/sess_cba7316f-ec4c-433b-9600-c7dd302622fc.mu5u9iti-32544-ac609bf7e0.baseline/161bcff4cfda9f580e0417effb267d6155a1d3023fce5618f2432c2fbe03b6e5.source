package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.service.ClockInService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ClockInController：管理员鉴权/跨校校验/活动 CRUD/打卡 全分支
 */
class ClockInControllerCoverage2Test {

    @Mock private ClockInService clockInService;
    @Mock private HttpServletRequest request;

    private ClockInController controller;
    private ClockInActivity activity;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new ClockInController(clockInService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        activity = new ClockInActivity();
        activity.setId("a1");
        activity.setSchoolId(1);
        when(clockInService.getActivityDetail("a1")).thenReturn(activity);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void createActivity_adminAndSchool() {
        ClockInActivity created = new ClockInActivity();
        when(clockInService.createActivity(any(), eq("u1"))).thenReturn(created);
        ClockInActivity req = new ClockInActivity();
        assertSame(created, controller.createActivity(req, request).getData());
        assertEquals(1, req.getSchoolId());
        // 非管理员 → 拒绝
        SecurityContextHolder.getContext().setAuthentication(null);
        assertThrows(BusinessException.class, () -> controller.createActivity(req, request));
        // schoolId 缺失 → 拒绝
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        when(request.getAttribute("schoolId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.createActivity(req, request));
    }

    @Test
    void updateActivity_branches() {
        ClockInActivity updated = new ClockInActivity();
        when(clockInService.updateActivity("a1", activity)).thenReturn(updated);
        assertSame(updated, controller.updateActivity("a1", activity, request).getData());
        // 非管理员
        SecurityContextHolder.getContext().setAuthentication(null);
        assertThrows(BusinessException.class, () -> controller.updateActivity("a1", activity, request));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        // 跨校 → 拒绝
        activity.setSchoolId(9);
        assertThrows(BusinessException.class, () -> controller.updateActivity("a1", activity, request));
        activity.setSchoolId(null);
        assertThrows(BusinessException.class, () -> controller.updateActivity("a1", activity, request));
        activity.setSchoolId(1);
    }

    @Test
    void deleteActivity_branches() {
        when(clockInService.deleteActivity("a1")).thenReturn(true);
        controller.deleteActivity("a1", request);
        verify(clockInService).deleteActivity("a1");
        when(clockInService.deleteActivity("a1")).thenReturn(false);
        assertEquals(ErrorCode.NOT_FOUND.getCode(), controller.deleteActivity("a1", request).getCode());
        SecurityContextHolder.getContext().setAuthentication(null);
        assertThrows(BusinessException.class, () -> controller.deleteActivity("a1", request));
    }

    @Test
    void activityList_andDetail() {
        when(clockInService.getActivityList(1)).thenReturn(List.of(activity));
        assertEquals(1, controller.getActivityList(null, request).getData().size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.getActivityList(null, request).getCode());

        assertSame(activity, controller.getActivityDetail("a1").getData());
        when(clockInService.getActivityDetail("a1")).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND.getCode(), controller.getActivityDetail("a1").getCode());
        when(clockInService.getActivityDetail("a1")).thenReturn(activity);
        when(request.getAttribute("schoolId")).thenReturn(1);
        activity.setSchoolId(2);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), controller.getActivityDetail("a1").getCode());
    }

    @Test
    void pay_checkToday_records() {
        when(request.getAttribute("appId")).thenReturn("wx123");
        when(clockInService.payClockIn("u1", "a1", "wx123")).thenReturn(Map.of("order", "o1"));
        assertEquals("o1", controller.payClockIn("a1", request).getData().get("order"));
        when(clockInService.hasClockedToday("u1", "a1")).thenReturn(true);
        assertEquals(true, controller.checkToday("a1", request).getData().get("hasClocked"));
        when(clockInService.getMyRecords("u1", "a1")).thenReturn(List.of(new ClockInRecord()));
        assertEquals(1, controller.getMyRecords("a1", request).getData().size());
        when(clockInService.getAllRecords("a1", 1, 20)).thenReturn(Map.of("records", List.of()));
        assertEquals(0, ((List<?>) controller.getAllRecords("a1", 1, 20, request).getData().get("records")).size());
        // activity null → ensureActivitySchool 抛
        when(clockInService.getActivityDetail("a1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.payClockIn("a1", request));
    }
}
