package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.service.SocialFeatureService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 社交功能控制器
 * 迁移自旧系统云函数: sevenDayCoupleSQL + luckDrawSQL
 *
 * 已从桩接口升级为完整业务实现
 */
@Slf4j
@RestController
@RequestMapping("/v1/social")
@RequiredArgsConstructor
@Tag(name = "社交功能", description = "七日情侣/邀请码抽奖")
public class SocialFeatureController {

    private final SocialFeatureService socialFeatureService;

    // ============ 七日情侣 ============

    @Operation(summary = "七日情侣 - 报名")
    @PostMapping("/seven-day/signup")
    @RateLimit(key = "user", limit = 3, window = 60, name = "seven-day-signup")
    public CommonResult<Map<String, Object>> sevenDaySignup(
            @RequestParam String batchNum,
            @RequestParam String sex,
            @RequestParam String education,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.sevenDaySignup(userId, schoolId, batchNum, sex, education));
    }

    @Operation(summary = "七日情侣 - 获取报名信息及配对状态")
    @GetMapping("/seven-day/info")
    public CommonResult<Map<String, Object>> sevenDayGetUserInfo(
            @RequestParam String batchNum,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.sevenDayGetUserInfo(userId, schoolId, batchNum));
    }

    @Operation(summary = "七日情侣 - 心动广场心动某人")
    @PostMapping("/seven-day/like")
    @RateLimit(key = "user", limit = 10, window = 60, name = "seven-day-like")
    public CommonResult<Map<String, Object>> sevenDayLikePerson(
            @RequestParam String batchNum,
            @RequestParam String targetUserId,
            @RequestParam int likeState,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.sevenDayLikePerson(userId, schoolId, batchNum, targetUserId, likeState));
    }

    @Operation(summary = "七日情侣 - 判断心动是否双向匹配")
    @PostMapping("/seven-day/judge-like")
    public CommonResult<Map<String, Object>> sevenDayJudgeLikeState(
            @RequestParam String batchNum,
            @RequestParam String targetUserId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.sevenDayJudgeLikeState(userId, schoolId, batchNum, targetUserId));
    }

    @Operation(summary = "七日情侣 - 退出心动广场")
    @PostMapping("/seven-day/quit")
    public CommonResult<Void> sevenDayQuitSquare(
            @RequestParam String batchNum,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        socialFeatureService.sevenDayQuitSquare(userId, schoolId, batchNum);
        return CommonResult.ok(null, "已退出心动广场");
    }

    @Operation(summary = "七日情侣 - 我心动的用户列表")
    @GetMapping("/seven-day/my-likes")
    public CommonResult<?> sevenDayGetMyLikes(
            @RequestParam String batchNum,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.sevenDayGetMyLikes(userId, schoolId, batchNum));
    }

    @Operation(summary = "七日情侣 - 心动我的用户列表")
    @GetMapping("/seven-day/who-likes-me")
    public CommonResult<?> sevenDayGetWhoLikesMe(
            @RequestParam String batchNum,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.sevenDayGetWhoLikesMe(userId, schoolId, batchNum));
    }

    // ============ 邀请码抽奖 ============

    @Operation(summary = "邀请码抽奖 - 获取抽奖信息(含我的邀请码)")
    @GetMapping("/invite-code/info")
    public CommonResult<Map<String, Object>> inviteLotteryGetInfo(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.inviteLotteryGetInfo(userId, schoolId));
    }

    @Operation(summary = "邀请码抽奖 - 输入邀请码获得额外抽奖码")
    @PostMapping("/invite-code/enter")
    @RateLimit(key = "user", limit = 3, window = 60, name = "invite-code-enter")
    public CommonResult<Map<String, Object>> inviteLotteryEnterCode(
            @RequestParam @NotBlank String code,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.inviteLotteryEnterCode(userId, schoolId, code));
    }

    @Operation(summary = "邀请码抽奖 - 开奖(仅创建者)")
    @PostMapping("/invite-code/draw")
    public CommonResult<Map<String, Object>> inviteCodeDraw(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.inviteLotteryDraw(userId, schoolId));
    }
}
