package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.user.service.BadgeService;
import com.feige.service.domain.user.service.UserLevelService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * P2-11/P2-12: 用户等级 & 勋章控制器
 */
@Slf4j
@RestController
@RequestMapping("/v1/user-level")
@RequiredArgsConstructor
@Tag(name = "用户等级与勋章", description = "等级信息/勋章展示")
public class UserLevelController {

    private final UserLevelService userLevelService;
    private final BadgeService badgeService;

    @Operation(summary = "获取当前用户等级信息")
    @GetMapping("/info")
    public CommonResult<Map<String, Object>> getMyLevelInfo() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(userLevelService.getUserLevelInfo(userId));
    }

    @Operation(summary = "获取指定用户等级信息")
    @GetMapping("/info/{userId}")
    public CommonResult<Map<String, Object>> getUserLevelInfo(@PathVariable String userId) {
        return CommonResult.ok(userLevelService.getUserLevelInfo(userId));
    }

    @Operation(summary = "获取等级体系配置")
    @GetMapping("/configs")
    public CommonResult<List<Map<String, Object>>> getLevelConfigs() {
        return CommonResult.ok(userLevelService.getLevelConfigs());
    }

    @Operation(summary = "获取当前用户勋章详情")
    @GetMapping("/badges")
    public CommonResult<Map<String, Object>> getMyBadges() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(badgeService.getUserBadgeDetail(userId));
    }

    @Operation(summary = "获取指定用户勋章列表")
    @GetMapping("/badges/{userId}")
    public CommonResult<Map<String, Object>> getUserBadges(@PathVariable String userId) {
        return CommonResult.ok(badgeService.getUserBadgeDetail(userId));
    }

    @Operation(summary = "获取所有勋章列表")
    @GetMapping("/badges/all")
    public CommonResult<List<Map<String, Object>>> getAllBadges() {
        // 返回所有启用勋章的简要信息
        List<com.feige.service.domain.user.entity.Badge> badges = badgeService.getEnabledBadges();
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (com.feige.service.domain.user.entity.Badge badge : badges) {
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("id", badge.getId());
            item.put("name", badge.getName());
            item.put("description", badge.getDescription());
            item.put("iconUrl", badge.getIconUrl());
            item.put("category", badge.getCategory());
            item.put("conditionType", badge.getConditionType());
            item.put("conditionValue", badge.getConditionValue());
            result.add(item);
        }
        return CommonResult.ok(result);
    }
}
