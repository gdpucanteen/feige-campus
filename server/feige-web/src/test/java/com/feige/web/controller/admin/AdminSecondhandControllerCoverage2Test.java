package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisMapperBuilderAssistant;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminSecondhandController：列表/强制上下架/运营看板/仲裁 全分支
 */
class AdminSecondhandControllerCoverage2Test {

    @Mock private SecondhandService secondhandService;
    @Mock private SecondhandMapper secondhandMapper;

    private AdminSecondhandController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        TableInfoHelper.initTableInfo(new MybatisMapperBuilderAssistant(new MybatisConfiguration(), ""), Secondhand.class);
        controller = new AdminSecondhandController(secondhandService,
                org.mockito.Mockito.mock(com.feige.service.domain.payment.service.SecondhandSettlementService.class));
        when(secondhandService.getBaseMapper()).thenReturn(secondhandMapper);
        // adminDelete 经 SecurityUtils.getCurrentUserId() 读取当前请求属性（RequestContextHolder →
        // request.getAttribute("userId")）。纯 Mockito 单测无请求上下文会得到 null，导致
        // adminDeleteItem(anyString(), anyString()) 桩不匹配。与 AdminScoreControllerTest 同款方式
        // 注入 Mock 请求上下文（模拟 JwtAuthenticationFilter 写入的 userId 属性）。
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", "admin1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void list_filters() {
        Page<Secondhand> p = new Page<>(1, 10, 1);
        p.setRecords(List.of(new Secondhand()));
        doAnswer(inv -> {
            Page<Secondhand> page = inv.getArgument(0);
            page.setRecords(List.of(new Secondhand()));
            page.setTotal(2);
            return page;
        }).when(secondhandService).page(any(Page.class), any(LambdaQueryWrapper.class));
        assertEquals(2, controller.list(1, 10, null, -1, null, null, null).getData().getTotal());
        controller.list(1, 10, null, 1, "kw", "buy", 3);
        controller.list(1, 10, null, 2, "", "", 0);
    }

    @Test
    void list_pageSizeAlias_precedence() {
        // DIM-A1: pageSize 为标准参数名，size 为历史兼容别名；同时传入时 pageSize 优先
        java.util.concurrent.atomic.AtomicReference<Page<Secondhand>> captured = new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(inv -> {
            Page<Secondhand> page = inv.getArgument(0);
            captured.set(page);
            page.setTotal(0);
            return page;
        }).when(secondhandService).page(any(Page.class), any(LambdaQueryWrapper.class));

        controller.list(1, 10, 25, -1, null, null, null); // pageSize=25 优先
        assertEquals(25, captured.get().getSize());
        controller.list(1, 15, null, -1, null, null, null); // 仅传 size=15 → 回退
        assertEquals(15, captured.get().getSize());
    }

    @Test
    void updateStatus_branches() {
        assertThrows(BusinessException.class, () -> controller.updateStatus("s1", -1));
        assertThrows(BusinessException.class, () -> controller.updateStatus("s1", 4));
        // 审计P1租户隔离加固: updateStatus 先 getById 判存在（缺省 stub 返回正常在售商品）
        when(secondhandService.getById("s1")).thenReturn(new Secondhand());
        when(secondhandMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(0);
        assertThrows(BusinessException.class, () -> controller.updateStatus("s1", 1));
        when(secondhandMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        controller.updateStatus("s1", 1);
    }

    @Test
    void detail_escrow_arbitration() {
        Secondhand s = new Secondhand();
        when(secondhandService.getSecondhandDetail("s1")).thenReturn(s);
        assertSame(s, controller.detail("s1").getData());
        when(secondhandService.getEscrowFundSummary()).thenReturn(Map.of("gmv", 100));
        assertEquals(100, controller.escrowFundSummary().getData().get("gmv"));

        Page<Secondhand> p = new Page<>(1, 10, 1);
        p.setRecords(List.of(s));
        doAnswer(inv -> {
            Page<Secondhand> page = inv.getArgument(0);
            page.setRecords(List.of(s));
            page.setTotal(1);
            return page;
        }).when(secondhandService).page(any(Page.class), any(LambdaQueryWrapper.class));
        controller.arbitrationList(1, 10, null, 3);
        controller.arbitrationList(1, 10, null, null);
        // 审计P1(租户隔离): forceRelease/forceRefund 先 getById 校验商品存在与本校
        when(secondhandService.getById("s1")).thenReturn(s);
        controller.forceRelease("s1");
        // E2-1修复: Controller 透传 SecurityUtils 当前用户（setUp 已设置 request 属性 userId=admin1）
        verify(secondhandService).adminForceRelease("s1", "admin1");
        controller.forceRefund("s1");
        verify(secondhandService).adminForceRefund("s1", "admin1");
    }

    @Test
    void dashboard_branches() {
        when(secondhandService.count(any(LambdaQueryWrapper.class))).thenReturn(5L);
        Map<String, Object> summary = new HashMap<>();
        summary.put("gmv", new BigDecimal("100.5"));
        summary.put("total_deals", 10L);
        summary.put("escrow_amount", "20");
        summary.put("escrow_count", 2);
        summary.put("refund_pending", "3");
        when(secondhandMapper.selectMaps(any())).thenReturn(List.of(summary));
        CommonResult<Map<String, Object>> r = controller.dashboard(3);
        assertEquals(5L, r.getData().get("todayPublished"));
        assertEquals(10L, r.getData().get("totalDeals"));
        assertEquals(new BigDecimal("30.00"), r.getData().get("disputeRate"));
        assertEquals(2, r.getData().get("escrowCount"));
        // 空 summary → 全 0
        when(secondhandMapper.selectMaps(any())).thenReturn(List.of());
        CommonResult<Map<String, Object>> r2 = controller.dashboard(null);
        assertEquals(new BigDecimal("0.00"), r2.getData().get("gmv"));
        assertEquals(0L, r2.getData().get("totalDeals"));
    }

    @Test
    void adminDelete_delegatesToService() {
        doNothing().when(secondhandService).adminDeleteItem(anyString(), anyString());

        CommonResult<Void> result = controller.delete("s1");

        assertEquals(200, result.getCode());
        assertEquals("已删除", result.getMessage());
        verify(secondhandService).adminDeleteItem(eq("s1"), anyString());
    }

    @Test
    void adminDelete_escrowInProgressPropagates() {
        doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "该商品存在在途担保交易（托管中/退款中/纠纷中），不能删除"))
                .when(secondhandService).adminDeleteItem(anyString(), anyString());

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.delete("s1"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }
}
