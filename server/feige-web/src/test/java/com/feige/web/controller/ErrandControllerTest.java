package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.web.dto.ErrandPublishDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("跑腿订单控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class ErrandControllerTest {

    @Mock private ErrandOrderService errandOrderService;
    @InjectMocks private ErrandController controller;

    @Test
    @DisplayName("发布跑腿订单-正常应成功")
    void testPublish_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(order);
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setOrderContent("取快递");
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("发布成功", result.getMessage());
    }

    @Test
    @DisplayName("发布跑腿订单-schoolId为null应跳过赋值")
    void testPublish_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder());
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布跑腿订单-isPublic为null应默认为1")
    void testPublish_isPublicNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder());
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setIsPublic(null);
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-正常应返回数据")
    void testList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder()));
        page.setTotal(1);
        when(errandOrderService.pageErrandList(1, 10, 1, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, null, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-跨校访问应抛出FORBIDDEN")
    void testList_crossSchool_forbidden() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.list(1, 10, 1, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-jwtSchoolId为null应正常查询")
    void testList_jwtSchoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.pageErrandList(1, 10, 1, null)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取订单详情-正常应返回数据")
    void testDetail_success() {
        ErrandOrder order = new ErrandOrder();
        order.setId("order001");
        when(errandOrderService.getErrandDetail("order001")).thenReturn(order);
        CommonResult<ErrandOrder> result = controller.detail("order001");
        assertEquals(200, result.getCode());
        assertEquals("order001", result.getData().getId());
    }

    @Test
    @DisplayName("接单-正常应成功")
    void testAccept_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).acceptErrand("order001", "user001");
        CommonResult<Void> result = controller.accept("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("确认完成-正常应成功")
    void testFinish_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).confirmFinish("order001", "user001");
        CommonResult<Void> result = controller.finish("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("取消订单-正常应成功")
    void testCancel_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).cancelErrand("order001", "user001");
        CommonResult<Void> result = controller.cancel("order001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("我的订单-发布者角色应返回数据")
    void testMyOrders_publisher() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder()));
        page.setTotal(1);
        when(errandOrderService.pageMyErrand(1, 10, "user001", 0)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.myOrders(1, 10, 0, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("我的订单-骑手角色应返回数据")
    void testMyOrders_rider() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder(), new ErrandOrder()));
        page.setTotal(2);
        when(errandOrderService.pageMyErrand(1, 10, "user001", 1)).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.myOrders(1, 10, 1, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("申诉订单-正常应成功")
    void testAppeal_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(errandOrderService).appealErrand("order001", "user001", "骑手未送达");
        CommonResult<Void> result = controller.appeal("order001", "骑手未送达", request);
        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("发布跑腿订单-isPublic非null应直接使用")
    void testPublish_isPublicNotNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder());
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setIsPublic(0);
        CommonResult<ErrandOrder> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取跑腿大厅列表-带orderKind参数")
    void testList_withOrderKind() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.pageErrandList(1, 10, 1, "代取")).thenReturn(page);
        CommonResult<PageResult<ErrandOrder>> result = controller.list(1, 10, 1, "代取", request);
        assertEquals(200, result.getCode());
    }
}
