package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.service.BadgeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * P2-12: 管理端勋章管理
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/badges")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理端-勋章管理", description = "勋章CRUD/手动颁发")
public class AdminBadgeController {

    private final BadgeService badgeService;

    @Operation(summary = "获取勋章列表(含禁用)")
    @GetMapping
    public CommonResult<Object> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer state) {
        // 使用 MyBatis-Plus 分页查询
        var wrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Badge>();
        if (category != null && !category.isEmpty()) {
            wrapper.eq(Badge::getCategory, category);
        }
        if (state != null) {
            wrapper.eq(Badge::getState, state);
        }
        wrapper.orderByAsc(Badge::getSortOrder);
        var p = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Badge>(page, pageSize);
        return CommonResult.ok(com.feige.common.result.PageResult.from(badgeService.page(p, wrapper)));
    }

    @Operation(summary = "新增勋章")
    @PostMapping
    public CommonResult<Void> create(@Valid @RequestBody BadgeDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment
        Badge badge = new Badge();
        badge.setName(dto.getName());
        badge.setDescription(dto.getDescription());
        badge.setIconUrl(dto.getIcon());
        badge.setCategory(dto.getCategory());
        badge.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        badge.setState(dto.getState() != null ? dto.getState() : 1);
        badge.setCreateTime(java.time.LocalDateTime.now());
        badge.setUpdateTime(java.time.LocalDateTime.now());
        badgeService.save(badge);
        return CommonResult.ok();
    }

    @Operation(summary = "编辑勋章")
    @PutMapping("/{badgeId}")
    public CommonResult<Void> update(@PathVariable String badgeId, @Valid @RequestBody BadgeDTO dto) {
        // SEC修复: 使用DTO防止Mass Assignment，id由路径参数提供
        Badge badge = new Badge();
        badge.setId(badgeId);
        badge.setName(dto.getName());
        badge.setDescription(dto.getDescription());
        badge.setIconUrl(dto.getIcon());
        badge.setCategory(dto.getCategory());
        badge.setSortOrder(dto.getSortOrder());
        badge.setState(dto.getState());
        badge.setUpdateTime(java.time.LocalDateTime.now());
        badgeService.updateById(badge);
        return CommonResult.ok();
    }

    @Operation(summary = "删除勋章")
    @DeleteMapping("/{badgeId}")
    public CommonResult<Void> delete(@PathVariable String badgeId) {
        badgeService.removeById(badgeId);
        return CommonResult.ok();
    }

    @Operation(summary = "切换勋章状态")
    @PutMapping("/{badgeId}/state")
    public CommonResult<Void> toggleState(@PathVariable String badgeId, @RequestParam int state) {
        Badge badge = new Badge();
        badge.setId(badgeId);
        badge.setState(state);
        badge.setUpdateTime(java.time.LocalDateTime.now());
        badgeService.updateById(badge);
        return CommonResult.ok();
    }

    @Operation(summary = "手动颁发勋章")
    @PostMapping("/award")
    public CommonResult<Void> awardBadge(
            @RequestParam String userId,
            @RequestParam String badgeId,
            @RequestParam(defaultValue = "admin") String awardedBy) {
        badgeService.awardBadge(userId, badgeId, awardedBy);
        // E2-5修复: 权益颁发必须可追溯 — 记录操作者+目标（awardedBy 为客户端传入展示值，operator 以 JWT 为准）
        log.info("管理员手动颁发勋章: targetUserId={}, badgeId={}, awardedBy={}, operator={}",
                userId, badgeId, awardedBy,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok();
    }

    @Operation(summary = "撤销用户勋章")
    @DeleteMapping("/revoke")
    public CommonResult<Void> revokeBadge(
            @RequestParam String userId,
            @RequestParam String badgeId) {
        badgeService.revokeBadge(userId, badgeId);
        // E2-5修复: 权益撤销必须可追溯 — 记录操作者+目标
        log.info("管理员撤销用户勋章: targetUserId={}, badgeId={}, operator={}",
                userId, badgeId,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
        return CommonResult.ok();
    }

    // ============ DTO ============

    /**
     * SEC修复: 勋章DTO，防止Mass Assignment
     */
    @Data
    public static class BadgeDTO {
        @NotBlank(message = "勋章名称不能为空")
        private String name;
        private String description;
        private String icon;
        private String category;
        private Integer sortOrder;
        private Integer state;
    }
}
