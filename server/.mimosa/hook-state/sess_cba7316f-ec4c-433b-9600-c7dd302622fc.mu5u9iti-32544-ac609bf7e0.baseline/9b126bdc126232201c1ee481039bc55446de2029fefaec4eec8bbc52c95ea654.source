package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.service.ErrandRiderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
    public CommonResult<ErrandRider> applyRider(@Valid @RequestBody RiderApplyDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Long schoolId = RequestAttributes.schoolId(request.getAttribute("schoolId"));
        // SEC-RIDER-01修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        ErrandRider rider = new ErrandRider();
        rider.setRealName(dto.getRealName());
        rider.setIdCard(dto.getIdCard());
        rider.setStudentId(dto.getStudentId());
        rider.setQualificationImg(dto.getQualificationImg());
        if (schoolId != null) rider.setSchoolId(schoolId.intValue());
        return CommonResult.ok(errandRiderService.applyRider(rider, userId), "申请成功");
    }

    // SEC-RIDER-01修复: 骑手申请DTO，防止Mass Assignment
    @lombok.Data
    public static class RiderApplyDTO {
        @jakarta.validation.constraints.NotBlank(message = "真实姓名不能为空")
        private String realName;
        private String idCard;
        private String studentId;
        private String qualificationImg;
    }

    @Operation(summary = "获取骑手信息")
    @GetMapping("/info")
    public CommonResult<ErrandRider> getRiderInfo(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(errandRiderService.getRiderByUserId(userId));
    }

    @Operation(summary = "获取公开骑手收益排行")
    @GetMapping("/ranking")
    public CommonResult<PageResult<Map<String, Object>>> ranking(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        Object school = request.getAttribute("schoolId");
        Integer schoolId = RequestAttributes.schoolIdInt(school);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), 50);
        Page<ErrandRider> riders = errandRiderService.pageRiders(safePage, safeSize, schoolId, 1, 0);
        List<Map<String, Object>> records = riders.getRecords().stream().map(rider -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", rider.getUserId());
            item.put("totalIncome", rider.getTotalIncome());
            item.put("totalOrders", rider.getTotalOrders());
            item.put("rating", rider.getRating());
            return item;
        }).collect(Collectors.toList());
        return CommonResult.ok(PageResult.of(records, riders.getTotal(), safePage, safeSize));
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
