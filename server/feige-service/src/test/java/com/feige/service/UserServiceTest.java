package com.feige.service;

import com.feige.common.security.JwtUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用户服务测试
 */
@SpringBootTest
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Tag("integration")
@EnabledIfEnvironmentVariable(named = "INTEGRATION_TEST", matches = "true")
class UserServiceTest {

    @Autowired
    private UserService userService;

    @Autowired
    private JwtUtils jwtUtils;

    private static String testUserId;

    @Test
    @Order(1)
    @DisplayName("微信登录-新用户注册")
    void testWxLoginNewUser() {
        UserService.LoginResult result = userService.loginByWechat("test_code_001", "test_app_id");
        assertNotNull(result);
        assertNotNull(result.accessToken());
        assertNotNull(result.refreshToken());
        assertNotNull(result.user());
        assertNotNull(result.user().getUserId());
        assertEquals(0, result.user().getUserState());
        testUserId = result.user().getUserId();
    }

    @Test
    @Order(2)
    @DisplayName("获取用户公开信息")
    void testGetPublicUserInfo() {
        if (testUserId == null) testUserId = userService.loginByWechat("test_code_001", "test_app_id").user().getUserId();
        User user = userService.getPublicUserInfo(testUserId);
        assertNotNull(user);
        assertNull(user.getPassword()); // 敏感信息应被清除
        assertNull(user.getPhone());
    }

    @Test
    @Order(3)
    @DisplayName("刷新Token")
    void testRefreshToken() {
        if (testUserId == null) testUserId = userService.loginByWechat("test_code_001", "test_app_id").user().getUserId();
        UserService.LoginResult loginResult = userService.loginByWechat("test_code_002", "test_app_id");
        String newAccessToken = userService.refreshToken(loginResult.refreshToken()).accessToken();
        assertNotNull(newAccessToken);
        assertTrue(jwtUtils.isValid(newAccessToken));
    }

    @Test
    @Order(4)
    @DisplayName("分页查询用户")
    void testPageUsers() {
        var page = userService.pageUsers(1, 10, null, null);
        assertNotNull(page);
        assertTrue(page.getRecords().size() <= 10);
    }

    @Test
    @Order(5)
    @DisplayName("增加主页浏览量")
    void testIncrementHomepageView() {
        if (testUserId == null) testUserId = userService.loginByWechat("test_code_001", "test_app_id").user().getUserId();
        userService.incrementHomepageView(testUserId);
        User user = userService.getPublicUserInfo(testUserId);
        assertNotNull(user);
    }

    @Test
    @Order(6)
    @DisplayName("重复登录返回相同用户ID")
    void testDuplicateLogin() {
        UserService.LoginResult r1 = userService.loginByWechat("test_code_dup", "test_app_id");
        UserService.LoginResult r2 = userService.loginByWechat("test_code_dup", "test_app_id");
        assertEquals(r1.user().getUserId(), r2.user().getUserId());
    }

    @Test
    @Order(7)
    @DisplayName("获取用户信息-不存在用户返回null或抛异常")
    void testGetPublicUserInfo_notExist() {
        User user = userService.getPublicUserInfo("non_existent_user_999");
        // 不存在时返回null或抛异常都是合理行为
        assertTrue(user == null || user.getUserId() == null);
    }

    @Test
    @Order(8)
    @DisplayName("分页查询-第二页")
    void testPageUsers_secondPage() {
        var page = userService.pageUsers(2, 5, null, null);
        assertNotNull(page);
        assertTrue(page.getRecords().size() <= 5);
    }

    @Test
    @Order(9)
    @DisplayName("刷新Token-无效refreshToken抛异常")
    void testRefreshToken_invalid() {
        assertThrows(Exception.class, () -> userService.refreshToken("invalid_refresh_token"));
    }

    @Test
    @Order(10)
    @DisplayName("分页查询-按关键词搜索")
    void testPageUsers_withKeyword() {
        var page = userService.pageUsers(1, 10, "测试", null);
        assertNotNull(page);
    }
}
