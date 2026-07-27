package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.service.ErrandRiderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 跑腿骑手控制器
 * 路径: /v1/rider
 *
 * 功能: 骑手申请、审核、封禁、信息查询
 * Bug#18修复: 审核骑手申请/封禁骑手接口增加管理员权限校验
 */
@Slf4j
@RestController
@RequestMapping("/v1/rider")
@RequiredArgsConstructor
@Tag(name = "跑腿骑手", description = "骑手申请/审核/管理")
public class ErrandRiderController {

    private final ErrandRiderService errandRiderService;

    @Operation(summary = "申请成为骑手")
    @PostMapping("/apply")
    public CommonResult<ErrandRider> applyRider(@Valid @RequestBody ErrandRider rider, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Long schoolId = (Long) request.getAttribute("schoolId");
        if (schoolId != null) rider.setSchoolId(schoolId.intValue());
        return CommonResult.ok(errandRiderService.applyRider(rider, userId), "申请成功");
    }

    @Operation(summary = "获取骑手信息")
    @GetMapping("/info")
    public CommonResult<ErrandRider> getRiderInfo(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(errandRiderService.getRiderByUserId(userId));
    }

    @Operation(summary = "骑手列表(管理端)")
    @GetMapping("/list")
    public CommonResult<PageResult<ErrandRider>> pageRiders(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) Integer auditState,
            @RequestParam(required = false) Integer isBanned,
            HttpServletRequest request) {
        // Bug#28修复: 管理端接口增加管理员权限校验
        requireAdmin(request);
        Page<ErrandRider> p = errandRiderService.pageRiders(page, pageSize, schoolId, auditState, isBanned);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "审核骑手申请(管理员)")
    @PutMapping("/{riderId}/audit")
    public CommonResult<Void> auditRider(
            @PathVariable String riderId,
            @RequestParam int auditState,
            @RequestParam(required = false) String reason,
            HttpServletRequest request) {
        // Bug#18修复: 增加管理员权限校验，防止普通用户审核骑手
        requireAdmin(request);
        errandRiderService.auditRider(riderId, auditState, reason);
        return CommonResult.ok();
    }

    @Operation(summary = "封禁/解封骑手(管理员)")
    @PutMapping("/{riderId}/ban")
    public CommonResult<Void> toggleBan(@PathVariable String riderId, HttpServletRequest request) {
        // Bug#18修复: 增加管理员权限校验，防止普通用户封禁骑手
        requireAdmin(request);
        errandRiderService.toggleBan(riderId);
        return CommonResult.ok();
    }

    private void requireAdmin(HttpServletRequest request) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
