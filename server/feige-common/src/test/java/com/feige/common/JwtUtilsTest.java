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
    @DisplayName("verify-非法Token抛异常(COMMON-JWT-02修复)")
    void verify_invalidToken_throwsException() {
        // COMMON-JWT-02修复: verify() 现在抛异常而非返回null
        assertThrows(Exception.class, () -> jwtUtils.verify("invalid.token.here"));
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
    @DisplayName("Bug #102: AccessToken subject=access")
    void accessToken_hasCorrectSubject() {
        String token = jwtUtils.generateAccessToken("user001", "user", 1L);
        DecodedJWT jwt = jwtUtils.verify(token);
        assertEquals("access", jwt.getSubject());
    }

    @Test
    @DisplayName("Bug #102: RefreshToken subject=refresh")
    void refreshToken_hasCorrectSubject() {
        String token = jwtUtils.generateRefreshToken("user001");
        DecodedJWT jwt = jwtUtils.verifyRefreshToken(token);
        assertEquals("refresh", jwt.getSubject());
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
        // 创建一个立即过期的Token — 密钥长度必须 >= 32 bytes
        JwtUtils expiredJwt = new JwtUtils(
                "expired-access-secret-32bytes-min!",
                "expired-refresh-secret-32bytes-min!",
                0, 0, "feige-campus", "feige-api");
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

    @Test
    void verifyRefreshToken_nullOrBlank_throwsVerificationException() {
        assertThrows(Exception.class, () -> jwtUtils.verifyRefreshToken(null));
        assertThrows(Exception.class, () -> jwtUtils.verifyRefreshToken("   "));
    }

    @Test
    void getRoleAndSchoolId_invalidToken_returnNull() {
        assertNull(jwtUtils.getRole("bad-token"));
        assertNull(jwtUtils.getSchoolId("bad-token"));
    }

    @Test
    void constructor_rejectsMissingOrShortSecrets() {
        assertThrows(IllegalStateException.class, () -> new JwtUtils(
                null, "valid-refresh-secret-12345678901234567890", 10, 10,
                "issuer", "audience"));
        assertThrows(IllegalStateException.class, () -> new JwtUtils(
                "   ", "valid-refresh-secret-12345678901234567890", 10, 10,
                "issuer", "audience"));
        assertThrows(IllegalStateException.class, () -> new JwtUtils(
                "short", "valid-refresh-secret-12345678901234567890", 10, 10,
                "issuer", "audience"));
        assertThrows(IllegalStateException.class, () -> new JwtUtils(
                "valid-access-secret-12345678901234567890", "short", 10, 10,
                "issuer", "audience"));
    }

    @Test
    void tokenVerification_rejectsWrongIssuerAndAudience() {
        JwtUtils other = new JwtUtils(
                "test-access-secret-key-1234567890",
                "test-refresh-secret-key-different-0987654321",
                1800, 604800, "other-issuer", "other-audience");
        String token = other.generateAccessToken("user001", "user", 1L);

        assertThrows(Exception.class, () -> jwtUtils.verify(token));
        assertNull(jwtUtils.getUserId(token));
    }
}
