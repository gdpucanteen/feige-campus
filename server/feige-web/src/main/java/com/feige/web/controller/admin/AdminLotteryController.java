package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.service.LotteryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 抽奖管理
 * 路径: /v1/admin/lottery/**
 */
@RestController
@RequestMapping("/v1/admin/lottery")
@RequiredArgsConstructor
@Tag(name = "管理后台-抽奖管理", description = "抽奖列表管理接口")
public class AdminLotteryController {

    private final LotteryService lotteryService;

    @Operation(summary = "抽奖列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<LotteryActivity>> getLotteryList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId) {
        // 使用 MyBatis-Plus 的分页功能，LotteryService 继承自 IService
        LambdaQueryWrapper<LotteryActivity> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(LotteryActivity::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(LotteryActivity::getCreateTime);
        
        Page<LotteryActivity> p = new Page<>(page, pageSize);
        lotteryService.page(p, wrapper);
        return CommonResult.ok(PageResult.from(p));
    }
}