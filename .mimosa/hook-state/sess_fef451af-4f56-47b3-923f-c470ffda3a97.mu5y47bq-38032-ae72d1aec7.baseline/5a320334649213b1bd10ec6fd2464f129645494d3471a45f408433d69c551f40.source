package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.service.RewardService;
import com.feige.web.dto.RewardCreateDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 悬赏控制器 — 迁移自旧系统 RewardController
 * 路径: /v1/reward
 * 
 * 重构: Controller直注Mapper改为经Service层
 */
@Slf4j
@RestController
@RequestMapping("/v1/reward")
@RequiredArgsConstructor
@Tag(name = "悬赏", description = "帖子悬赏/领取/完成")
public class RewardController {

    private final RewardService rewardService;

    @Operation(summary = "创建悬赏")
    @PostMapping("/create")
    // A2-1修复: 资金托管冻结端点补限流（此前无限流，可被脚本高频触发积分冻结）
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "reward-create")
    public CommonResult<Reward> createReward(@Valid @RequestBody RewardCreateDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // BUG-P1-15修复: 从 DTO 构造 Reward 实体，userId / rewardState 由服务端设置
        Reward reward = new Reward();
        reward.setContentId(dto.getContentId());
        reward.setRewardKind(dto.getRewardKind());
        reward.setRewardAllocation(dto.getRewardAllocation());
        reward.setRewardNumber(dto.getRewardNumber());
        reward.setEndTime(dto.getEndTime());
        Reward created = rewardService.createReward(reward, userId);
        return CommonResult.ok(created, "创建成功");
    }

    @Operation(summary = "获取帖子悬赏信息")
    @GetMapping("/content/{contentId}")
    public CommonResult<Reward> getRewardByContentId(@PathVariable String contentId) {
        return CommonResult.ok(rewardService.getRewardByContentId(contentId));
    }

    @Operation(summary = "领取悬赏(指定回答者)")
    @PostMapping("/{rewardId}/claim")
    // A2-2修复: 资金端点补限流
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "reward-claim")
    public CommonResult<Void> claimReward(@PathVariable String rewardId,
                                            @RequestParam String answerId,
                                            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        rewardService.claimReward(rewardId, answerId, userId);
        return CommonResult.ok(null, "领取成功");
    }

    @Operation(summary = "完成悬赏")
    @PostMapping("/{rewardId}/finish")
    // A2-3修复: 资金结算触发端点补限流
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "reward-finish")
    public CommonResult<Void> finishReward(@PathVariable String rewardId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        rewardService.finishReward(rewardId, userId);
        return CommonResult.ok(null, "完成成功");
    }
}
