package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.service.LotteryService;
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
 * AdminLotteryController 单元测试
 * 覆盖: 列表查询/取消/强制开奖/删除 + CAS原子更新验证
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-抽奖管理控制器测试")
class AdminLotteryControllerTest extends AdminTestBase {

    @Mock
    private LotteryService lotteryService;

    @InjectMocks
    private AdminLotteryController controller;

    @Test
    @DisplayName("获取抽奖列表-正常场景应返回分页数据")
    void testGetLotteryList_success() {
        Page<LotteryActivity> page = new Page<>(1, 10);
        page.setRecords(List.of(new LotteryActivity()));
        page.setTotal(1);
        doReturn(page).when(lotteryService).page(any(Page.class), any(Wrapper.class));

        CommonResult<PageResult<LotteryActivity>> result = controller.getLotteryList(1, 10, 1);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取抽奖列表-不带schoolId应查询全部")
    void testGetLotteryList_withoutSchoolId() {
        Page<LotteryActivity> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        doReturn(page).when(lotteryService).page(any(Page.class), any(Wrapper.class));

        CommonResult<PageResult<LotteryActivity>> result = controller.getLotteryList(1, 10, null);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("取消抽奖活动-CAS成功应返回已取消")
    void testCancelLottery_success() {
        doReturn(true).when(lotteryService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelLottery("lottery001");

        assertEquals(200, result.getCode());
        assertEquals("已取消", result.getMessage());
    }

    @Test
    @DisplayName("取消抽奖活动-CAS冲突应返回失败")
    void testCancelLottery_casConflict() {
        doReturn(false).when(lotteryService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelLottery("lottery001");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("不存在或状态不允许"));
    }

    @Test
    @DisplayName("取消抽奖活动-不存在ID应返回失败")
    void testCancelLottery_notFound() {
        doReturn(false).when(lotteryService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelLottery("non-existent-id");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("强制开奖-CAS成功应返回已开奖")
    void testForceDraw_success() {
        doReturn(true).when(lotteryService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.forceDraw("lottery001");

        assertEquals(200, result.getCode());
        assertEquals("已开奖", result.getMessage());
    }

    @Test
    @DisplayName("强制开奖-CAS冲突应返回失败")
    void testForceDraw_casConflict() {
        doReturn(false).when(lotteryService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.forceDraw("lottery001");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("不存在或状态不允许"));
    }

    @Test
    @DisplayName("删除抽奖活动-已取消状态应删除成功")
    void testDeleteLottery_success() {
        doReturn(true).when(lotteryService).remove(any(Wrapper.class));

        CommonResult<Void> result = controller.deleteLottery("lottery001");

        assertEquals(200, result.getCode());
        assertEquals("已删除", result.getMessage());
    }

    @Test
    @DisplayName("删除抽奖活动-进行中状态不允许删除")
    void testDeleteLottery_invalidState() {
        doReturn(false).when(lotteryService).remove(any(Wrapper.class));

        CommonResult<Void> result = controller.deleteLottery("lottery001");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("不存在或状态不允许删除"));
    }

    @Test
    @DisplayName("删除抽奖活动-不存在ID应返回失败")
    void testDeleteLottery_notFound() {
        doReturn(false).when(lotteryService).remove(any(Wrapper.class));

        CommonResult<Void> result = controller.deleteLottery("non-existent");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }
}
