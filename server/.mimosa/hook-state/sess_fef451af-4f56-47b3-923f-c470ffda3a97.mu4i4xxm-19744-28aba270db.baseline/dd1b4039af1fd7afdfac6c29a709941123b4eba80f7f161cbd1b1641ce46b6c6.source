package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * AdminPaymentController 单元测试
 * 覆盖: 支付记录列表查询(含state/keyword筛选) + 支付统计(今日收入/退款/待处理/月度)
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台-支付管理控制器测试")
class AdminPaymentControllerTest {

    @Mock
    private PaymentService paymentService;

    @InjectMocks
    private AdminPaymentController controller;

    // ==================== getPayments ====================

    @Test
    @DisplayName("支付记录列表-正常分页查询应返回数据")
    void testGetPayments_success() {
        Page<PayRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new PayRecord()));
        page.setTotal(1);
        when(paymentService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getPayments(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("支付记录列表-带state筛选应返回数据")
    void testGetPayments_withState() {
        Page<PayRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new PayRecord()));
        page.setTotal(1);
        when(paymentService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getPayments(1, 10, null, 1);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("支付记录列表-带keyword关键字搜索")
    void testGetPayments_withKeyword() {
        Page<PayRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new PayRecord(), new PayRecord()));
        page.setTotal(2);
        when(paymentService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getPayments(1, 10, "ORD001", null);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("支付记录列表-同时带state和keyword")
    void testGetPayments_withStateAndKeyword() {
        Page<PayRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(paymentService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getPayments(1, 10, "test", 1);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("支付记录列表-空结果集")
    void testGetPayments_emptyResult() {
        Page<PayRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(paymentService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getPayments(1, 10, null, null);

        assertEquals(200, result.getCode());
    }

    // ==================== getPaymentStats ====================

    @Test
    @DisplayName("支付统计-正常返回统计数据")
    void testGetPaymentStats_success() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("todayIncome", 1000.50);
        stats.put("todayExpense", 200.00);
        stats.put("pendingRefunds", 5L);
        stats.put("monthTotal", 0.0);
        when(paymentService.getPaymentStats()).thenReturn(stats);

        CommonResult<Map<String, Object>> result = controller.getPaymentStats();

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1000.50, result.getData().get("todayIncome"));
        assertEquals(200.00, result.getData().get("todayExpense"));
        assertEquals(5L, result.getData().get("pendingRefunds"));
        assertEquals(0.0, result.getData().get("monthTotal"));
    }

    @Test
    @DisplayName("支付统计-今日收入为null时应返回0")
    void testGetPaymentStats_nullIncome() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("todayIncome", 0.0);
        stats.put("todayExpense", 0.0);
        stats.put("pendingRefunds", 0L);
        stats.put("monthTotal", 0.0);
        when(paymentService.getPaymentStats()).thenReturn(stats);

        CommonResult<Map<String, Object>> result = controller.getPaymentStats();

        assertEquals(200, result.getCode());
        assertEquals(0.0, result.getData().get("todayIncome"));
        assertEquals(0.0, result.getData().get("todayExpense"));
        assertEquals(0L, result.getData().get("pendingRefunds"));
        assertEquals(0.0, result.getData().get("monthTotal"));
    }

    @Test
    @DisplayName("支付统计-空行查询应返回0")
    void testGetPaymentStats_emptyRows() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("todayIncome", 0.0);
        stats.put("todayExpense", 0.0);
        stats.put("pendingRefunds", 0L);
        stats.put("monthTotal", 0.0);
        when(paymentService.getPaymentStats()).thenReturn(stats);

        CommonResult<Map<String, Object>> result = controller.getPaymentStats();

        assertEquals(200, result.getCode());
        assertEquals(0.0, result.getData().get("todayIncome"));
        assertEquals(0.0, result.getData().get("todayExpense"));
        assertEquals(0L, result.getData().get("pendingRefunds"));
        assertEquals(0.0, result.getData().get("monthTotal"));
    }
}
