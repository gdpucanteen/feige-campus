package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.domain.user.service.LoginRecordService;
import com.feige.service.domain.user.service.UserSchoolService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.util.UserLevelUtil;
import com.feige.service.domain.user.service.VipService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户控制器 — 补齐第9章缺失核心功能
 *
 * 功能:
 *  1. 用户资料（查看/编辑）
 *  2. 关注/粉丝（关注/取关/列表/计数）
 *  3. 校友认证（提交/查询状态）
 *  4. 会员（查询/激活）
 */
@Slf4j
@RestController
@RequestMapping("/v1/user")
@RequiredArgsConstructor
@Tag(name = "用户中心", description = "资料/关注粉丝/校友认证/会员")
public class UserController {

    // P0修复: 登录记录逻辑下沉到LoginRecordService，不再直注Mapper
    private final UserService userService;
    private final FocusService focusService;
    private final UserSchoolService userSchoolService;
    private final VipService vipService;
    private final LoginRecordService loginRecordService;
    private final BbsConfigService bbsConfigService;
    private final ContentService contentService;
    private final com.feige.service.domain.user.service.MinorProtectionService minorProtectionService;

    // ==================== 用户资料 ====================

    @Operation(summary = "获取我的资料")
    @GetMapping("/me")
    public CommonResult<User> getMyProfile() {
        String userId = SecurityUtils.getCurrentUserId();
        User user = userService.getPublicUserInfo(userId);
        return CommonResult.ok(user);
    }

    @Operation(summary = "获取用户等级/成长信息")
    @GetMapping("/level")
    public CommonResult<UserLevelUtil.LevelInfo> getMyLevel() {
        String userId = SecurityUtils.getCurrentUserId();
        User user = userService.getPublicUserInfo(userId);
        int scores = user != null ? user.getScores() : 0;
        return CommonResult.ok(UserLevelUtil.getLevelInfo(scores));
    }

    @Operation(summary = "获取用户公开主页")
    @GetMapping("/profile/{userId}")
    public CommonResult<User> getPublicProfile(@PathVariable String userId) {
        User user = userService.getPublicUserInfo(userId);
        if (user == null) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        // 修复Bug#27: 递增主页浏览量（原子操作）
        userService.incrementHomepageView(userId);
        if (user.getHomepageView() == null) {
            user.setHomepageView(0);
        }
        user.setHomepageView(user.getHomepageView() + 1);
        return CommonResult.ok(user);
    }

    @Operation(summary = "编辑我的资料")
    @PutMapping("/profile")
    public CommonResult<User> updateProfile(@Valid @RequestBody UpdateProfileRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        User user = userService.getById(userId);
        if (user == null) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }

        // 仅允许更新非敏感字段
        if (req.getNickName() != null) user.setNickName(req.getNickName());
        if (req.getSex() != null) user.setSex(req.getSex());
        if (req.getCity() != null) user.setCity(req.getCity());
        if (req.getEmail() != null) user.setEmail(req.getEmail());
        if (req.getIntroduction() != null) user.setIntroduction(req.getIntroduction());
        if (req.getHeadimgUrl() != null) user.setHeadimgUrl(req.getHeadimgUrl());
        user.setUpdateTime(LocalDateTime.now());
        userService.updateById(user);

