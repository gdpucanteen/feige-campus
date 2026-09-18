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
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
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

    private static final java.util.Set<String> SUPPORTED_LOCALES = java.util.Set.of("zh-CN", "zh-TW", "en-US", "ja-JP");

    // P0修复: 登录记录逻辑下沉到LoginRecordService，不再直注Mapper
    private final UserService userService;
    private final FocusService focusService;
    private final UserSchoolService userSchoolService;
    private final VipService vipService;
    private final LoginRecordService loginRecordService;
    private final BbsConfigService bbsConfigService;
    private final ContentService contentService;
    private final com.feige.service.domain.user.service.MinorProtectionService minorProtectionService;
    private final StringRedisTemplate redisTemplate;
    // V61: 密保答案 BCrypt 哈希
    private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    // V61: 绑定密保前要用当前密码做二次确认，密码走 RSA 传输（与登录/重置同一套）
    private final com.feige.common.security.RsaUtils rsaUtils;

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

    @Operation(summary = "保存我的语言偏好")
    @PostMapping("/locale")
    @RateLimit(key = "user", limit = 10, window = 60, name = "user-locale")
    public CommonResult<Void> updateLocale(@RequestBody LocaleRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        if (userId == null || userId.isBlank()) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        if (req == null || req.getLocale() == null || !SUPPORTED_LOCALES.contains(req.getLocale())) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "不支持的语言");
        }
        User user = new User().setUserId(userId).setLocale(req.getLocale()).setUpdateTime(LocalDateTime.now());
        if (!userService.updateById(user)) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        return CommonResult.ok();
    }

    @Operation(summary = "获取用户公开主页")
    @GetMapping("/profile/{userId}")
    public CommonResult<User> getPublicProfile(@PathVariable String userId) {
        User user = userService.getPublicUserInfo(userId);
        if (user == null) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        // SEC-USER-CTL-03修复: 确保全部敏感字段已清空，防止 phone/openId/password 等泄露
        user.setPhone(null);
        user.setPhoneHash(null);
        user.setOpenId(null);
        user.setUnionId(null);
        user.setPassword(null);
        user.setIdCardUrl(null);
        user.setLastIp(null);
        user.setStuNum(null);
        user.setInviter(null);
        user.setEmail(null);
        // 修复Bug#27: 递增主页浏览量（原子操作）
        userService.incrementHomepageView(userId);
        // 修复Bug#157: 浏览量从DB重新查询，避免返回滞后值
        User refreshed = userService.getById(userId);
        if (refreshed != null && refreshed.getHomepageView() != null) {
            user.setHomepageView(refreshed.getHomepageView());
        } else {
            if (user.getHomepageView() == null) {
                user.setHomepageView(0);
            }
            user.setHomepageView(user.getHomepageView() + 1);
        }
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
        if (req.getSex() != null) {
            // 修复Bug#160: sex字段枚举校验 (0=未知, 1=男, 2=女)
            if (req.getSex() < 0 || req.getSex() > 2) {
                return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "性别值不合法");
            }
            user.setSex(req.getSex());
        }
        if (req.getCity() != null) user.setCity(req.getCity());
        // SEC-USER-CTL-02修复: 邮箱格式校验
        if (req.getEmail() != null) {
            if (!req.getEmail().isEmpty() && !req.getEmail().matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
                return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "邮箱格式不正确");
            }
            user.setEmail(req.getEmail());
        }
        if (req.getIntroduction() != null) user.setIntroduction(req.getIntroduction());
        if (req.getHeadimgUrl() != null) {
            // 修复Bug#159: headimgUrl URL格式校验，防止注入恶意链接
            if (!req.getHeadimgUrl().isEmpty()
                    && !req.getHeadimgUrl().matches("^https?://[A-Za-z0-9.-]+\\.[A-Za-z]{2,}.*$")) {
                return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "头像URL格式不正确");
            }
            user.setHeadimgUrl(req.getHeadimgUrl());
        }
        user.setUpdateTime(LocalDateTime.now());
        userService.updateById(user);

        // 修复Bug#156: 更新后清除Redis缓存，下次查询从DB获取最新数据
        try {
            redisTemplate.delete("user:public:" + userId);
        } catch (Exception e) {
            log.warn("清除用户缓存失败: userId={}, err={}", userId, e.getMessage());
        }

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

    // ==================== 隐私开关（V57: Taro↔后台一致性补齐） ====================

    @Operation(summary = "设置主页可见性")
    @PutMapping("/homepage-view")
    @RateLimit(key = "user", limit = 10, window = 60, name = "user-homepage-view")
    public CommonResult<Void> setHomepageView(@RequestBody HomepageViewRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        if (userId == null || userId.isBlank()) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        if (req == null || req.getVisible() == null || (req.getVisible() != 0 && req.getVisible() != 1)) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "visible 仅允许 0 或 1");
        }
        // 契约: visible=1 公开 / visible=0 隐藏 → noHomepageView 取反存储
        User user = new User().setUserId(userId)
                .setNoHomepageView(req.getVisible() == 1 ? 0 : 1)
                .setUpdateTime(LocalDateTime.now());
        if (!userService.updateById(user)) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        clearPublicUserCache(userId);
        return CommonResult.ok();
    }

    @Operation(summary = "设置禁止被关注")
    @PutMapping("/ban-follow")
    @RateLimit(key = "user", limit = 10, window = 60, name = "user-ban-follow")
    public CommonResult<Void> setBanFollow(@RequestBody BanFollowRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        if (userId == null || userId.isBlank()) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        if (req == null || req.getState() == null || (req.getState() != 0 && req.getState() != 1)) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "state 仅允许 0 或 1");
        }
        User user = new User().setUserId(userId)
                .setBanFollow(req.getState())
                .setUpdateTime(LocalDateTime.now());
        if (!userService.updateById(user)) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        clearPublicUserCache(userId);
        return CommonResult.ok();
    }

    /** 清除用户公开信息 Redis 缓存（与 updateProfile 保持同一缓存键） */
    private void clearPublicUserCache(String userId) {
        try {
            redisTemplate.delete("user:public:" + userId);
        } catch (Exception e) {
            log.warn("清除用户缓存失败: userId={}, err={}", userId, e.getMessage());
        }
    }

    // ==================== 密保问题（V61: 忘记密码免短信校验） ====================

    @Operation(summary = "获取我的密保问题")
    @GetMapping("/security-questions")
    public CommonResult<SecurityQuestionsResponse> getMySecurityQuestions() {
        String userId = SecurityUtils.getCurrentUserId();
        User user = userService.getById(userId);
        if (user == null) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        // 只回显问题明文，答案哈希永不回传
        return CommonResult.ok(new SecurityQuestionsResponse(
                StringUtils.hasText(user.getSecQuestion1()) ? user.getSecQuestion1() : "",
                StringUtils.hasText(user.getSecQuestion2()) ? user.getSecQuestion2() : ""));
    }

    @Operation(summary = "设置我的密保问题",
            description = "两道问题与答案均必填；答案 BCrypt 哈希存储。必须携带 RSA 加密的当前密码做二次确认。")
    @PutMapping("/security-questions")
    @RateLimit(key = "user", limit = 10, window = 60, name = "user-sec-questions")
    public CommonResult<Void> updateMySecurityQuestions(@Valid @RequestBody SecurityQuestionsRequest req) {
        String userId = SecurityUtils.getCurrentUserId();
        if (userId == null || userId.isBlank()) {
            return CommonResult.fail(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        if (req == null
                || !StringUtils.hasText(req.getQuestion1()) || !StringUtils.hasText(req.getAnswer1())
                || !StringUtils.hasText(req.getQuestion2()) || !StringUtils.hasText(req.getAnswer2())) {
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "问题与答案均不能为空");
        }
        User current = userService.getById(userId);
        if (current == null) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        // 绑定密保等于自助发一条"忘记密码"的通行证：只认登录态的话，一个被盗的 access token
        // 就能 设密保 → 走 /admin/forgot-password/reset 把密码改掉，且这次接管跨改密存活。
        // 因此这里必须再证明一次"他知道当前密码"。
        String currentPassword;
        try {
            currentPassword = rsaUtils.decrypt(req.getEncryptedCurrentPassword());
        } catch (Exception ex) {
            log.warn("密保问题绑定被拒: 当前密码解密失败 userId={}", userId);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "密码解密失败，请重新操作");
        }
        if (!StringUtils.hasText(currentPassword) || !passwordEncoder.matches(currentPassword, current.getPassword())) {
            log.warn("密保问题绑定被拒: 当前密码不正确 userId={}", userId);
            return CommonResult.fail(ErrorCode.VALIDATION_ERROR, "当前密码不正确");
        }
        User update = new User().setUserId(userId)
                .setSecQuestion1(req.getQuestion1().trim())
                .setSecAnswer1(passwordEncoder.encode(req.getAnswer1().trim()))
                .setSecQuestion2(req.getQuestion2().trim())
                .setSecAnswer2(passwordEncoder.encode(req.getAnswer2().trim()))
                .setUpdateTime(LocalDateTime.now());
        if (!userService.updateById(update)) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        clearPublicUserCache(userId);
        // 换密保是权限变更事件：留一条可追溯记录，事后排查"谁把这位管理员的密保改了"
        log.info("密保问题已更新: userId={}, 覆盖原密保={}", userId,
                StringUtils.hasText(current.getSecQuestion1()) || StringUtils.hasText(current.getSecQuestion2()));
        return CommonResult.ok();
    }

    // ==================== 关注/粉丝 ====================

    @Operation(summary = "关注用户")
    @PostMapping("/follow/{targetUserId}")
    public CommonResult<Void> follow(@PathVariable String targetUserId) {
        String userId = SecurityUtils.getCurrentUserId();
        // V57: 目标用户开启"禁止被关注"时服务端强制拒绝
        User target = userService.getById(targetUserId);
        if (target == null) {
            return CommonResult.fail(ErrorCode.USER_NOT_FOUND, "用户不存在");
        }
        if (target.getBanFollow() != null && target.getBanFollow() == 1) {
            return CommonResult.fail(ErrorCode.FORBIDDEN, "对方已禁止被关注");
        }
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
    // SEC-USER-CTL-01注释: 关注/粉丝列表是公开信息（与微博/抖音一致），
    // 允许查看任意用户的关注列表。如需限制，可添加好友关系校验。
    @GetMapping("/following/{userId}")
    public CommonResult<Page<User>> getFollowingList(
            @PathVariable String userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        Page<User> result = focusService.getFollowingList(userId, page, pageSize);
        // 修复Bug#162: 确保返回列表中所有用户的敏感字段已清空
        if (result.getRecords() != null) {
            result.getRecords().forEach(UserController::sanitizeUserFields);
        }
        return CommonResult.ok(result);
    }

    @Operation(summary = "获取粉丝列表")
    // SEC-USER-CTL-01注释: 同上，粉丝列表也是公开信息
    @GetMapping("/followers/{userId}")
    public CommonResult<Page<User>> getFollowerList(
            @PathVariable String userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        Page<User> result = focusService.getFollowerList(userId, page, pageSize);
        // 修复Bug#162: 确保返回列表中所有用户的敏感字段已清空
        if (result.getRecords() != null) {
            result.getRecords().forEach(UserController::sanitizeUserFields);
        }
        return CommonResult.ok(result);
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

        // 修复Bug#165: 防重复提交 — 检查已有认证记录状态
        // 收尾12修复: state 语义颠倒 — bbs_userschool.state: 0=待审核 1=已通过 2=已拒绝
        // （与 UserSchool 实体注释/UserSchoolServiceImpl.reviewVerification 一致）。
        // 原实现把 1 当"审核中"、2 当"已通过"，导致被拒(2)用户永远无法重新提交。
        UserSchool existing = userSchoolService.getMyVerification(userId);
        if (existing != null && existing.getState() != null && existing.getState() == 0) {
            return CommonResult.fail(ErrorCode.CONFLICT, "认证申请审核中，请勿重复提交");
        }
        if (existing != null && existing.getState() != null && existing.getState() == 1) {
            return CommonResult.fail(ErrorCode.CONFLICT, "已通过认证，无需重复提交");
        }
        // state==2(已拒绝) 允许重新提交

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

        // 修复Bug#164: 验证码不再混入学号字段，使用 null 作为学号
        // 面对面认证不需要学号，仅凭验证码通过即可
        UserSchool result = userSchoolService.submitVerification(
                userId,
                schoolId != null ? schoolId.intValue() : null,
                null, // 修复Bug#164: 不再将验证码作为学号传入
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
    // A2-5修复: 资金端点补限流（激活走真实支付订单号校验，限流防脚本高频碰撞订单号）
    // V8-R1/C表加固(dim-offensive): 3次/300s 收紧 — 防"付费激活→原路退款→再激活"高频循环滥用
    @RateLimit(key = "user", limit = 3, window = 300, name = "vip-activate")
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
        @Size(max = 30, message = "昵称不能超过30字")
        private String nickName;
        @Min(value = 0, message = "性别值不合法") @Max(value = 2, message = "性别值不合法")
        private Integer sex;
        @Size(max = 100, message = "城市不能超过100字")
        private String city;
        @Size(max = 100, message = "邮箱不能超过100字")
        private String email;
        @Size(max = 200, message = "简介不能超过200字")
        private String introduction;
        @Size(max = 500, message = "头像URL不能超过500字")
        private String headimgUrl;
    }

    @Data
    public static class VerificationRequest {
        @NotBlank @Size(max = 50, message = "学号不能超过50字")
        private String stuNum;
        @NotBlank @Size(max = 50, message = "姓名不能超过50字")
        private String realName;
        @Size(max = 500, message = "身份证URL不能超过500字")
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

    /**
     * 修复Bug#162: 统一清理用户敏感字段
     */
    private static void sanitizeUserFields(User user) {
        if (user == null) return;
        user.setPassword(null);
        user.setPhone(null);
        user.setPhoneHash(null);
        user.setOpenId(null);
        user.setUnionId(null);
        user.setIdCardUrl(null);
        user.setLastIp(null);
        user.setStuNum(null);
        user.setInviter(null);
        user.setEmail(null);
    }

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

        // 认证用户 — 收尾13修复: 徽章判定改查真实校友认证状态
        // （bbs_userschool.state=1，与 GET /verification/check 同口径）。
        // 原 userState==2 实为 bbs_user 的"封禁"状态（0正常/1禁言/2封禁/3注销冷静期/4已注销），
        // 已认证用户拿不到徽章，被封禁用户反而可能展示"已认证"。
        if (userSchoolService.isVerified(userId)) {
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
    public static class LocaleRequest {
        private String locale;
    }

    @Data
    public static class HomepageViewRequest {
        /** 1=主页公开, 0=主页隐藏 */
        private Integer visible;
    }

    @Data
    public static class SecurityQuestionsRequest {
        /** 密保问题1（明文，用于忘记密码时展示） */
        private String question1;
        /** 密保答案1（明文提交，服务端 BCrypt 哈希存储） */
        private String answer1;
        /** 密保问题2 */
        private String question2;
        /** 密保答案2 */
        private String answer2;
        /** 当前密码（RSA 加密，与登录/重置同口径）：绑定密保的二次确认，缺失即拒绝 */
        @NotBlank(message = "请携带当前密码以确认是本人在设置密保")
        private String encryptedCurrentPassword;
    }

    public record SecurityQuestionsResponse(String question1, String question2) {}

    @Data
    public static class BanFollowRequest {
        /** 1=禁止被关注, 0=允许被关注 */
        private Integer state;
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
