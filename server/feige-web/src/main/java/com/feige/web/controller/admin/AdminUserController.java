package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.operation.service.AdminAuditRecorder;
import com.feige.web.security.JwtBlacklistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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

    /** 审计P1-18修复: 高危操作落库审计（required=false 保持既有构造器/单测兼容） */
    @Autowired(required = false)
    private AdminAuditRecorder auditRecorder;

    @Operation(summary = "用户列表(分页)")
    @GetMapping
    public CommonResult<PageResult<User>> getUsers(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer state) {
        // 审计P1修复(租户隔离): 非平台管理员强制本校——此前校级管理员可枚举全平台用户
        Integer schoolIdFilter = null;
        if (!SecurityUtils.isSuperAdmin()) {
            Long jwtSchoolId = SecurityUtils.getCurrentSchoolId();
            schoolIdFilter = jwtSchoolId == null ? 0 : jwtSchoolId.intValue();
        }
        Page<User> p = userService.pageUsers(page, pageSize, keyword, state, schoolIdFilter);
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
        // 审计P1修复(租户隔离): 非平台管理员仅能处置本校用户——此前校级管理员可封禁任意学校用户
        if (!SecurityUtils.isSuperAdmin()) {
            Long jwtSchoolId = SecurityUtils.getCurrentSchoolId();
            if (user.getSchoolId() != null && jwtSchoolId != null
                    && user.getSchoolId() != jwtSchoolId.intValue()) {
                throw new com.feige.common.exception.BusinessException(
                        com.feige.common.result.ErrorCode.FORBIDDEN, "无权操作其他学校的用户");
            }
        }
        // 收尾14同款防御: userState 为 Integer 且 bbs_user.userState 列可空（DEFAULT 0），
        // DB 存 NULL 时拆箱抛 NPE（500），封禁/解封操作被中断 — 与 AuthController 的 userState
        // 判空口径一致：null 视为 0(正常)
        int prevState = user.getUserState() != null ? user.getUserState() : 0;
        // 修复: 使用原子UPDATE只更新目标字段，避免read-modify-write并发覆盖
        userService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getUserId, userId)
                .set(User::getUserState, state)
                .set(User::getUpdateTime, java.time.LocalDateTime.now()));
        // 审计P1-18修复: 封禁/解封落库审计（此前只打 console log，操作日志页永远为空）
        if (auditRecorder != null) {
            auditRecorder.record(SecurityUtils.getCurrentUserId(),
                    user.getSchoolId() == null ? 0 : user.getSchoolId(),
                    AdminAuditRecorder.KIND_USER, userId,
                    "userState: " + prevState + " -> " + state,
                    state == 2 ? "ban+revoke-token" : "unban");
        }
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