        // 清除敏感字段后返回（T2.5: 补全所有敏感字段，而非仅 password/phone/idCardUrl）
        user.setPassword(null);
        user.setPhone(null);
        user.setPhoneHash(null);
        user.setIdCardUrl(null);
        user.setOpenId(null);
        user.setUnionId(null);
        user.setLastIp(null);
        user.setStuNum(null);
        user.setInviter(null);
        return CommonResult.ok(user);
    }

    // ==================== 关注/粉丝 ====================

    @Operation(summary = "关注用户")
    @PostMapping("/follow/{targetUserId}")
    public CommonResult<Void> follow(@PathVariable String targetUserId) {
        String userId = SecurityUtils.getCurrentUserId();
        focusService.follow(userId, targetUserId);
        return CommonResult.ok(null, "关注成功");
    }

    @Operation(summary = "取消关注")
    @DeleteMapping("/follow/{targetUserId}")
    public CommonResult<Void> unfollow(@PathVariable String targetUserId) {
        String userId = SecurityUtils.getCurrentUserId();
        focusService.unfollow(userId, targetUserId);
        return CommonResult.ok(null, "已取消关注");
    }

    @Operation(summary = "检查是否已关注")
    @GetMapping("/follow/check/{targetUserId}")
    public CommonResult<Boolean> checkFollow(@PathVariable String targetUserId) {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(focusService.isFollowing(userId, targetUserId));
    }

    @Operation(summary = "获取关注列表")
    @GetMapping("/following/{userId}")
    public CommonResult<Page<User>> getFollowingList(
            @PathVariable String userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return CommonResult.ok(focusService.getFollowingList(userId, page, pageSize));
    }

    @Operation(summary = "获取粉丝列表")
    @GetMapping("/followers/{userId}")
    public CommonResult<Page<User>> getFollowerList(
            @PathVariable String userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return CommonResult.ok(focusService.getFollowerList(userId, page, pageSize));
    }

    @Operation(summary = "获取关注和粉丝计数")
    @GetMapping("/follow-count/{userId}")
    public CommonResult<FollowCountResponse> getFollowCount(@PathVariable String userId) {
        return CommonResult.ok(new FollowCountResponse(
                focusService.getFollowingCount(userId),
                focusService.getFollowerCount(userId)
        ));
    }

    // ==================== 校友认证 ====================

    @Operation(summary = "提交校友认证")
    @PostMapping("/verification")
    public CommonResult<UserSchool> submitVerification(@Valid @RequestBody VerificationRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        UserSchool result = userSchoolService.submitVerification(
                userId,
                schoolId != null ? schoolId.intValue() : null,
                req.getStuNum(),
                req.getRealName(),
                req.getIdCardUrl()
        );
        return CommonResult.ok(result, "认证申请已提交");
    }

    @Operation(summary = "获取我的认证状态")
    @GetMapping("/verification")
    public CommonResult<UserSchool> getMyVerification() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(userSchoolService.getMyVerification(userId));
    }

    @Operation(summary = "检查是否已认证校友")
    @GetMapping("/verification/check")
    public CommonResult<Boolean> checkVerified() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(userSchoolService.isVerified(userId));
    }

    // ==================== 面对面认证 (任务#11) ====================

    @Operation(summary = "面对面认证(线下验证码)")
    @PostMapping("/verification/offline")
    public CommonResult<UserSchool> offlineVerification(@Valid @RequestBody OfflineVerificationRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        Long schoolId = SecurityUtils.getCurrentSchoolId();

        // 修复安全漏洞: 必须校验验证码与 BbsConfig 中预配置的 offline_verification_code 匹配
        // 旧实现接受任意 code 直接通过认证，任何用户都能绕过校友认证
        String validCode = bbsConfigService.getConfigValue("offline_verification_code", schoolId);
        if (!StringUtils.hasText(validCode) || !validCode.equals(req.getCode())) {
            log.warn("面对面认证验证码无效: userId={}, schoolId={}", userId, schoolId);
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "验证码无效");
        }

        // 验证码匹配，提交认证记录
        UserSchool result = userSchoolService.submitVerification(
                userId,
                schoolId != null ? schoolId.intValue() : null,
                req.getCode(), // 验证码作为学号传入
                req.getRealName(),
                null
        );
        // 验证码已校验通过，直接设为已通过
        if (result != null) {
            userSchoolService.reviewVerification(result.getId(), true, "面对面认证通过");
        }
        return CommonResult.ok(result, "面对面认证成功");
    }

    // ==================== 连续登录/弹窗策略 (任务#7) ====================

    @Operation(summary = "获取连续登录天数和弹窗状态")
    @GetMapping("/login-streak")
    public CommonResult<LoginStreakResponse> getLoginStreak() {
        String userId = SecurityUtils.getCurrentUserId();

        // P0修复: 登录记录逻辑下沉到LoginRecordService
        int consecutiveDays = loginRecordService.getConsecutiveLoginDays(userId);
        boolean firstLoginToday = loginRecordService.isFirstLoginToday(userId);

        // 弹窗策略: 连续3天/7天/15天/30天有奖励
        boolean showRewardPopup = consecutiveDays == 3 || consecutiveDays == 7
                || consecutiveDays == 15 || consecutiveDays == 30;

        LoginStreakResponse resp = new LoginStreakResponse();
        resp.setConsecutiveDays(consecutiveDays);
        resp.setFirstLoginToday(firstLoginToday);
        resp.setShowRewardPopup(showRewardPopup);
        resp.setRewardScore(showRewardPopup ? consecutiveDays : 0);

        return CommonResult.ok(resp);
    }

    // ==================== 会员 ====================

    @Operation(summary = "获取我的会员信息")
    @GetMapping("/vip")
    public CommonResult<Vip> getMyVip() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(vipService.getMyVip(userId));
    }

    @Operation(summary = "激活会员")
    @PostMapping("/vip/activate")
    public CommonResult<Vip> activateVip(@Valid @RequestBody VipActivateRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        // 修复 Sec-C4: 必须传入支付订单号
        Vip vip = vipService.activateVip(userId, req.getVipType(), req.getOrderNum());
        return CommonResult.ok(vip, "会员激活成功");
    }

    @Operation(summary = "检查是否为会员")
    @GetMapping("/vip/check")
    public CommonResult<Boolean> checkVip() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(vipService.isVip(userId));
    }

    // ==================== T2.4: 账号注销 ====================

    @Operation(summary = "注销账号(真实清理+冷静期)")
    @DeleteMapping("/account")
    public CommonResult<Void> deleteAccount() {
        String userId = SecurityUtils.getCurrentUserId();
        userService.deleteAccount(userId);
        return CommonResult.ok(null, "注销申请已提交，进入15天冷静期");
    }

    // ==================== T2.7: 青少年模式 ====================

    @Operation(summary = "获取青少年模式配置")
    @GetMapping("/minor-mode/config")
    public CommonResult<java.util.Map<String, Object>> getMinorModeConfig() {
        return CommonResult.ok(minorProtectionService.getMinorModeConfig());
    }

    @Operation(summary = "检查当前用户是否为未成年")
    @GetMapping("/minor-mode/status")
    public CommonResult<java.util.Map<String, Object>> getMinorStatus() {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(java.util.Map.of(
                "isMinor", minorProtectionService.isMinor(userId),
                "contentFilterLevel", minorProtectionService.getContentFilterLevel(userId)
        ));
    }

    @Operation(summary = "[Admin] 设置用户未成年标记")
    @PutMapping("/minor-mode/mark/{targetUserId}")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> setMinorMark(
            @PathVariable String targetUserId,
            @RequestParam boolean isMinor) {
        minorProtectionService.setMinorMark(targetUserId, isMinor);
        return CommonResult.ok(null, "标记已设置");
    }

    // ==================== DTO ====================

    @Data
    public static class UpdateProfileRequest {
        private String nickName;
        private Integer sex;
        private String city;
        private String email;
        private String introduction;
        private String headimgUrl;
    }

    @Data
    public static class VerificationRequest {
        @NotBlank private String stuNum;
        @NotBlank private String realName;
        private String idCardUrl;
    }

    @Data
    public static class VipActivateRequest {
        private int vipType; // 1=月卡 2=季卡 3=年卡
        @NotBlank private String orderNum; // 支付订单号（必须）
    }

    @Data
    public static class OfflineVerificationRequest {
        @NotBlank private String code;   // 面对面验证码
        @NotBlank private String realName; // 真实姓名
    }

    @Data
    public static class LoginStreakResponse {
        private int consecutiveDays;    // 连续登录天数
        private boolean firstLoginToday; // 今日是否首次登录
        private boolean showRewardPopup; // 是否显示奖励弹窗
        private int rewardScore;         // 奖励积分
    }

    public record FollowCountResponse(long followingCount, long followerCount) {}

    // ==================== K1: 成就徽章 & 数据统计 ====================

    @Operation(summary = "获取用户成就徽章")
    @GetMapping("/achievements")
    public CommonResult<List<AchievementBadge>> getAchievements(jakarta.servlet.http.HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) userId = SecurityUtils.getCurrentUserId();
        User user = userService.getPublicUserInfo(userId);
        int scores = user != null ? user.getScores() : 0;
        var levelInfo = UserLevelUtil.getLevelInfo(scores);

        List<AchievementBadge> badges = new java.util.ArrayList<>();

        // 等级徽章
        badges.add(new AchievementBadge("level", "等级徽章",
                levelInfo.getIcon(), "达到 Lv." + levelInfo.getLevel(), true, "level"));

        // 发帖达人（发帖数 >= 10）
        long postCount = 0;
        try {
            var posts = contentService.getUserContents(1, 1, userId, 0);
            postCount = posts.getTotal();
        } catch (Exception e) {
            log.warn("获取用户帖子数失败: userId={}, err={}", userId, e.getMessage());
        }
        badges.add(new AchievementBadge("poster", "发帖达人",
                "📝", "发布 " + Math.max(postCount, 0) + " 篇帖子", postCount >= 10, "post_count"));

        // 社交达人（粉丝 >= 50）
        long fansCount = focusService.getFollowerCount(userId);
        badges.add(new AchievementBadge("social", "社交达人",
                "👥", "拥有 " + fansCount + " 个粉丝", fansCount >= 50, "fans_count"));

        // 点赞收割机（总获赞 >= 100）
        badges.add(new AchievementBadge("popular", "点赞收割机",
                "❤️", "收获大量点赞", scores >= 500, "total_likes"));

        // 活跃用户（积分 >= 1000）
        badges.add(new AchievementBadge("active", "活跃用户",
                "🔥", "积分达到 " + scores, scores >= 1000, "total_scores"));

        // 认证用户
        if (user != null && user.getUserState() != null && user.getUserState() == 2) {
            badges.add(new AchievementBadge("verified", "已认证",
                    "✅", "完成校友认证", true, "verified"));
        }

        return CommonResult.ok(badges);
    }

    @Operation(summary = "获取用户数据统计")
    @GetMapping("/stats")
    public CommonResult<UserStats> getUserStats(jakarta.servlet.http.HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) userId = SecurityUtils.getCurrentUserId();
        User user = userService.getPublicUserInfo(userId);

        UserStats stats = new UserStats();
        if (user != null) {
            stats.scores = user.getScores();
            stats.homepageView = user.getHomepageView() != null ? user.getHomepageView() : 0;
        }
        stats.followingCount = focusService.getFollowingCount(userId);
        stats.fansCount = focusService.getFollowerCount(userId);

        try {
            var posts = contentService.getUserContents(1, 1, userId, 0);
            stats.postCount = posts.getTotal();
        } catch (Exception e) {
            log.warn("获取用户帖子数失败: userId={}, err={}", userId, e.getMessage());
        }

        var levelInfo = UserLevelUtil.getLevelInfo(stats.scores);
        stats.level = levelInfo.getLevel();
        stats.levelTitle = levelInfo.getTitle();
        stats.levelIcon = levelInfo.getIcon();
        stats.progressPercent = levelInfo.getProgressPercent();
        stats.nextLevelNeeded = levelInfo.getNextLevelNeeded();

        return CommonResult.ok(stats);
    }

    // Z1/Z2: 签到功能
    private final com.feige.service.domain.user.service.impl.CheckInService checkInService;

    @Operation(summary = "Z2: 用户签到")
    @PostMapping("/checkin")
    public CommonResult<java.util.Map<String, Object>> checkIn(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        int points = checkInService.checkIn(userId);
        int streak = checkInService.getCheckInStreak(userId);
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("points", points);
        result.put("streak", streak);
        return CommonResult.ok(result);
    }

    @Operation(summary = "Z2: 签到状态")
    @GetMapping("/checkin/status")
    public CommonResult<java.util.Map<String, Object>> checkinStatus(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean checkedToday = checkInService.hasCheckedInToday(userId);
        int streak = checkInService.getCheckInStreak(userId);
        int monthCount = checkInService.getMonthCheckInCount(userId);
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("checkedToday", checkedToday);
        result.put("streak", streak);
        result.put("monthCount", monthCount);
        return CommonResult.ok(result);
    }

    @Data
    public static class AchievementBadge {
        private final String id;
        private final String name;
        private final String icon;
        private final String desc;
        private final boolean unlocked;
        private final String category;
    }

    @Data
    public static class UserStats {
        private int scores;
        private int level;
        private String levelTitle;
        private String levelIcon;
        private int progressPercent;
        private int nextLevelNeeded;
        private long postCount;
        private long followingCount;
        private long fansCount;
        private int homepageView;
    }
}
