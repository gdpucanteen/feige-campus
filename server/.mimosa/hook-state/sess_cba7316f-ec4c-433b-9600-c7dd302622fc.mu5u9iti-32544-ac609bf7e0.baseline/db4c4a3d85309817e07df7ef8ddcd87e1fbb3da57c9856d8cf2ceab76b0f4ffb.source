package com.feige.web.controller.admin;

import com.feige.common.result.CommonResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.service.PartyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 组局管理
 * 路径: /v1/admin/party/**
 *
 * 用户端 updatePartyStatus 校验"操作者必须是组局创建者"（PartyServiceImpl），
 * 管理员关闭他人组局会 403，故提供管理端专用关闭接口（status→2 已结束，幂等）。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/party")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-组局管理", description = "组局强制关闭等管理操作")
public class AdminPartyController {

    private final PartyService partyService;

    @Operation(summary = "强制关闭组局(管理)", description = "status→2(已结束)；已结束时幂等返回成功")
    @PutMapping("/{id}/close")
    @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "admin-party-close")
    public CommonResult<Void> closeParty(@PathVariable String id) {
        partyService.adminCloseParty(id, SecurityUtils.getCurrentUserId());
        return CommonResult.ok(null, "组局已关闭");
    }
}
