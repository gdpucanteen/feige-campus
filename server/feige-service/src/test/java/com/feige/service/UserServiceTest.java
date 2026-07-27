package com.feige.service;

import com.feige.common.security.JwtUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用户服务测试
 */
@SpringBootTest
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Tag("integration")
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
        String newAccessToken = userService.refreshToken(loginResult.refreshToken());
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
}
