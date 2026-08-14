package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.service.LotteryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * 管理后台 - 抽奖管理
 * 路径: /v1/admin/lottery/**
 * B7修复: 补全管理操作接口（取消/强制开奖/删除）
 * A-1/A-6修复: CAS原子更新 + @PreAuthorize("hasRole('ADMIN')")
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/lottery")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-抽奖管理", description = "抽奖列表/取消/开奖/删除")
public class AdminLotteryController {

    private final LotteryService lotteryService;

    @Operation(summary = "抽奖列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<LotteryActivity>> getLotteryList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId) {
        LambdaQueryWrapper<LotteryActivity> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(LotteryActivity::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(LotteryActivity::getCreateTime);
        
        Page<LotteryActivity> p = new Page<>(page, pageSize);
        p = lotteryService.page(p, wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "取消抽奖活动(管理)")
    @PutMapping("/{id}/cancel")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-lottery-cancel")
    public CommonResult<Void> cancelLottery(@PathVariable String id) {
        // A-1修复: CAS原子更新，只有state=0(进行中)才能取消为state=2(已取消)
        boolean success = lotteryService.update(
                new LambdaUpdateWrapper<LotteryActivity>()
                        .eq(LotteryActivity::getLotteryId, id)
                        .eq(LotteryActivity::getState, 0)
                        .set(LotteryActivity::getState, 2)
                        .set(LotteryActivity::getUpdateTime, LocalDateTime.now())
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "抽奖活动不存在或状态不允许取消");
        }
        log.info("管理员取消抽奖活动: id={}", id);
        return CommonResult.ok(null, "已取消");
    }

    @Operation(summary = "强制开奖(管理)")
    @PostMapping("/{id}/draw")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-lottery-draw")
    public CommonResult<Void> forceDraw(@PathVariable String id) {
        // A-1修复: CAS原子更新，只有state=0(进行中)才能强制开奖为state=1(已开奖)
        boolean success = lotteryService.update(
                new LambdaUpdateWrapper<LotteryActivity>()
                        .eq(LotteryActivity::getLotteryId, id)
                        .eq(LotteryActivity::getState, 0)
                        .set(LotteryActivity::getState, 1)
                        .set(LotteryActivity::getDrawTime, LocalDateTime.now())
                        .set(LotteryActivity::getUpdateTime, LocalDateTime.now())
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "抽奖活动不存在或状态不允许开奖");
        }
        log.info("管理员强制开奖: id={}", id);
        return CommonResult.ok(null, "已开奖");
    }

    @Operation(summary = "删除抽奖活动(管理)")
    @DeleteMapping("/{id}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-lottery-delete")
    public CommonResult<Void> deleteLottery(@PathVariable String id) {
        // A-1修复: CAS原子删除，只有已取消(state=2)或已开奖(state=1)才能删除
        boolean success = lotteryService.remove(
                new LambdaQueryWrapper<LotteryActivity>()
                        .eq(LotteryActivity::getLotteryId, id)
                        .in(LotteryActivity::getState, 1, 2)
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "抽奖活动不存在或状态不允许删除");
        }
        log.info("管理员删除抽奖活动: id={}", id);
        return CommonResult.ok(null, "已删除");
    }
}
