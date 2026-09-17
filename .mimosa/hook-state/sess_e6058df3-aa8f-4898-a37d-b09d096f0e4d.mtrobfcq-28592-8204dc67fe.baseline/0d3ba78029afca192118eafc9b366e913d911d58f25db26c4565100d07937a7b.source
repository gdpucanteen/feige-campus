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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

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
        controller = new AdminSecondhandController(secondhandService);
        when(secondhandService.getBaseMapper()).thenReturn(secondhandMapper);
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
        assertEquals(2, controller.list(1, 10, -1, null, null, null).getData().getTotal());
        controller.list(1, 10, 1, "kw", "buy", 3);
        controller.list(1, 10, 2, "", "", 0);
    }

    @Test
    void updateStatus_branches() {
        assertThrows(BusinessException.class, () -> controller.updateStatus("s1", -1));
        assertThrows(BusinessException.class, () -> controller.updateStatus("s1", 4));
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
        controller.arbitrationList(1, 10, 3);
        controller.arbitrationList(1, 10, null);
        controller.forceRelease("s1");
        verify(secondhandService).adminForceRelease("s1");
        controller.forceRefund("s1");
        verify(secondhandService).adminForceRefund("s1");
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
}
