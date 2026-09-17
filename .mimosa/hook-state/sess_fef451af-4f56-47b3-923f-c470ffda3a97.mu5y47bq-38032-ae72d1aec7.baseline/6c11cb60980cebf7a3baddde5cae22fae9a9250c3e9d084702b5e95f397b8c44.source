package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("二手交易控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class SecondhandControllerTest {

    @InjectMocks
    private SecondhandController secondhandController;

    @Mock
    private SecondhandService secondhandService;

    @Mock
    private HttpServletRequest request;

    private SecondhandController.PublishRequest buildValidPublishRequest() {
        SecondhandController.PublishRequest req = new SecondhandController.PublishRequest();
        req.setOrderTitle("二手自行车");
        req.setOrderContent("九成新");
        req.setOrderStartPlace("东门");
        req.setOrderEndPlace("西门");
        req.setOrderCode("B001");
        req.setOrderContact("13800138000");
        req.setOrderImg("http://img.jpg");
        req.setOrderRemark("可议价");
        req.setOrderCost(new BigDecimal("99.9"));
        req.setOrderKind("数码电子");
        req.setSchoolId(1);
        return req;
    }

    @Test
    @DisplayName("正常场景 - 获取二手订单列表")
    void testList_success() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        page.setRecords(java.util.Collections.emptyList());
        page.setTotal(0);
        when(secondhandService.pageSecondhandWithPrice(1, 10, 1, null, null, "latest", null, null, null)).thenReturn(page);

        CommonResult<?> result = secondhandController.list(1, 10, null, null, null, null, "latest", null, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取二手订单详情")
    void testDetail_success() {
        Secondhand item = new Secondhand();
        item.setId("sh001");
        when(secondhandService.getSecondhandDetail("sh001")).thenReturn(item);
        doNothing().when(secondhandService).incrementViewCount("sh001");

        CommonResult<Secondhand> result = secondhandController.detail("sh001", request);

        assertEquals(200, result.getCode());
        assertEquals("sh001", result.getData().getId());
    }

    @Test
    @DisplayName("正常场景 - 发布二手订单")
    void testPublish_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Secondhand item = new Secondhand();
        item.setId("sh001");
        when(secondhandService.publishSecondhand(any())).thenReturn(item);

        CommonResult<Secondhand> result = secondhandController.publish(buildValidPublishRequest(), request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 更新订单状态")
    void testUpdateStatus_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(secondhandService).updateStatus("sh001", 1, "user001");

        CommonResult<Void> result = secondhandController.updateStatus("sh001", 1, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 二手商品下单")
    void testCreateOrder_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Secondhand order = new Secondhand();
        order.setId("sh001");
        when(secondhandService.createOrder("sh001", "user001")).thenReturn(order);

        SecondhandController.CreateOrderRequest req = new SecondhandController.CreateOrderRequest();
        req.setItemId("sh001");

        CommonResult<Secondhand> result = secondhandController.createOrder(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - userId为null时下单抛出异常")
    void testCreateOrder_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        SecondhandController.CreateOrderRequest req = new SecondhandController.CreateOrderRequest();
        req.setItemId("sh001");

        assertThrows(BusinessException.class, () -> secondhandController.createOrder(req, request));
    }

    @Test
    @DisplayName("正常场景 - 我的二手订单")
    void testMySecondhand_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        when(secondhandService.pageUserSecondhand(1, 10, "user001", -1)).thenReturn(page);

        CommonResult<?> result = secondhandController.mySecondhand(1, 10, null, -1, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取订单类型列表")
    void testCategories_success() {
        CommonResult<?> result = secondhandController.categories();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("边界条件 - schoolId从JWT获取覆盖参数")
    void testList_schoolIdFromJwt() {
        when(request.getAttribute("schoolId")).thenReturn(2);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        page.setRecords(java.util.Collections.emptyList());
        page.setTotal(0);
        when(secondhandService.pageSecondhandWithPrice(1, 10, 2, "手机", null, "latest", null, null, null)).thenReturn(page);

        CommonResult<?> result = secondhandController.list(1, 10, null, 1, "手机", null, "latest", null, null, null, request);

        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("边界条件 - list中schoolIdObj为null应保持原参数值")
    void testList_schoolIdObjNull() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        page.setRecords(java.util.Collections.emptyList());
        page.setTotal(0);
        when(secondhandService.pageSecondhandWithPrice(1, 10, 1, null, null, "latest", null, null, null)).thenReturn(page);

        CommonResult<?> result = secondhandController.list(1, 10, null, 1, null, null, "latest", null, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - publish中schoolIdObj为null应使用req.getSchoolId")
    void testPublish_schoolIdObjNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        Secondhand item = new Secondhand();
        item.setId("sh001");
        when(secondhandService.publishSecondhand(any())).thenReturn(item);

        // schoolId 从 JWT 获取，JWT 无 schoolId 时直接拒绝
        assertThrows(com.feige.common.exception.BusinessException.class,
                () -> secondhandController.publish(buildValidPublishRequest(), request));
    }

    @Test
    @DisplayName("DIM-B2修复 - publish中JWT schoolId非法(0)时返回正确中文文案而非乱码")
    void testPublish_schoolIdInvalid_returnsCleanChineseMessage() {
        when(request.getAttribute("userId")).thenReturn("user001");
        // schoolId=0 → schoolIdInt 返回 0 → 命中 "schoolId <= 0" 校验分支（原乱码文案分支）
        when(request.getAttribute("schoolId")).thenReturn(0);

        com.feige.common.exception.BusinessException ex =
                assertThrows(com.feige.common.exception.BusinessException.class,
                        () -> secondhandController.publish(buildValidPublishRequest(), request));
        assertEquals(80001, ex.getCode());
        assertEquals("无法获取学校信息，请重新登录", ex.getMessage());
    }

    @Test
    @DisplayName("DIM-A1 - pageSize 参数优先于 size 兼容别名")
    void testList_pageSizeAliasPrecedenceAndFallback() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        when(secondhandService.pageSecondhandWithPrice(anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(page);

        // pageSize=20 优先于 size=10
        secondhandController.list(1, 10, 20, null, null, null, "latest", null, null, null, request);
        // 仅传 size=15（旧客户端）→ 回退 size
        secondhandController.list(1, 15, null, null, null, null, "latest", null, null, null, request);

        org.mockito.ArgumentCaptor<Integer> sizeCaptor = org.mockito.ArgumentCaptor.forClass(Integer.class);
        verify(secondhandService, times(2)).pageSecondhandWithPrice(anyInt(), sizeCaptor.capture(),
                any(), any(), any(), any(), any(), any(), any());
        assertEquals(java.util.List.of(20, 15), sizeCaptor.getAllValues());
    }

    @Test
    @DisplayName("正常场景 - list带orderKind参数")
    void testList_withOrderKind() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        page.setRecords(java.util.Collections.emptyList());
        page.setTotal(0);
        when(secondhandService.pageSecondhandWithPrice(1, 10, 1, null, "数码电子", "latest", null, null, null)).thenReturn(page);

        CommonResult<?> result = secondhandController.list(1, 10, null, null, null, "数码电子", "latest", null, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - mySecondhand带status参数")
    void testMySecondhand_withStatus() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand>(1, 10);
        when(secondhandService.pageUserSecondhand(1, 10, "user001", 1)).thenReturn(page);

        CommonResult<?> result = secondhandController.mySecondhand(1, 10, null, 1, request);

        assertEquals(200, result.getCode());
    }
}
