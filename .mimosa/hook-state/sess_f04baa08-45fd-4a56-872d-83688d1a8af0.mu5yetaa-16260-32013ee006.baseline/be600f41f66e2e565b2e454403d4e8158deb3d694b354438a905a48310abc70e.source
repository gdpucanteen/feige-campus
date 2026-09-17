package com.feige.common;

import com.feige.common.security.JwtUtils;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JWT工具类单元测试
 *
 * 覆盖核心安全逻辑:
 *  - 双Token生成与验证(Access/Refresh使用不同密钥)
 *  - Token过期处理
 *  - 非法Token拒绝
 *  - claim提取(userId/role/schoolId)
 */
@Tag("unit")
class JwtUtilsTest {

    private JwtUtils jwtUtils;

    @BeforeEach
    void setUp() {
        // 使用不同的密钥模拟生产配置
        jwtUtils = new JwtUtils(
                "test-access-secret-key-1234567890",
                "test-refresh-secret-key-different-0987654321",
                1800,   // 30分钟
                604800, // 7天
                "feige-campus",  // issuer
                "feige-api"      // audience
        );
    }

    @Test
    @DisplayName("generateAccessToken-生成有效Token并提取userId")
    void generateAccessToken_validToken_extractsUserId() {
        String token = jwtUtils.generateAccessToken("user001", "user", 1L);

        assertNotNull(token);
        String userId = jwtUtils.getUserId(token);
        assertEquals("user001", userId);
    }

    @Test
    @DisplayName("generateAccessToken-提取role和schoolId")
    void generateAccessToken_extractsRoleAndSchoolId() {
        String token = jwtUtils.generateAccessToken("user001", "admin", 5L);

        assertEquals("admin", jwtUtils.getRole(token));
        assertEquals(5L, jwtUtils.getSchoolId(token));
    }

    @Test
    @DisplayName("isValid-有效Token返回true")
    void isValid_validToken_returnsTrue() {
        String token = jwtUtils.generateAccessToken("user001", "user", 1L);
        assertTrue(jwtUtils.isValid(token));
    }

    @Test
    @DisplayName("isValid-非法Token返回false")
    void isValid_invalidToken_returnsFalse() {
        assertFalse(jwtUtils.isValid("invalid.token.here"));
    }

    @Test
    @DisplayName("isValid-null或空字符串返回false")
    void isValid_nullOrEmpty_returnsFalse() {
        assertFalse(jwtUtils.isValid(null));
        assertFalse(jwtUtils.isValid(""));
    }

    @Test
    @DisplayName("verify-非法Token返回null而非抛异常")
    void verify_invalidToken_returnsNull() {
        DecodedJWT result = jwtUtils.verify("invalid.token.here");
        assertNull(result);
    }

    @Test
    @DisplayName("generateRefreshToken-使用独立密钥签名")
    void generateRefreshToken_usesDifferentKey() {
        String refreshToken = jwtUtils.generateRefreshToken("user001");

        assertNotNull(refreshToken);
        // Refresh Token应能通过refresh验证
        String userId = jwtUtils.getUserIdFromRefreshToken(refreshToken);
        assertEquals("user001", userId);
    }

    @Test
    @DisplayName("Access Token不能用Refresh密钥验证(密钥隔离)")
    void accessToken_cannotBeVerifiedWithRefreshKey() {
        String accessToken = jwtUtils.generateAccessToken("user001", "user", 1L);
        // accessToken不应能通过refreshToken验证
        String userId = jwtUtils.getUserIdFromRefreshToken(accessToken);
        assertNull(userId);
    }

    @Test
    @DisplayName("Refresh Token不能用Access密钥验证(密钥隔离)")
    void refreshToken_cannotBeVerifiedWithAccessKey() {
        String refreshToken = jwtUtils.generateRefreshToken("user001");
        // refreshToken不应能通过access验证
        String userId = jwtUtils.getUserId(refreshToken);
        assertNull(userId);
    }

    @Test
    @DisplayName("getUserId-过期Token返回null")
    void getUserId_expiredToken_returnsNull() {
        // 创建一个立即过期的Token
        JwtUtils expiredJwt = new JwtUtils("secret", "refresh-secret", 0, 0, "feige-campus", "feige-api");
        String token = expiredJwt.generateAccessToken("user001", "user", 1L);

        assertNull(jwtUtils.getUserId(token));
        assertFalse(jwtUtils.isValid(token));
    }

    @Test
    @DisplayName("getUserIdFromRefreshToken-非法Token返回null")
    void getUserIdFromRefreshToken_invalidToken_returnsNull() {
        assertNull(jwtUtils.getUserIdFromRefreshToken("invalid.refresh.token"));
        assertNull(jwtUtils.getUserIdFromRefreshToken(null));
    }
}
