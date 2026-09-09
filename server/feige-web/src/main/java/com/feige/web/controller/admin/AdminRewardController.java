package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.service.RewardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * 管理后台 - 悬赏管理
 * 路径: /v1/admin/reward/**
 * B9修复: 补全管理操作接口（审核/取消/删除）
 * A-3/A-6修复: CAS原子更新 + @PreAuthorize("hasRole('ADMIN')")
 *
 * 悬赏状态机:
 *   0 = 进行中（待领取）
 *   1 = 已认领
 *   2 = 已完成
 *   3 = 已取消
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/reward")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-悬赏管理", description = "悬赏列表/审核/取消/删除")
public class AdminRewardController {

    /** 悬赏状态: 进行中 */
    private static final int STATE_ACTIVE = 0;
    /** 悬赏状态: 已取消 */
    private static final int STATE_CANCELLED = 3;

    private final RewardService rewardService;

    @Operation(summary = "悬赏列表(管理)")
    @GetMapping("/list")
    public CommonResult<PageResult<Reward>> getRewardList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId) {
        LambdaQueryWrapper<Reward> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(Reward::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Reward::getCreateTime);
        
        Page<Reward> p = new Page<>(page, pageSize);
        p = rewardService.page(p, wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "审核悬赏(管理)")
    @PutMapping("/{id}/audit")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-reward-audit")
    public CommonResult<Void> auditReward(
            @PathVariable String id,
            @RequestParam boolean approved) {
        if (approved) {
            // 审核通过: 确认进行中的悬赏，状态保持0不变，仅记录审核日志
            Reward reward = rewardService.getById(id);
            if (reward == null) {
                return CommonResult.fail(ErrorCode.NOT_FOUND, "悬赏不存在");
            }
            if (reward.getRewardState() != STATE_ACTIVE) {
                return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "仅进行中的悬赏可审核");
            }
            log.info("管理员审核通过悬赏: id={}, operator={}", id,
                    com.feige.common.security.SecurityUtils.getCurrentUserId());
            return CommonResult.ok(null, "审核通过");
        } else {
            // 审核拒绝: CAS原子更新，将进行中的悬赏设为已取消(3)
            boolean success = rewardService.update(
                    new LambdaUpdateWrapper<Reward>()
                            .eq(Reward::getId, id)
                            .eq(Reward::getRewardState, STATE_ACTIVE)
                            .set(Reward::getRewardState, STATE_CANCELLED)
                            .set(Reward::getUpdateTime, LocalDateTime.now())
            );
            if (!success) {
                return CommonResult.fail(ErrorCode.NOT_FOUND, "悬赏不存在或已不在进行中状态");
            }
            log.info("管理员审核拒绝悬赏(含取消): id={}, operator={}", id,
                    com.feige.common.security.SecurityUtils.getCurrentUserId());
            return CommonResult.ok(null, "已拒绝并取消");
        }
    }

    @Operation(summary = "取消悬赏(管理)")
    @PutMapping("/{id}/cancel")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-reward-cancel")
    public CommonResult<Void> cancelReward(@PathVariable String id) {
        // A-3修复: CAS原子更新，只有非已取消状态才能取消
        boolean success = rewardService.update(
                new LambdaUpdateWrapper<Reward>()
                        .eq(Reward::getId, id)
                        .ne(Reward::getRewardState, STATE_CANCELLED)
                        .set(Reward::getRewardState, STATE_CANCELLED)
                        .set(Reward::getUpdateTime, LocalDateTime.now())
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "悬赏不存在或已取消");
        }
        log.info("管理员取消悬赏: id={}, operator={}", id,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "已取消");
    }

    @Operation(summary = "结赏悬赏(管理)", description = "直接置已完成并触发结赏语义(状态流转与正常结赏一致: 1→2 记录endTime)；幂等")
    @PutMapping("/{id}/settle")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-reward-settle")
    public CommonResult<Void> settleReward(@PathVariable String id) {
        // 业务逻辑下沉 Service 层: 状态机校验(仅已领取1可结赏) + CAS原子流转 + 幂等
        // 注: 现有结赏流程不涉及资金流转，此处与 RewardServiceImpl.finishReward 效果一致
        rewardService.adminSettleReward(id, com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "已结赏");
    }

    @Operation(summary = "删除悬赏(管理)")
    @DeleteMapping("/{id}")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-reward-delete")
    public CommonResult<Void> deleteReward(@PathVariable String id) {
        // A-3修复: CAS原子删除，只有已取消(state=3)才能删除
        boolean success = rewardService.remove(
                new LambdaQueryWrapper<Reward>()
                        .eq(Reward::getId, id)
                        .eq(Reward::getRewardState, STATE_CANCELLED)
        );
        if (!success) {
            return CommonResult.fail(ErrorCode.NOT_FOUND, "悬赏不存在或状态不允许删除");
        }
        log.info("管理员删除悬赏: id={}, operator={}", id,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "已删除");
    }
}
