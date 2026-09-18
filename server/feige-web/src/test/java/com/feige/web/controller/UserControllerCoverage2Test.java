package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.user.service.LoginRecordService;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserSchoolService;
import com.feige.service.domain.user.service.VipService;
import com.feige.service.domain.user.service.impl.CheckInService;
import com.feige.service.domain.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserController：资料/关注/认证/签到/徽章 全分支
 */
class UserControllerCoverage2Test {

    @Mock private UserService userService;
    @Mock private FocusService focusService;
    @Mock private UserSchoolService userSchoolService;
    @Mock private VipService vipService;
    @Mock private LoginRecordService loginRecordService;
    @Mock private BbsConfigService bbsConfigService;
    @Mock private ContentService contentService;
    @Mock private MinorProtectionService minorProtectionService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private CheckInService checkInService;
    @Mock private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Mock private com.feige.common.security.RsaUtils rsaUtils;
    @Mock private HttpServletRequest request;

    private UserController controller;
    private User user;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new UserController(userService, focusService, userSchoolService, vipService,
                loginRecordService, bbsConfigService, contentService, minorProtectionService,
                redisTemplate, passwordEncoder, rsaUtils, checkInService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        user = new User();
        user.setUserId("u1");
        user.setScores(1200);
        user.setUserState(2);
        user.setNickName("nick");
        when(userService.getPublicUserInfo(anyString())).thenReturn(user);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void myProfile_and_level() {
        assertSame(user, controller.getMyProfile().getData());
        assertEquals(4, controller.getMyLevel().getData().getLevel());
        // user null → scores 0
        when(userService.getPublicUserInfo(anyString())).thenReturn(null);
        controller.getMyLevel();
    }

    @Test
    void getPublicProfile_branches() {
        when(userService.getPublicUserInfo("x")).thenReturn(null);
        assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), controller.getPublicProfile("x").getCode());
        when(userService.getPublicUserInfo("x")).thenReturn(user);
        when(userService.getById("x")).thenReturn(user);
        user.setHomepageView(9);
        assertEquals(9, controller.getPublicProfile("x").getData().getHomepageView());
        verify(userService).incrementHomepageView("x");
        // refreshed null
        when(userService.getById("x")).thenReturn(null);
        controller.getPublicProfile("x");
    }

    @Test
    void updateProfile_branches() {
        when(userService.getById("u1")).thenReturn(null);
        assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), controller.updateProfile(new UserController.UpdateProfileRequest()).getCode());

        when(userService.getById("u1")).thenReturn(user);
        when(userService.updateById(user)).thenReturn(true);
        UserController.UpdateProfileRequest req = new UserController.UpdateProfileRequest();
        req.setNickName("n");
        req.setSex(-1);
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.updateProfile(req).getCode());
        req.setSex(3);
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.updateProfile(req).getCode());
        req.setSex(1);
        req.setEmail("bad");
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.updateProfile(req).getCode());
        req.setEmail("");
        req.setHeadimgUrl("javascript:x");
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), controller.updateProfile(req).getCode());
        req.setHeadimgUrl("");
        req.setCity("gz");
        req.setIntroduction("hi");
        assertEquals("n", controller.updateProfile(req).getData().getNickName());
        verify(redisTemplate).delete("user:public:u1");
        // redis delete 抛异常 → 吞
        doThrow(new RuntimeException("redis down")).when(redisTemplate).delete("user:public:u1");
        req.setSex(2);
        controller.updateProfile(req);
        assertNull(controller.updateProfile(req).getData().getPassword());
    }

    @Test
    void follow_block() {
        Page<User> p = new Page<>(1, 20, 1);
        p.setRecords(List.of(user));
        // V57: follow 先查目标用户校验存在与 banFollow 标志
        when(userService.getById("u9")).thenReturn(user);
        controller.follow("u9");
        verify(focusService).follow("u1", "u9");
        controller.unfollow("u9");
        verify(focusService).unfollow("u1", "u9");
        when(focusService.isFollowing("u1", "u9")).thenReturn(true);
        assertTrue(controller.checkFollow("u9").getData());
        when(focusService.getFollowingList("u9", 1, 20)).thenReturn(p);
        assertEquals(1, controller.getFollowingList("u9", 1, 20).getData().getRecords().size());
        when(focusService.getFollowerList("u9", 1, 20)).thenReturn(p);
        controller.getFollowerList("u9", 1, 20);
        when(focusService.getFollowingCount("u9")).thenReturn(3L);
        when(focusService.getFollowerCount("u9")).thenReturn(4L);
        assertEquals(3L, controller.getFollowCount("u9").getData().followingCount());
    }

    @Test
    void submitVerification_branches() {
        UserController.VerificationRequest req = new UserController.VerificationRequest();
        req.setStuNum("s1");
        req.setRealName("n");
        req.setIdCardUrl("u");
        UserSchool existing = new UserSchool();
        // 收尾12修复: state 语义 — 0=待审核(拒绝重复提交) 1=已通过(拒绝重复提交) 2=已拒绝(允许重新提交)
        existing.setState(0);
        when(userSchoolService.getMyVerification("u1")).thenReturn(existing);
        assertEquals(ErrorCode.CONFLICT.getCode(), controller.submitVerification(req).getCode());
        existing.setState(1);
        assertEquals(ErrorCode.CONFLICT.getCode(), controller.submitVerification(req).getCode());
        existing.setState(2);
        UserSchool result = new UserSchool();
        when(userSchoolService.submitVerification("u1", 1, "s1", "n", "u")).thenReturn(result);
        assertSame(result, controller.submitVerification(req).getData());
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(userSchoolService.submitVerification("u1", null, "s1", "n", "u")).thenReturn(result);
        controller.submitVerification(req);
        controller.getMyVerification();
        when(userSchoolService.isVerified("u1")).thenReturn(true);
        assertTrue(controller.checkVerified().getData());
    }

    @Test
    void offlineVerification_branches() {
        UserController.OfflineVerificationRequest req = new UserController.OfflineVerificationRequest();
        req.setCode("1234");
        req.setRealName("n");
        when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.offlineVerification(req));
        when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn("9999");
        assertThrows(BusinessException.class, () -> controller.offlineVerification(req));
        when(bbsConfigService.getConfigValue("offline_verification_code", 1L)).thenReturn("1234");
        UserSchool result = new UserSchool();
        result.setId("5");
        when(userSchoolService.submitVerification("u1", 1, null, "n", null)).thenReturn(result);
        assertSame(result, controller.offlineVerification(req).getData());
        verify(userSchoolService).reviewVerification("5", true, "面对面认证通过");
        // result null
        when(userSchoolService.submitVerification("u1", 1, null, "n", null)).thenReturn(null);
        controller.offlineVerification(req);
    }

    @Test
    void streak_vip_account_minor() {
        when(loginRecordService.getConsecutiveLoginDays("u1")).thenReturn(7);
        when(loginRecordService.isFirstLoginToday("u1")).thenReturn(true);
        UserController.LoginStreakResponse resp = controller.getLoginStreak().getData();
        assertTrue(resp.isShowRewardPopup());
        assertEquals(7, resp.getRewardScore());
        when(loginRecordService.getConsecutiveLoginDays("u1")).thenReturn(2);
        assertFalse(controller.getLoginStreak().getData().isShowRewardPopup());

        Vip vip = new Vip();
        when(vipService.getMyVip("u1")).thenReturn(vip);
        assertSame(vip, controller.getMyVip().getData());
        UserController.VipActivateRequest ar = new UserController.VipActivateRequest();
        ar.setVipType(1);
        ar.setOrderNum("o1");
        when(vipService.activateVip("u1", 1, "o1")).thenReturn(vip);
        controller.activateVip(ar);
        when(vipService.isVip("u1")).thenReturn(false);
        assertFalse(controller.checkVip().getData());

        controller.deleteAccount();
        verify(userService).deleteAccount("u1");

        when(minorProtectionService.getMinorModeConfig()).thenReturn(Map.of("k", "v"));
        assertEquals("v", controller.getMinorModeConfig().getData().get("k"));
        when(minorProtectionService.isMinor("u1")).thenReturn(false);
        when(minorProtectionService.getContentFilterLevel("u1")).thenReturn(0);
        assertEquals(false, controller.getMinorStatus().getData().get("isMinor"));
    }

    @Test
    void achievements_stats_checkin() {
        Page<com.feige.service.domain.content.entity.Content> posts = new Page<>(1, 1, 10);
        when(contentService.getUserContents(1, 1, "u1", 0)).thenReturn(posts);
        when(focusService.getFollowerCount("u1")).thenReturn(60L);
        // 收尾13修复: 认证徽章判定改查 userSchoolService.isVerified
        when(userSchoolService.isVerified("u1")).thenReturn(true);
        List<UserController.AchievementBadge> badges = controller.getAchievements(request).getData();
        assertTrue(badges.stream().anyMatch(b -> "poster".equals(b.getId()) && b.isUnlocked()));
        assertTrue(badges.stream().anyMatch(b -> "social".equals(b.getId()) && b.isUnlocked()));
        assertTrue(badges.stream().anyMatch(b -> "verified".equals(b.getId()) && b.isUnlocked()));
        // getUserContents 抛 → 吞
        when(contentService.getUserContents(1, 1, "u1", 0)).thenThrow(new RuntimeException("db"));
        controller.getAchievements(request);

        when(request.getAttribute("userId")).thenReturn(null);
        doReturn(user).when(userService).getPublicUserInfo(null);
        doReturn(posts).when(contentService).getUserContents(1, 1, "u1", 0);
        var stats = controller.getUserStats(request).getData();
        assertEquals(1200, org.springframework.test.util.ReflectionTestUtils.getField(stats, "scores"));
        assertEquals(0, org.springframework.test.util.ReflectionTestUtils.getField(stats, "homepageView"));
        when(focusService.getFollowingCount("u1")).thenReturn(2L);
        controller.getUserStats(request);

        when(request.getAttribute("userId")).thenReturn("u1");
        when(checkInService.checkIn("u1")).thenReturn(5);
        when(checkInService.getCheckInStreak("u1")).thenReturn(3);
        assertEquals(5, controller.checkIn(request).getData().get("points"));
        when(checkInService.hasCheckedInToday("u1")).thenReturn(true);
        when(checkInService.getMonthCheckInCount("u1")).thenReturn(8);
        assertEquals(true, controller.checkinStatus(request).getData().get("checkedToday"));
    }

    private UserController.SecurityQuestionsRequest secQuestions(String encryptedCurrentPassword) {
        UserController.SecurityQuestionsRequest req = new UserController.SecurityQuestionsRequest();
        req.setQuestion1("母校全称？");
        req.setAnswer1("某大学");
        req.setQuestion2("入学年份？");
        req.setAnswer2("2021");
        req.setEncryptedCurrentPassword(encryptedCurrentPassword);
        return req;
    }

    @Test
    @DisplayName("V61: 当前密码不对时不得写入密保——绑定密保等于发一条忘记密码的通行证")
    void securityQuestionsBindingRequiresCorrectCurrentPassword() {
        user.setPassword("storedHash");
        when(userService.getById("u1")).thenReturn(user);
        when(rsaUtils.decrypt("enc")).thenReturn("wrong-password");
        when(passwordEncoder.matches("wrong-password", "storedHash")).thenReturn(false);

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(),
                controller.updateMySecurityQuestions(secQuestions("enc")).getCode());

        verify(userService, never()).updateById(any(User.class));
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    @DisplayName("V61: 密码解密失败同样拒绝；密码正确才把答案哈希后落库")
    void securityQuestionsBindingRejectsUndecryptablePasswordAndAcceptsValidOne() {
        user.setPassword("storedHash");
        when(userService.getById("u1")).thenReturn(user);
        when(rsaUtils.decrypt("garbage")).thenThrow(new RuntimeException("rsa"));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(),
                controller.updateMySecurityQuestions(secQuestions("garbage")).getCode());
        verify(userService, never()).updateById(any(User.class));

        when(rsaUtils.decrypt("enc")).thenReturn("right-password");
        when(passwordEncoder.matches("right-password", "storedHash")).thenReturn(true);
        when(passwordEncoder.encode("某大学")).thenReturn("h1");
        when(passwordEncoder.encode("2021")).thenReturn("h2");
        when(userService.updateById(any(User.class))).thenReturn(true);
        assertEquals(200, controller.updateMySecurityQuestions(secQuestions("enc")).getCode());
        verify(passwordEncoder).encode("某大学");
        verify(passwordEncoder).encode("2021");
    }
}
