package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.errand.entity.TaskOrder;
import com.feige.service.domain.errand.service.TaskOrderService;
import com.feige.web.dto.TaskOrderCreateDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("任务订单控制器测试")
class TaskOrderControllerTest {

    @InjectMocks
    private TaskOrderController taskOrderController;

    @Mock
    private TaskOrderService taskOrderService;

    @Mock
    private HttpServletRequest request;

    private TaskOrderCreateDTO buildValidDTO() {
        TaskOrderCreateDTO dto = new TaskOrderCreateDTO();
        dto.setOrderContent("帮我取快递");
        dto.setOrderKind(0);
        dto.setOrderImg("http://img.jpg");
        dto.setOrderStartPlace("东门");
        dto.setOrderEndPlace("西门");
        dto.setOrderRemark("大件");
        dto.setOrderCost(new BigDecimal("5.00"));
        dto.setOrderDeadline(java.time.LocalDateTime.now().plusDays(1));
        dto.setApplicantMajor("计算机");
        dto.setApplicantQualification("本科");
        return dto;
    }

    @Test
    @DisplayName("正常场景 - 创建任务订单")
    void testCreateOrder_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        TaskOrder order = new TaskOrder();
        order.setOrderId("to001");
        when(taskOrderService.createOrder(any(), eq("user001"), eq(1L))).thenReturn(order);

        CommonResult<TaskOrder> result = taskOrderController.createOrder(buildValidDTO(), request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取任务订单列表(schoolId以JWT为准)")
    void testGetOrderList_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<TaskOrder>(1, 10);
        when(taskOrderService.getOrderList(1, 10, 1, null, null, null)).thenReturn(page);

        CommonResult<?> result = taskOrderController.getOrderList(1, 10, null, null, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 列表请求携带他人学校schoolId抛出FORBIDDEN(BUG-7修复)")
    void testGetOrderList_crossSchool_throwsForbidden() {
        when(request.getAttribute("schoolId")).thenReturn(1);

        assertThrows(BusinessException.class,
                () -> taskOrderController.getOrderList(1, 10, 2, null, null, null, request));
        verify(taskOrderService, never()).getOrderList(anyInt(), anyInt(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("正常场景 - 获取任务订单详情")
    void testGetOrderDetail_success() {
        TaskOrder order = new TaskOrder();
        order.setOrderId("to001");
        when(taskOrderService.getById("to001")).thenReturn(order);

        CommonResult<TaskOrder> result = taskOrderController.getOrderDetail("to001");

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 订单不存在")
    void testGetOrderDetail_notFound_throwsException() {
        when(taskOrderService.getById("to999")).thenReturn(null);

        assertThrows(BusinessException.class, () -> taskOrderController.getOrderDetail("to999"));
    }

    @Test
    @DisplayName("参数校验 - orderId格式不合法")
    void testGetOrderDetail_invalidId_throwsException() {
        assertThrows(BusinessException.class, () -> taskOrderController.getOrderDetail(""));
    }

    @Test
    @DisplayName("正常场景 - 接取任务")
    void testApplyOrder_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(taskOrderService).applyOrder("to001", "user001");

        CommonResult<Void> result = taskOrderController.applyOrder("to001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 完成任务")
    void testFinishOrder_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(taskOrderService).finishOrder("to001", "user001");

        CommonResult<Void> result = taskOrderController.finishOrder("to001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 取消任务")
    void testCancelOrder_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(taskOrderService).cancelOrder("to001", "user001");

        CommonResult<Void> result = taskOrderController.cancelOrder("to001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - orderId超长")
    void testGetOrderDetail_idTooLong_throwsException() {
        String longId = "a".repeat(65);
        assertThrows(BusinessException.class, () -> taskOrderController.getOrderDetail(longId));
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("边界条件 - orderKind为null时默认设为0")
    void testCreateOrder_orderKindNull_defaultsToZero() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        TaskOrderCreateDTO dto = buildValidDTO();
        dto.setOrderKind(null); // orderKind 为 null
        TaskOrder order = new TaskOrder();
        order.setOrderId("to001");
        when(taskOrderService.createOrder(any(), eq("user001"), eq(1L))).thenReturn(order);

        CommonResult<TaskOrder> result = taskOrderController.createOrder(dto, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - orderId为空白字符抛出异常")
    void testGetOrderDetail_blankId_throwsException() {
        assertThrows(BusinessException.class, () -> taskOrderController.getOrderDetail("   "));
    }

    @Test
    @DisplayName("边界条件 - schoolId为null时创建订单")
    void testCreateOrder_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        TaskOrder order = new TaskOrder();
        order.setOrderId("to001");
        when(taskOrderService.createOrder(any(), eq("user001"), isNull())).thenReturn(order);

        CommonResult<TaskOrder> result = taskOrderController.createOrder(buildValidDTO(), request);

        assertEquals(200, result.getCode());
    }
}
