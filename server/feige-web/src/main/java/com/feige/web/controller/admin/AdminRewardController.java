package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.service.RewardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 悬赏管理
 * 路径: /v1/admin/reward/**
 */
@RestController
@RequestMapping("/v1/admin/reward")
@RequiredArgsConstructor
@Tag(name = "管理后台-悬赏管理", description = "悬赏列表管理接口")
public class AdminRewardController {

    private final RewardService rewardService;

    @Operation(summary = "悬赏列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<Reward>> getRewardList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId) {
        // 使用 MyBatis-Plus 的分页功能，RewardService 继承自 IService
        LambdaQueryWrapper<Reward> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(Reward::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Reward::getCreateTime);
        
        Page<Reward> p = new Page<>(page, pageSize);
        rewardService.page(p, wrapper);
        return CommonResult.ok(PageResult.from(p));
    }
}