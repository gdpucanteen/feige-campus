package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.security.JwtBlacklistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 用户管理
 * 路径: /v1/admin/users/**
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-用户管理", description = "用户管理接口")
public class AdminUserController {

    private final UserService userService;
    private final JwtBlacklistService jwtBlacklistService;

    @Operation(summary = "用户列表(分页)")
    @GetMapping
    public CommonResult<PageResult<User>> getUsers(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer state) {
        Page<User> p = userService.pageUsers(page, pageSize, keyword, state);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "封禁/解封用户")
    @PutMapping("/{userId}/state")
    @Transactional(rollbackFor = Exception.class)
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-update-user-state")
    public CommonResult<Void> updateUserState(
            @PathVariable String userId,
            @RequestParam int state) {
        // 修复Bug#37: 校验state合法值，仅允许 0(正常) 和 2(封禁)
        if (state != 0 && state != 2) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "无效的用户状态值");
        }
        User user = userService.getById(userId);
        // 修复Bug#36: 用户不存在时应返回404而非静默成功
        if (user == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "用户不存在");
        }
        // 修复: 使用原子UPDATE只更新目标字段，避免read-modify-write并发覆盖
        userService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, userId)
                .set(User::getUserState, state)
                .set(User::getUpdateTime, java.time.LocalDateTime.now()));
        // E2-4修复: 封禁/解封必须可定责 — 记录操作者+目标+前后状态
        log.info("管理员变更用户状态: targetUserId={}, prevState={}, newState={}, operator={}",
                userId, user.getUserState(), state,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        // 修复 Sec-M2: 封禁用户时吊销其JWT Token，防止被封者继续使用30分钟
        if (state == 2) {
            jwtBlacklistService.blacklistUser(userId);
            log.info("用户已被封禁并吊销Token: targetUserId={}, operator={}",
                    userId, com.feige.common.security.SecurityUtils.getCurrentUserId());
        }
        return CommonResult.ok();
    }

    @Operation(summary = "设置/取消官方账号（教务/社团/院系发帖打标）")
    @PutMapping("/{userId}/official")
    @com.feige.web.security.RateLimit(key = "user", limit = 20, window = 60, name = "admin-user-official")
    public CommonResult<Void> setOfficial(
            @PathVariable String userId,
            @RequestParam boolean isOfficial) {
        // P2: 官方身份体系 — 仅 admin 可切换
        User user = userService.getById(userId);
        if (user == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "用户不存在");
        }
        userService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, userId)
                .set(User::getIsOfficial, isOfficial ? 1 : 0)
                .set(User::getUpdateTime, java.time.LocalDateTime.now()));
        log.info("管理员变更官方账号标识: targetUserId={}, isOfficial={}, operator={}",
                userId, isOfficial, com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok();
    }
}
