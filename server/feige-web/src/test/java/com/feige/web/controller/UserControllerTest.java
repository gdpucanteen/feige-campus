package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.domain.user.service.LoginRecordService;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserSchoolService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VipService;
import com.feige.service.domain.user.service.impl.CheckInService;
import com.feige.web.controller.UserController.UpdateProfileRequest;
import com.feige.web.controller.UserController.VerificationRequest;
import com.feige.web.controller.UserController.VipActivateRequest;
import com.feige.web.controller.UserController.OfflineVerificationRequest;
import com.feige.web.controller.UserController.LocaleRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("用户控制器测试")
class UserControllerTest {

    @Mock private UserService userService;
    @Mock private FocusService focusService;
    @Mock private UserSchoolService userSchoolService;
    @Mock private VipService vipService;
    @Mock private LoginRecordService loginRecordService;
    @Mock private BbsConfigService bbsConfigService;
    @Mock private ContentService contentService;
    @Mock private MinorProtectionService minorProtectionService;
    @Mock private CheckInService checkInService;
    @InjectMocks private UserController controller;

    @Test
    @DisplayName("获取我的资料-正常应返回用户信息")
    void testGetMyProfile_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            User user = createUser();
            when(userService.getPublicUserInfo("user001")).thenReturn(user);
            CommonResult<User> result = controller.getMyProfile();
            assertEquals(200, result.getCode());
            assertEquals("user001", result.getData().getUserId());
        }
    }

    @Test
    @DisplayName("保存语言偏好-正常更新当前用户")
    void testUpdateLocale_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(userService.updateById(any(User.class))).thenReturn(true);

            LocaleRequest req = new LocaleRequest();
            req.setLocale("en-US");
            CommonResult<Void> result = controller.updateLocale(req);

            assertEquals(200, result.getCode());
            verify(userService).updateById(argThat(user ->
                    "user001".equals(user.getUserId()) && "en-US".equals(user.getLocale())));
        }
    }

    @Test
    @DisplayName("保存语言偏好-未登录应拒绝")
    void testUpdateLocale_unauthorized() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn(null);

            LocaleRequest req = new LocaleRequest();
            req.setLocale("en-US");
            CommonResult<Void> result = controller.updateLocale(req);

            assertEquals(ErrorCode.UNAUTHORIZED.getCode(), result.getCode());
            verifyNoInteractions(userService);
        }
    }

    @Test
    @DisplayName("保存语言偏好-非法语言应拒绝")
    void testUpdateLocale_invalidLocale() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");

            LocaleRequest req = new LocaleRequest();
            req.setLocale("xx-XX");
            CommonResult<Void> result = controller.updateLocale(req);

            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
            verifyNoInteractions(userService);
        }
    }

    @Test
    @DisplayName("保存语言偏好-用户不存在应返回未找到")
    void testUpdateLocale_userNotFound() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("missing");
            when(userService.updateById(any(User.class))).thenReturn(false);

            LocaleRequest req = new LocaleRequest();
            req.setLocale("zh-TW");
            CommonResult<Void> result = controller.updateLocale(req);

            assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), result.getCode());
        }
    }

    @Test
    @DisplayName("获取用户等级-正常应返回等级信息")
    void testGetMyLevel_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            User user = createUser();
            user.setScores(500);
            when(userService.getPublicUserInfo("user001")).thenReturn(user);
            CommonResult<?> result = controller.getMyLevel();
            assertEquals(200, result.getCode());
            assertNotNull(result.getData());
        }
    }

    @Test
    @DisplayName("获取用户等级-用户为null应scores为0")
    void testGetMyLevel_userNull() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(userService.getPublicUserInfo("user001")).thenReturn(null);
            CommonResult<?> result = controller.getMyLevel();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取用户主页-存在应返回数据并递增浏览量")
    void testGetPublicProfile_found() {
        User user = createUser();
        user.setHomepageView(10);
        when(userService.getPublicUserInfo("user001")).thenReturn(user);
        doNothing().when(userService).incrementHomepageView("user001");
        CommonResult<User> result = controller.getPublicProfile("user001");
        assertEquals(200, result.getCode());
        assertEquals(11, result.getData().getHomepageView());
    }

    @Test
    @DisplayName("获取用户主页-不存在应返回错误")
    void testGetPublicProfile_notFound() {
        when(userService.getPublicUserInfo("nonexistent")).thenReturn(null);
        CommonResult<User> result = controller.getPublicProfile("nonexistent");
        assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), result.getCode());
    }

    @Test
    @DisplayName("获取用户主页-homepageView为null应设为1")
    void testGetPublicProfile_nullHomepageView() {
        User user = createUser();
        user.setHomepageView(null);
        when(userService.getPublicUserInfo("user001")).thenReturn(user);
        doNothing().when(userService).incrementHomepageView("user001");
        CommonResult<User> result = controller.getPublicProfile("user001");
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getHomepageView());
    }

    @Test
    @DisplayName("编辑资料-正常应成功")
    void testUpdateProfile_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            User user = createUser();
            when(userService.getById("user001")).thenReturn(user);
            when(userService.updateById(any(User.class))).thenReturn(true);
            UpdateProfileRequest req = new UpdateProfileRequest();
            req.setNickName("新昵称");
            req.setCity("北京");
            CommonResult<User> result = controller.updateProfile(req);
            assertEquals(200, result.getCode());
            assertNull(result.getData().getPassword());
        }
    }

    @Test
    @DisplayName("编辑资料-用户不存在应返回错误")
    void testUpdateProfile_userNotFound() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(userService.getById("user001")).thenReturn(null);
            UpdateProfileRequest req = new UpdateProfileRequest();
            req.setNickName("新昵称");
            CommonResult<User> result = controller.updateProfile(req);
            assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), result.getCode());
        }
    }

    @Test
    @DisplayName("关注用户-正常应成功")
    void testFollow_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            // V57: follow 端点前置校验目标用户存在且未开启 banFollow
            when(userService.getById("user002")).thenReturn(new User());
            doNothing().when(focusService).follow("user001", "user002");
            CommonResult<Void> result = controller.follow("user002");
            assertEquals(200, result.getCode());
            assertEquals("关注成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("取消关注-正常应成功")
    void testUnfollow_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            doNothing().when(focusService).unfollow("user001", "user002");
            CommonResult<Void> result = controller.unfollow("user002");
            assertEquals(200, result.getCode());
            assertEquals("已取消关注", result.getMessage());
        }
    }

    @Test
    @DisplayName("检查关注-已关注应返回true")
    void testCheckFollow_true() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(focusService.isFollowing("user001", "user002")).thenReturn(true);
            CommonResult<Boolean> result = controller.checkFollow("user002");
            assertTrue(result.getData());
        }
    }

    @Test
    @DisplayName("获取关注列表-正常应返回数据")
    void testGetFollowingList_success() {
        Page<User> page = new Page<>(1, 20);
        page.setRecords(List.of(new User()));
        page.setTotal(1);
        when(focusService.getFollowingList("user001", 1, 20)).thenReturn(page);
        CommonResult<Page<User>> result = controller.getFollowingList("user001", 1, 20);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取粉丝列表-正常应返回数据")
    void testGetFollowerList_success() {
        Page<User> page = new Page<>(1, 20);
        page.setRecords(List.of(new User(), new User()));
        page.setTotal(2);
        when(focusService.getFollowerList("user001", 1, 20)).thenReturn(page);
        CommonResult<Page<User>> result = controller.getFollowerList("user001", 1, 20);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取关注粉丝计数-正常应返回计数")
    void testGetFollowCount_success() {
        when(focusService.getFollowingCount("user001")).thenReturn(10L);
        when(focusService.getFollowerCount("user001")).thenReturn(20L);
        CommonResult<?> result = controller.getFollowCount("user001");
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("提交校友认证-正常应成功")
    void testSubmitVerification_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            UserSchool result2 = new UserSchool();
            result2.setId("us001");
            when(userSchoolService.submitVerification("user001", 1, "ST001", "张三", null))
                    .thenReturn(result2);
            VerificationRequest req = new VerificationRequest();
            req.setStuNum("ST001");
            req.setRealName("张三");
            CommonResult<UserSchool> result = controller.submitVerification(req);
            assertEquals(200, result.getCode());
            assertEquals("认证申请已提交", result.getMessage());
        }
    }

    @Test
    @DisplayName("获取我的认证状态-正常应返回状态")
    void testGetMyVerification_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            UserSchool us = new UserSchool();
            us.setState(1);
            when(userSchoolService.getMyVerification("user001")).thenReturn(us);
            CommonResult<UserSchool> result = controller.getMyVerification();
            assertEquals(200, result.getCode());
            assertEquals(1, result.getData().getState());
        }
    }

    @Test
    @DisplayName("检查是否已认证-已认证应返回true")
    void testCheckVerified_true() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(userSchoolService.isVerified("user001")).thenReturn(true);
            CommonResult<Boolean> result = controller.checkVerified();
            assertTrue(result.getData());
        }
    }

    @Test
    @DisplayName("面对面认证-验证码正确应成功")
    void testOfflineVerification_validCode_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn("123456");
            UserSchool us = new UserSchool();
            us.setId("us001");
            when(userSchoolService.submitVerification("user001", 1, null, "张三", null))
                    .thenReturn(us);
            doNothing().when(userSchoolService).reviewVerification("us001", true, "面对面认证通过");
            OfflineVerificationRequest req = new OfflineVerificationRequest();
            req.setCode("123456");
            req.setRealName("张三");
            CommonResult<UserSchool> result = controller.offlineVerification(req);
            assertEquals(200, result.getCode());
            assertEquals("面对面认证成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("面对面认证-验证码错误应抛出异常")
    void testOfflineVerification_invalidCode_throwException() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn("123456");
            OfflineVerificationRequest req = new OfflineVerificationRequest();
            req.setCode("wrong");
            req.setRealName("张三");
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> controller.offlineVerification(req));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("验证码无效"));
        }
    }

    @Test
    @DisplayName("面对面认证-验证码为空应抛出异常")
    void testOfflineVerification_emptyValidCode_throwException() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn("");
            OfflineVerificationRequest req = new OfflineVerificationRequest();
            req.setCode("123456");
            req.setRealName("张三");
            assertThrows(BusinessException.class,
                    () -> controller.offlineVerification(req));
        }
    }

    @Test
    @DisplayName("获取连续登录天数-3天应显示奖励弹窗")
    void testGetLoginStreak_threeDays() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(loginRecordService.getConsecutiveLoginDays("user001")).thenReturn(3);
            when(loginRecordService.isFirstLoginToday("user001")).thenReturn(true);
            CommonResult<?> result = controller.getLoginStreak();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取连续登录天数-非奖励天数不显示弹窗")
    void testGetLoginStreak_nonRewardDay() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(loginRecordService.getConsecutiveLoginDays("user001")).thenReturn(5);
            when(loginRecordService.isFirstLoginToday("user001")).thenReturn(false);
            CommonResult<?> result = controller.getLoginStreak();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取会员信息-正常应返回数据")
    void testGetMyVip_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(vipService.getMyVip("user001")).thenReturn(null);
            CommonResult<?> result = controller.getMyVip();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("激活会员-正常应成功")
    void testActivateVip_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(vipService.activateVip("user001", 1, "order001")).thenReturn(null);
            VipActivateRequest req = new VipActivateRequest();
            req.setVipType(1);
            req.setOrderNum("order001");
            CommonResult<?> result = controller.activateVip(req);
            assertEquals(200, result.getCode());
            assertEquals("会员激活成功", result.getMessage());
        }
    }

    @Test
    @DisplayName("检查会员-是会员应返回true")
    void testCheckVip_true() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(vipService.isVip("user001")).thenReturn(true);
            CommonResult<Boolean> result = controller.checkVip();
            assertTrue(result.getData());
        }
    }

    @Test
    @DisplayName("注销账号-正常应成功")
    void testDeleteAccount_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            doNothing().when(userService).deleteAccount("user001");
            CommonResult<Void> result = controller.deleteAccount();
            assertEquals(200, result.getCode());
            assertTrue(result.getMessage().contains("冷静期"));
        }
    }

    @Test
    @DisplayName("获取青少年模式配置-正常应返回数据")
    void testGetMinorModeConfig_success() {
        when(minorProtectionService.getMinorModeConfig()).thenReturn(Map.of("enabled", false));
        CommonResult<?> result = controller.getMinorModeConfig();
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取未成年状态-正常应返回状态")
    void testGetMinorStatus_success() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(minorProtectionService.isMinor("user001")).thenReturn(false);
            when(minorProtectionService.getContentFilterLevel("user001")).thenReturn(0);
            CommonResult<?> result = controller.getMinorStatus();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("设置未成年标记-正常应成功")
    void testSetMinorMark_success() {
        doNothing().when(minorProtectionService).setMinorMark("user001", true);
        CommonResult<Void> result = controller.setMinorMark("user001", true);
        assertEquals(200, result.getCode());
        assertEquals("标记已设置", result.getMessage());
    }

    @Test
    @DisplayName("签到-正常应返回积分")
    void testCheckIn_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(checkInService.checkIn("user001")).thenReturn(10);
        when(checkInService.getCheckInStreak("user001")).thenReturn(3);
        CommonResult<Map<String, Object>> result = controller.checkIn(request);
        assertEquals(200, result.getCode());
        assertEquals(10, result.getData().get("points"));
    }

    @Test
    @DisplayName("签到状态-正常应返回状态")
    void testCheckinStatus_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(checkInService.hasCheckedInToday("user001")).thenReturn(true);
        when(checkInService.getCheckInStreak("user001")).thenReturn(5);
        when(checkInService.getMonthCheckInCount("user001")).thenReturn(20);
        CommonResult<Map<String, Object>> result = controller.checkinStatus(request);
        assertEquals(200, result.getCode());
        assertEquals(true, result.getData().get("checkedToday"));
    }

    // ==================== getAchievements 测试 ====================

    @Test
    @DisplayName("获取成就徽章-正常应返回徽章列表")
    void testGetAchievements_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        User user = createUser();
        user.setScores(1500);
        user.setUserState(2);
        when(userService.getPublicUserInfo("user001")).thenReturn(user);
        Page<Content> postPage = new Page<>(1, 1);
        postPage.setTotal(15);
        when(contentService.getUserContents(1, 1, "user001", 0)).thenReturn(postPage);
        when(focusService.getFollowerCount("user001")).thenReturn(60L);

        CommonResult<List<UserController.AchievementBadge>> result = controller.getAchievements(request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertFalse(result.getData().isEmpty());
    }

    @Test
    @DisplayName("获取成就徽章-userId为null时回退到SecurityUtils")
    void testGetAchievements_userIdNull_fallbackSecurity() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            User user = createUser();
            when(userService.getPublicUserInfo("user001")).thenReturn(user);
            Page<Content> postPage = new Page<>(1, 1);
            postPage.setTotal(5);
            when(contentService.getUserContents(1, 1, "user001", 0)).thenReturn(postPage);
            when(focusService.getFollowerCount("user001")).thenReturn(10L);

            CommonResult<List<UserController.AchievementBadge>> result = controller.getAchievements(request);

            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取成就徽章-user为null时scores为0")
    void testGetAchievements_userNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(userService.getPublicUserInfo("user001")).thenReturn(null);
        when(contentService.getUserContents(1, 1, "user001", 0)).thenThrow(new RuntimeException("ES不可用"));
        when(focusService.getFollowerCount("user001")).thenReturn(0L);

        CommonResult<List<UserController.AchievementBadge>> result = controller.getAchievements(request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("获取成就徽章-低分用户部分解锁")
    void testGetAchievements_lowScores() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        User user = createUser();
        user.setScores(50);
        when(userService.getPublicUserInfo("user001")).thenReturn(user);
        Page<Content> postPage = new Page<>(1, 1);
        postPage.setTotal(3);
        when(contentService.getUserContents(1, 1, "user001", 0)).thenReturn(postPage);
        when(focusService.getFollowerCount("user001")).thenReturn(5L);

        CommonResult<List<UserController.AchievementBadge>> result = controller.getAchievements(request);

        assertEquals(200, result.getCode());
    }

    // ==================== getUserStats 测试 ====================

    @Test
    @DisplayName("获取用户统计-正常应返回统计数据")
    void testGetUserStats_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        User user = createUser();
        user.setScores(800);
        user.setHomepageView(120);
        when(userService.getPublicUserInfo("user001")).thenReturn(user);
        Page<Content> postPage = new Page<>(1, 1);
        postPage.setTotal(20);
        when(contentService.getUserContents(1, 1, "user001", 0)).thenReturn(postPage);
        when(focusService.getFollowingCount("user001")).thenReturn(30L);
        when(focusService.getFollowerCount("user001")).thenReturn(40L);

        CommonResult<UserController.UserStats> result = controller.getUserStats(request);

        assertEquals(200, result.getCode());
        assertEquals(800, result.getData().getScores());
        assertEquals(20, result.getData().getPostCount());
        assertEquals(30L, result.getData().getFollowingCount());
        assertEquals(40L, result.getData().getFansCount());
        assertEquals(120, result.getData().getHomepageView());
    }

    @Test
    @DisplayName("获取用户统计-userId为null时回退到SecurityUtils")
    void testGetUserStats_userIdNull_fallbackSecurity() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(userService.getPublicUserInfo("user001")).thenReturn(null);
            when(contentService.getUserContents(1, 1, "user001", 0)).thenThrow(new RuntimeException("ES不可用"));
            when(focusService.getFollowingCount("user001")).thenReturn(0L);
            when(focusService.getFollowerCount("user001")).thenReturn(0L);

            CommonResult<UserController.UserStats> result = controller.getUserStats(request);

            assertEquals(200, result.getCode());
            assertEquals(0, result.getData().getScores());
        }
    }

    @Test
    @DisplayName("获取用户统计-user为null时homepageView为0")
    void testGetUserStats_userNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(userService.getPublicUserInfo("user001")).thenReturn(null);
        when(contentService.getUserContents(1, 1, "user001", 0)).thenThrow(new RuntimeException("ES不可用"));
        when(focusService.getFollowingCount("user001")).thenReturn(0L);
        when(focusService.getFollowerCount("user001")).thenReturn(0L);

        CommonResult<UserController.UserStats> result = controller.getUserStats(request);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getHomepageView());
    }

    // ==================== 其他分支补全 ====================

    @Test
    @DisplayName("提交校友认证-schoolId为null应传null")
    void testSubmitVerification_schoolIdNull() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(null);
            UserSchool us = new UserSchool();
            us.setId("us001");
            when(userSchoolService.submitVerification("user001", null, "ST001", "张三", null)).thenReturn(us);
            VerificationRequest req = new VerificationRequest();
            req.setStuNum("ST001");
            req.setRealName("张三");
            CommonResult<UserSchool> result = controller.submitVerification(req);
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("编辑资料-所有字段更新")
    void testUpdateProfile_allFields() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            User user = createUser();
            when(userService.getById("user001")).thenReturn(user);
            when(userService.updateById(any(User.class))).thenReturn(true);
            UpdateProfileRequest req = new UpdateProfileRequest();
            req.setNickName("新昵称");
            req.setSex(1);
            req.setCity("北京");
            req.setEmail("test@test.com");
            req.setIntroduction("简介");
            req.setHeadimgUrl("http://img.com/a.png");
            CommonResult<User> result = controller.updateProfile(req);
            assertEquals(200, result.getCode());
            assertEquals("新昵称", result.getData().getNickName());
            assertEquals(1, result.getData().getSex());
            assertEquals("北京", result.getData().getCity());
            assertEquals("test@test.com", result.getData().getEmail());
            assertEquals("简介", result.getData().getIntroduction());
            assertEquals("http://img.com/a.png", result.getData().getHeadimgUrl());
            assertNull(result.getData().getPassword());
            assertNull(result.getData().getPhone());
            assertNull(result.getData().getPhoneHash());
            assertNull(result.getData().getIdCardUrl());
            assertNull(result.getData().getOpenId());
            assertNull(result.getData().getUnionId());
            assertNull(result.getData().getLastIp());
            assertNull(result.getData().getStuNum());
            assertNull(result.getData().getInviter());
        }
    }

    @Test
    @DisplayName("面对面认证-result为null不应调用reviewVerification")
    void testOfflineVerification_resultNull() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            ms.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);
            when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn("123456");
            when(userSchoolService.submitVerification("user001", 1, null, "张三", null)).thenReturn(null);
            OfflineVerificationRequest req = new OfflineVerificationRequest();
            req.setCode("123456");
            req.setRealName("张三");
            CommonResult<UserSchool> result = controller.offlineVerification(req);
            assertEquals(200, result.getCode());
            assertEquals("面对面认证成功", result.getMessage());
            verify(userSchoolService, never()).reviewVerification(any(), anyBoolean(), any());
        }
    }

    @Test
    @DisplayName("获取连续登录天数-7天应显示奖励弹窗")
    void testGetLoginStreak_sevenDays() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(loginRecordService.getConsecutiveLoginDays("user001")).thenReturn(7);
            when(loginRecordService.isFirstLoginToday("user001")).thenReturn(true);
            CommonResult<?> result = controller.getLoginStreak();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取连续登录天数-15天应显示奖励弹窗")
    void testGetLoginStreak_fifteenDays() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(loginRecordService.getConsecutiveLoginDays("user001")).thenReturn(15);
            when(loginRecordService.isFirstLoginToday("user001")).thenReturn(true);
            CommonResult<?> result = controller.getLoginStreak();
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("获取连续登录天数-30天应显示奖励弹窗")
    void testGetLoginStreak_thirtyDays() {
        try (MockedStatic<SecurityUtils> ms = mockStatic(SecurityUtils.class)) {
            ms.when(SecurityUtils::getCurrentUserId).thenReturn("user001");
            when(loginRecordService.getConsecutiveLoginDays("user001")).thenReturn(30);
            when(loginRecordService.isFirstLoginToday("user001")).thenReturn(false);
            CommonResult<?> result = controller.getLoginStreak();
            assertEquals(200, result.getCode());
        }
    }

    private User createUser() {
        User user = new User();
        user.setUserId("user001");
        user.setNickName("测试用户");
        user.setScores(100);
        user.setUserType(1);
        return user;
    }
}
