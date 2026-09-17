package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * P2-7: 邀请裂变
 * 路径: /v1/invite/**
 */
@RestController
@RequestMapping("/v1/invite")
@RequiredArgsConstructor
@Tag(name = "邀请裂变", description = "邀请排行榜")
public class InviteController {

    private final UserService userService;

    @Operation(summary = "邀请排行榜（按成功邀请人数倒序，前50）")
    @GetMapping("/rank")
    @RateLimit(key = "ip", limit = 30, window = 60, name = "invite-rank")
    public CommonResult<List<Map<String, Object>>> rank(
            @RequestParam(defaultValue = "20") int limit) {
        return CommonResult.ok(userService.inviteRankTop(limit));
    }
}
