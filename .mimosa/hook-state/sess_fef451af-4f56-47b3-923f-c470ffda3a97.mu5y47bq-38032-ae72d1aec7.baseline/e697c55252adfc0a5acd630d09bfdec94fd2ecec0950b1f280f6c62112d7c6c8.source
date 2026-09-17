package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.service.SocialFeatureService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 管理后台 - 邀请码抽奖管理
 * 路径: /v1/admin/invite-code/**
 *
 * 用户端 /v1/social/invite-code/info 仅返回管理员本人的参与记录，
 * 本控制器按 lotteryId 分页返回全部参与者及中奖标记。
 *
 * 租户校验: 非超管（JWT schoolId 非空）只能查看本校抽奖活动的参与者名单。
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/invite-code")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-邀请码抽奖", description = "邀请码抽奖参与名单查询")
public class AdminInviteCodeController {

    private final SocialFeatureService socialFeatureService;

    @Operation(summary = "抽奖参与名单(管理)", description = "按 lotteryId 分页返回全部参与者（含中奖标记 isWinner）")
    @GetMapping("/{lotteryId}/participants")
    public CommonResult<PageResult<InviteCodeParticipant>> participants(
            @PathVariable String lotteryId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        Long jwtSchoolId = SecurityUtils.getCurrentSchoolId();
        Page<InviteCodeParticipant> p = socialFeatureService.pageInviteCodeParticipants(
                lotteryId, page, pageSize,
                SecurityUtils.isSuperAdmin() ? null
                        : (jwtSchoolId != null ? jwtSchoolId.intValue() : null));
        return CommonResult.ok(PageResult.from(p));
    }
}
