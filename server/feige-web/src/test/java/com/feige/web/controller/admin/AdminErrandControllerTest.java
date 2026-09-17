package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * AdminErrandController 单元测试
 * 覆盖: 列表查询/状态修改/分配骑手/取消订单
 *
 * 历史问题修复: 测试用例已对齐 A-2 CAS 原子更新实现，
 * 不再使用 getById+updateById 模式，改为 mock update(Wrapper) 调用。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-跑腿管理控制器测试")
class AdminErrandControllerTest extends AdminTestBase {

    @Mock
    private ErrandOrderService errandOrderService;

    @InjectMocks
    private AdminErrandController controller;

    @Test
    @DisplayName("获取跑腿订单列表-正常场景应返回分页数据")
    void testGetErrands_success() {
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandOrder()));
        page.setTotal(1);
        when(errandOrderService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getErrands(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("获取跑腿订单列表-带关键词和状态过滤")
    void testGetErrands_withKeywordAndState() {
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getErrands(1, 10, "测试", 1);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("修改订单状态-正常场景应返回成功")
    void testUpdateOrderState_success() {
        doReturn(true).when(errandOrderService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.updateOrderState("errand001", 2);

        assertEquals(200, result.getCode());
        assertEquals("状态已更新", result.getMessage());
    }

    @Test
    @DisplayName("修改订单状态-订单不存在或已取消应返回404")
    void testUpdateOrderState_notFound() {
        doReturn(false).when(errandOrderService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.updateOrderState("non-existent", 2);

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("修改订单状态-非法状态值应返回80001校验错误")
    void testUpdateOrderState_invalidState() {
        CommonResult<Void> result = controller.updateOrderState("errand001", 999);

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
    }

    @Test
    @DisplayName("分配骑手-正常场景应返回成功")
    void testAssignRider_success() {
        doReturn(true).when(errandOrderService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.assignRider("errand001", "rider001");

        assertEquals(200, result.getCode());
        assertEquals("已分配骑手", result.getMessage());
    }

    @Test
    @DisplayName("分配骑手-订单不存在或已被接单应返回404")
    void testAssignRider_notFound() {
        doReturn(false).when(errandOrderService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.assignRider("non-existent", "rider001");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("取消订单-正常场景应返回成功")
    void testCancelOrder_success() {
        doReturn(true).when(errandOrderService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelOrder("errand001");

        assertEquals(200, result.getCode());
        assertEquals("已取消", result.getMessage());
    }

    @Test
    @DisplayName("取消订单-订单不存在或已取消应返回404")
    void testCancelOrder_notFound() {
        doReturn(false).when(errandOrderService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelOrder("non-existent");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("获取订单列表-空关键词应查询全部")
    void testGetErrands_emptyKeyword() {
        Page<ErrandOrder> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandOrderService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getErrands(1, 10, "", 0);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除跑腿订单-已取消状态应删除成功")
    void testDeleteErrand_success() {
        doReturn(true).when(errandOrderService).remove(any());

        CommonResult<Void> result = controller.deleteErrand("errand001");

        assertEquals(200, result.getCode());
        assertEquals("已删除", result.getMessage());
    }

    @Test
    @DisplayName("删除跑腿订单-非已取消状态不允许删除")
    void testDeleteErrand_invalidState() {
        doReturn(false).when(errandOrderService).remove(any());

        CommonResult<Void> result = controller.deleteErrand("errand001");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("不存在或状态不允许删除"));
    }
}
