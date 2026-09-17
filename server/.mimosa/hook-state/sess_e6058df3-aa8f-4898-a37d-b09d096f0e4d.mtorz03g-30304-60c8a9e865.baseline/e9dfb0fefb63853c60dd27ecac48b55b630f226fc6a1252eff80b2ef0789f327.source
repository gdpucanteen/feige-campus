package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.service.RewardService;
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
 * AdminRewardController 单元测试
 * 覆盖: 列表查询/审核/取消/删除
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-悬赏管理控制器测试")
class AdminRewardControllerTest extends AdminTestBase {

    @Mock
    private RewardService rewardService;

    @InjectMocks
    private AdminRewardController controller;

    @Test
    @DisplayName("获取悬赏列表-正常场景应返回分页数据")
    void testGetRewardList_success() {
        Page<Reward> page = new Page<>(1, 10);
        page.setRecords(List.of(new Reward()));
        page.setTotal(1);
        when(rewardService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getRewardList(1, 10, 1);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("获取悬赏列表-不带schoolId应查询全部")
    void testGetRewardList_withoutSchoolId() {
        Page<Reward> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(rewardService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<?> result = controller.getRewardList(1, 10, null);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("审核悬赏-审核通过应返回成功")
    void testAuditReward_approved() {
        Reward reward = new Reward();
        reward.setId("reward001");
        reward.setRewardState(0); // STATE_ACTIVE
        when(rewardService.getById("reward001")).thenReturn(reward);

        CommonResult<Void> result = controller.auditReward("reward001", true);

        assertEquals(200, result.getCode());
        assertEquals("审核通过", result.getMessage());
    }

    @Test
    @DisplayName("审核悬赏-不存在应返回404")
    void testAuditReward_notFound() {
        when(rewardService.getById("non-existent")).thenReturn(null);

        CommonResult<Void> result = controller.auditReward("non-existent", true);

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        assertEquals("悬赏不存在", result.getMessage());
    }

    @Test
    @DisplayName("审核悬赏-非进行中状态应返回校验错误")
    void testAuditReward_wrongState() {
        Reward reward = new Reward();
        reward.setId("reward001");
        reward.setRewardState(1); // not STATE_ACTIVE
        when(rewardService.getById("reward001")).thenReturn(reward);

        CommonResult<Void> result = controller.auditReward("reward001", true);

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
    }

    @Test
    @DisplayName("审核悬赏-拒绝应CAS更新状态")
    void testAuditReward_reject() {
        doReturn(true).when(rewardService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.auditReward("reward001", false);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("审核悬赏-拒绝但不存在应返回404")
    void testAuditReward_reject_notFound() {
        doReturn(false).when(rewardService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.auditReward("non-existent", false);

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("取消悬赏-正常场景应返回成功")
    void testCancelReward_success() {
        doReturn(true).when(rewardService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelReward("reward001");

        assertEquals(200, result.getCode());
        assertEquals("已取消", result.getMessage());
    }

    @Test
    @DisplayName("取消悬赏-不存在或已取消应返回404")
    void testCancelReward_notFound() {
        doReturn(false).when(rewardService).update(any(Wrapper.class));

        CommonResult<Void> result = controller.cancelReward("non-existent");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("删除悬赏-正常场景应返回成功")
    void testDeleteReward_success() {
        doReturn(true).when(rewardService).remove(any(Wrapper.class));

        CommonResult<Void> result = controller.deleteReward("reward001");

        assertEquals(200, result.getCode());
        assertEquals("已删除", result.getMessage());
    }

    @Test
    @DisplayName("删除悬赏-不存在或状态不允许应返回404")
    void testDeleteReward_notFound() {
        doReturn(false).when(rewardService).remove(any(Wrapper.class));

        CommonResult<Void> result = controller.deleteReward("non-existent");

        assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
    }
}
