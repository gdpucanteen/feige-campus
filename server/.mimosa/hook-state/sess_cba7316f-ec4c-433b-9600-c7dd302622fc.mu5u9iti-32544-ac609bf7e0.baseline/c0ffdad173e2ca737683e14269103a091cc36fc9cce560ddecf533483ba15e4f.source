package com.feige.web.controller.admin;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.service.TaskOrderService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * AdminTaskOrderController 单元测试
 * 覆盖: 管理端任务订单状态操作（完成/取消）
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-任务订单管理控制器测试")
class AdminTaskOrderControllerTest extends AdminTestBase {

    @Mock
    private TaskOrderService taskOrderService;

    @InjectMocks
    private AdminTaskOrderController controller;

    @org.junit.jupiter.api.BeforeEach
    void setUpRequestContext() {
        // 管理端新契约: 控制器经 SecurityUtils.getCurrentUserId() 传入操作者，
        // 模拟 JwtAuthenticationFilter 写入的 userId request attribute
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute("userId", "admin-1");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
    }

    @org.junit.jupiter.api.AfterEach
    void tearDownRequestContext() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("修改订单状态-委托Service层并返回成功")
    void testUpdateOrderState_success() {
        doNothing().when(taskOrderService).adminUpdateState(anyString(), anyInt(), anyString());

        CommonResult<Void> result = controller.updateOrderState("order001", 3);

        assertEquals(200, result.getCode());
        assertEquals("状态已更新", result.getMessage());
        verify(taskOrderService).adminUpdateState(eq("order001"), eq(3), anyString());
    }

    @Test
    @DisplayName("修改订单状态-取消场景委托Service层")
    void testUpdateOrderState_cancel() {
        doNothing().when(taskOrderService).adminUpdateState(anyString(), anyInt(), anyString());

        CommonResult<Void> result = controller.updateOrderState("order001", 10);

        assertEquals(200, result.getCode());
        verify(taskOrderService).adminUpdateState(eq("order001"), eq(10), anyString());
    }

    @Test
    @DisplayName("修改订单状态-Service状态机校验异常向上抛出")
    void testUpdateOrderState_serviceThrows() {
        doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "当前订单状态不允许该操作"))
                .when(taskOrderService).adminUpdateState(anyString(), anyInt(), anyString());

        assertThrows(BusinessException.class, () -> controller.updateOrderState("order001", 3));
    }
}
