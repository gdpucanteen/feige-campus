package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.service.RewardService;
import com.feige.web.dto.RewardCreateDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("悬赏控制器测试")
class RewardControllerTest {

    @Mock private RewardService rewardService;
    @InjectMocks private RewardController controller;

    @Test
    @DisplayName("创建悬赏-正常应成功")
    void testCreateReward_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Reward created = new Reward();
        created.setId("reward001");
        when(rewardService.createReward(any(Reward.class), eq("user001"))).thenReturn(created);
        RewardCreateDTO dto = new RewardCreateDTO();
        dto.setContentId("content001");
        dto.setRewardKind(1);
        dto.setRewardNumber(100);
        dto.setEndTime(LocalDateTime.now().plusDays(7));
        CommonResult<Reward> result = controller.createReward(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("创建成功", result.getMessage());
    }

    @Test
    @DisplayName("创建悬赏-应正确设置DTO字段到Reward实体")
    void testCreateReward_fieldsMapped() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user002");
        Reward created = new Reward();
        created.setId("reward002");
        when(rewardService.createReward(argThat(r ->
                "content002".equals(r.getContentId()) &&
                r.getRewardKind() == 0 &&
                "积分奖励".equals(r.getRewardAllocation()) &&
                r.getRewardNumber() == 50
        ), eq("user002"))).thenReturn(created);

        RewardCreateDTO dto = new RewardCreateDTO();
        dto.setContentId("content002");
        dto.setRewardKind(0);
        dto.setRewardAllocation("积分奖励");
        dto.setRewardNumber(50);
        dto.setEndTime(LocalDateTime.now().plusDays(3));

        CommonResult<Reward> result = controller.createReward(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("reward002", result.getData().getId());
    }

    @Test
    @DisplayName("创建悬赏-不同用户应使用对应userId")
    void testCreateReward_differentUser() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user999");
        Reward created = new Reward();
        created.setId("reward003");
        when(rewardService.createReward(any(Reward.class), eq("user999"))).thenReturn(created);

        RewardCreateDTO dto = new RewardCreateDTO();
        dto.setContentId("content003");
        dto.setRewardKind(1);
        dto.setRewardNumber(10);

        CommonResult<Reward> result = controller.createReward(dto, request);
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals("reward003", result.getData().getId());
    }

    @Test
    @DisplayName("获取帖子悬赏信息-正常应返回数据")
    void testGetRewardByContentId_found() {
        Reward reward = new Reward();
        reward.setId("reward001");
        when(rewardService.getRewardByContentId("content001")).thenReturn(reward);
        CommonResult<Reward> result = controller.getRewardByContentId("content001");
        assertEquals(200, result.getCode());
        assertEquals("reward001", result.getData().getId());
    }

    @Test
    @DisplayName("获取帖子悬赏信息-不存在应返回null")
    void testGetRewardByContentId_notFound() {
        when(rewardService.getRewardByContentId("nonexistent")).thenReturn(null);
        CommonResult<Reward> result = controller.getRewardByContentId("nonexistent");
        assertEquals(200, result.getCode());
        assertNull(result.getData());
    }

    @Test
    @DisplayName("获取帖子悬赏信息-空字符串contentId应正常调用Service")
    void testGetRewardByContentId_emptyContentId() {
        when(rewardService.getRewardByContentId("")).thenReturn(null);
        CommonResult<Reward> result = controller.getRewardByContentId("");
        assertEquals(200, result.getCode());
        assertNull(result.getData());
        verify(rewardService).getRewardByContentId("");
    }

    @Test
    @DisplayName("领取悬赏-正常应成功")
    void testClaimReward_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(rewardService).claimReward("reward001", "answer001", "user001");
        CommonResult<Void> result = controller.claimReward("reward001", "answer001", request);
        assertEquals(200, result.getCode());
        assertEquals("领取成功", result.getMessage());
    }

    @Test
    @DisplayName("领取悬赏-验证传入参数正确传递给Service")
    void testClaimReward_verifyParameters() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user003");
        doNothing().when(rewardService).claimReward("reward003", "answer003", "user003");

        CommonResult<Void> result = controller.claimReward("reward003", "answer003", request);
        assertEquals(200, result.getCode());
        verify(rewardService).claimReward("reward003", "answer003", "user003");
    }

    @Test
    @DisplayName("完成悬赏-正常应成功")
    void testFinishReward_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(rewardService).finishReward("reward001", "user001");
        CommonResult<Void> result = controller.finishReward("reward001", request);
        assertEquals(200, result.getCode());
        assertEquals("完成成功", result.getMessage());
    }

    @Test
    @DisplayName("完成悬赏-验证userId从request正确提取")
    void testFinishReward_verifyUserIdExtraction() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user005");
        doNothing().when(rewardService).finishReward("reward005", "user005");

        CommonResult<Void> result = controller.finishReward("reward005", request);
        assertEquals(200, result.getCode());
        verify(request).getAttribute("userId");
        verify(rewardService).finishReward("reward005", "user005");
    }
}
