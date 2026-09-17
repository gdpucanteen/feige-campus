package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.PlateModeratorService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * P2-16b: 管理后台 - 版主任免
 * 路径: /v1/admin/plates/{plateId}/moderators
 */
@RestController
@RequestMapping("/v1/admin/plates/{plateId}/moderators")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-版主任免", description = "板块多版主任命/移除/列表")
public class AdminPlateModeratorController {

    private final PlateModeratorService plateModeratorService;

    @Operation(summary = "版主列表（含创建者标记与公开资料）")
    @GetMapping
    public CommonResult<List<Map<String, Object>>> list(@PathVariable String plateId) {
        return CommonResult.ok(plateModeratorService.listModerators(plateId));
    }

    @Operation(summary = "任命版主")
    @PostMapping
    @RateLimit(key = "user", limit = 20, window = 60, name = "admin-moderator-appoint")
    public CommonResult<Void> appoint(
            @PathVariable String plateId,
            @RequestParam String userId) {
        plateModeratorService.appoint(plateId, userId);
        return CommonResult.ok(null, "已任命");
    }

    @Operation(summary = "移除版主")
    @DeleteMapping
    @RateLimit(key = "user", limit = 20, window = 60, name = "admin-moderator-remove")
    public CommonResult<Void> remove(
            @PathVariable String plateId,
            @RequestParam String userId) {
        plateModeratorService.removeModerator(plateId, userId);
        return CommonResult.ok(null, "已移除");
    }
}
