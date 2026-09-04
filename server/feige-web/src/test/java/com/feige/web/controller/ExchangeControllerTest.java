package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.trade.entity.ExchangeItem;
import com.feige.service.domain.trade.entity.ExchangeRecord;
import com.feige.service.domain.trade.service.ExchangeService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("积分兑换控制器测试")
class ExchangeControllerTest {

    @Mock private ExchangeService exchangeService;
    @InjectMocks private ExchangeController controller;

    @Test
    @DisplayName("商品列表-正常应返回数据")
    void testItems_success() {
        Page<ExchangeItem> page = new Page<>(1, 10);
        page.setRecords(List.of(new ExchangeItem()));
        page.setTotal(1);
        when(exchangeService.pageActiveItems(1, 10, null)).thenReturn(page);
        CommonResult<PageResult<ExchangeItem>> result = controller.items(1, 10);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("商品列表-空结果集")
    void testItems_empty() {
        Page<ExchangeItem> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(exchangeService.pageActiveItems(1, 10, null)).thenReturn(page);
        CommonResult<PageResult<ExchangeItem>> result = controller.items(1, 10);
        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("兑换商品-正常应成功")
    void testRedeem_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        ExchangeRecord record = new ExchangeRecord();
        record.setId(1L);
        when(exchangeService.redeem("user001", 1L)).thenReturn(record);
        CommonResult<ExchangeRecord> result = controller.redeem(1L, request);
        assertEquals(200, result.getCode());
        assertEquals("兑换成功", result.getMessage());
    }

    @Test
    @DisplayName("我的兑换记录-正常应返回数据")
    void testRecords_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<ExchangeRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new ExchangeRecord()));
        page.setTotal(1);
        when(exchangeService.pageUserRecords(1, 10, "user001")).thenReturn(page);
        CommonResult<PageResult<ExchangeRecord>> result = controller.records(1, 10, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("Admin商品列表-正常应返回数据")
    void testAdminItems_success() {
        Page<ExchangeItem> page = new Page<>(1, 10);
        page.setRecords(List.of(new ExchangeItem(), new ExchangeItem()));
        page.setTotal(2);
        when(exchangeService.adminPageItems(1, 10)).thenReturn(page);
        CommonResult<PageResult<ExchangeItem>> result = controller.adminItems(1, 10);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("Admin创建商品-正常应成功")
    void testAdminCreate_success() {
        ExchangeItem item = new ExchangeItem();
        item.setId(1L);
        when(exchangeService.adminCreateItem(any(ExchangeItem.class))).thenReturn(item);
        ExchangeController.ExchangeItemDTO dto = new ExchangeController.ExchangeItemDTO();
        dto.setItemName("测试商品");
        dto.setPointsCost(100);
        CommonResult<ExchangeItem> result = controller.adminCreate(dto);
        assertEquals(200, result.getCode());
        assertEquals("创建成功", result.getMessage());
    }

    @Test
    @DisplayName("Admin更新商品-正常应成功")
    void testAdminUpdate_success() {
        doNothing().when(exchangeService).adminUpdateItem(eq(1L), any(ExchangeItem.class));
        ExchangeController.ExchangeItemDTO dto = new ExchangeController.ExchangeItemDTO();
        dto.setItemName("测试商品");
        dto.setPointsCost(100);
        CommonResult<Void> result = controller.adminUpdate(1L, dto);
        assertEquals(200, result.getCode());
        assertEquals("更新成功", result.getMessage());
    }

    @Test
    @DisplayName("Admin上架/下架-正常应返回消息")
    void testAdminToggle_success() {
        when(exchangeService.adminToggleItem(1L)).thenReturn("已上架");
        CommonResult<Void> result = controller.adminToggle(1L);
        assertEquals(200, result.getCode());
        assertEquals("已上架", result.getMessage());
    }

    @Test
    @DisplayName("Admin删除商品-正常应成功")
    void testAdminDelete_success() {
        doNothing().when(exchangeService).adminDeleteItem(1L);
        CommonResult<Void> result = controller.adminDelete(1L);
        assertEquals(200, result.getCode());
        assertEquals("删除成功", result.getMessage());
    }

    @Test
    @DisplayName("Admin兑换记录列表-正常应返回数据")
    void testAdminRecords_success() {
        Page<ExchangeRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new ExchangeRecord()));
        page.setTotal(1);
        when(exchangeService.adminPageRecords(1, 10)).thenReturn(page);
        CommonResult<PageResult<ExchangeRecord>> result = controller.adminRecords(1, 10);
        assertEquals(200, result.getCode());
    }
}
