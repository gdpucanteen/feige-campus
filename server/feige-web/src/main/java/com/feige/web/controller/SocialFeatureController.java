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
 * 迁移自旧系统云函数: blindBoxSQL + sevenDayCoupleSQL + luckDrawSQL
 *
 * 已从桩接口升级为完整业务实现
 */
@Slf4j
@RestController
@RequestMapping("/v1/social")
@RequiredArgsConstructor
@Tag(name = "社交功能", description = "盲盒社交/七日情侣/邀请码抽奖")
public class SocialFeatureController {

    private final SocialFeatureService socialFeatureService;

    // ============ 盲盒社交 ============

    @Operation(summary = "盲盒社交 - 加入匹配池")
    @PostMapping("/blind-box/join")
    @RateLimit(key = "user", limit = 3, window = 60, name = "blind-box-join")
    public CommonResult<Map<String, Object>> blindBoxJoin(
            @RequestParam String sex,
            @RequestParam String batchNumber,
            @RequestParam(required = false) String nickName,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.blindBoxJoin(userId, schoolId, sex, batchNumber, nickName));
    }

    @Operation(summary = "盲盒社交 - 获取我的盲盒记录")
    @GetMapping("/blind-box/record")
    public CommonResult<Map<String, Object>> blindBoxGetRecord(
            @RequestParam String batchNumber,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.blindBoxGetRecord(userId, schoolId, batchNumber));
    }

    @Operation(summary = "盲盒社交 - 拆盲盒(随机匹配)")
    @PostMapping("/blind-box/unpack")
    @RateLimit(key = "user", limit = 10, window = 60, name = "blind-box-unpack")
    public CommonResult<Map<String, Object>> blindBoxUnpack(
            @RequestParam String sex,
            @RequestParam String batchNumber,
            @RequestParam(defaultValue = "3") int selectLimit,
            HttpServletRequest request) {
        // Bug#23修复: 限制selectLimit上限，防止恶意请求加载海量数据
        if (selectLimit < 1) selectLimit = 3;
        if (selectLimit > 20) selectLimit = 20;
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.blindBoxUnpack(userId, schoolId, sex, batchNumber, selectLimit));
    }

    @Operation(summary = "盲盒社交 - 确认拆盒(保存记录)")
    @PostMapping("/blind-box/confirm")
    public CommonResult<Void> blindBoxConfirmUnpack(
            @RequestBody Map<String, Object> selectUserInfo,
            @RequestParam String batchNumber,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        socialFeatureService.blindBoxConfirmUnpack(userId, schoolId, batchNumber, selectUserInfo);
        return CommonResult.ok(null, "拆盒记录已保存");
    }

    @Operation(summary = "盲盒社交 - 转发增加拆盒次数")
    @PostMapping("/blind-box/forward")
    @RateLimit(key = "user", limit = 1, window = 60, name = "blind-box-forward")
    public CommonResult<Map<String, Object>> blindBoxForward(
            @RequestParam String batchNumber,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.blindBoxForward(userId, schoolId, batchNumber));
    }

    @Operation(summary = "盲盒社交 - 分享增加拆盒次数")
    @PostMapping("/blind-box/share")
    @RateLimit(key = "user", limit = 1, window = 60, name = "blind-box-share")
    public CommonResult<Map<String, Object>> blindBoxShare(
            @RequestParam String batchNumber,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = request.getAttribute("schoolId") != null ? ((Number) request.getAttribute("schoolId")).intValue() : null;
        return CommonResult.ok(socialFeatureService.blindBoxShare(userId, schoolId, batchNumber));
    }

    @Operation(summary = "盲盒社交 - 获取拆盒记录")
    @GetMapping("/blind-box/unpack-records")
    public CommonResult<?> blindBoxGetUnpackRecords(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(socialFeatureService.blindBoxGetUnpackRecords(userId));
    }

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
