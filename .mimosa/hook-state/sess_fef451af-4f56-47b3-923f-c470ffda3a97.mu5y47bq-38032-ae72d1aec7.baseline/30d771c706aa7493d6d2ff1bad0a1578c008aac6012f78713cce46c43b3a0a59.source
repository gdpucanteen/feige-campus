package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.service.ActivityOwnerService;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.user.service.PiiEncryptionService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * DIMC-05: POST /v1/activity/{activityId}/close 手动关闭活动 —
 * 鉴权（组织者本人 / 管理员 / 无权拒绝）与关闭动作委托（CAS 在服务层）
 */
@Tag("unit")
class ActivityControllerCloseTest {

    @Mock private SignUpService signUpService;
    @Mock private ActivityOwnerService activityOwnerService;
    @Mock private PiiEncryptionService piiEncryptionService;
    @Mock private HttpServletRequest request;

    private ActivityController controller;
    private SignUpActivity activity;
    private AutoCloseable mocks;

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        controller = new ActivityController(signUpService, activityOwnerService, piiEncryptionService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        activity = new SignUpActivity();
        activity.setId("a1");
        activity.setOwnerId("u1");
        activity.setSchoolId(1);
        activity.setState(0);
        when(signUpService.getActivityDetail("a1")).thenReturn(activity);
    }

    @AfterEach
    void tearDown() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
        mocks.close();
    }

    @Test
    @DisplayName("组织者本人关闭自己的活动 → 成功并委托服务层 CAS 关闭")
    void ownerCloses_ownActivity() {
        CommonResult<Void> result = controller.closeActivity("a1");

        assertTrue(result.isSuccess());
        verify(signUpService).closeActivity("a1", "u1");
    }

    @Test
    @DisplayName("非组织者且非管理员 → FORBIDDEN，不触发关闭")
    void nonOrganizer_forbidden() {
        when(request.getAttribute("userId")).thenReturn("other");

        CommonResult<Void> result = controller.closeActivity("a1");

        assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
        verify(signUpService, never()).closeActivity(anyString(), anyString());
    }

    @Test
    @DisplayName("管理员(ROLE_ADMIN)可关闭他人活动 → 成功")
    void adminAllowed() {
        when(request.getAttribute("userId")).thenReturn("other");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("other", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));

        CommonResult<Void> result = controller.closeActivity("a1");

        assertTrue(result.isSuccess());
        verify(signUpService).closeActivity("a1", "other");
    }

    @Test
    @DisplayName("活动不存在 → 服务层 NOT_FOUND 异常向上传播")
    void activityNotFound_propagates() {
        when(signUpService.getActivityDetail("missing"))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "活动不存在"));

        assertThrows(BusinessException.class, () -> controller.closeActivity("missing"));
        verify(signUpService, never()).closeActivity(anyString(), anyString());
    }
}
