package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.common.security.SecurityUtils;
import com.feige.common.security.TotpUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthControllerTwoFactorCoverageTest {

    @Mock private UserService userService;
    @Mock private RsaUtils rsaUtils;
    @Mock private JwtUtils jwtUtils;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TotpUtils totpUtils;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private com.feige.service.domain.user.service.LoginRecordService loginRecordService;
    @Mock private jakarta.servlet.http.HttpServletRequest httpRequest;
    @InjectMocks private AuthController controller;

    @Test
    void setup2FA_requiresAuthenticatedUser() {
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(null);

            CommonResult<?> result = controller.setup2FA();

            assertEquals(ErrorCode.UNAUTHORIZED.getCode(), result.getCode());
            verifyNoInteractions(redisTemplate, totpUtils);
        }
    }

    @Test
    void setup2FA_requiresAdminRole() {
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("admin-1");
            security.when(SecurityUtils::isAdmin).thenReturn(false);

            CommonResult<?> result = controller.setup2FA();

            assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
            verifyNoInteractions(redisTemplate, totpUtils);
        }
    }

    @Test
    void setup2FA_returnsExistingSecretWithoutReplacingIt() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn("EXISTINGSECRET");
        when(totpUtils.generateOtpAuthUrl("EXISTINGSECRET", "admin-1", "肥哥校园"))
                .thenReturn("otpauth://totp/肥哥校园:admin-1");

        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("admin-1");
            security.when(SecurityUtils::isAdmin).thenReturn(true);

            CommonResult<AuthController.TwoFactorSetupResponse> result = controller.setup2FA();

            assertEquals(200, result.getCode());
            assertNotNull(result.getData());
            assertEquals("EXISTINGSECRET", result.getData().secret());
            assertFalse(result.getData().isNew());
            verify(valueOperations, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
            verify(totpUtils, never()).generateSecret();
        }
    }

    @Test
    void setup2FA_generatesAndStoresNewSecretWithTenMinuteTtl() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn(null);
        when(totpUtils.generateSecret()).thenReturn("NEWSECRET");
        when(totpUtils.generateOtpAuthUrl("NEWSECRET", "admin-1", "肥哥校园"))
                .thenReturn("otpauth://totp/肥哥校园:admin-1");

        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("admin-1");
            security.when(SecurityUtils::isAdmin).thenReturn(true);

            CommonResult<AuthController.TwoFactorSetupResponse> result = controller.setup2FA();

            assertEquals(200, result.getCode());
            assertTrue(result.getData().isNew());
            verify(valueOperations).set("admin:totp:secret:admin-1", "NEWSECRET", 600, TimeUnit.SECONDS);
        }
    }

    @Test
    void verify2FA_pendingTokenRejectsExpiredToken() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:login:pending:expired")).thenReturn(null);
        AuthController.TwoFactorVerifyRequest request = request("expired", "123456");

        CommonResult<?> result = controller.verify2FA(request, httpRequest);

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), result.getCode());
        verify(valueOperations, never()).get("admin:totp:secret:any");
    }

    @Test
    void verify2FA_pendingTokenRequiresStoredSecret() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:login:pending:pending-1")).thenReturn("admin-1");
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn(null);

        CommonResult<?> result = controller.verify2FA(request("pending-1", "123456"), httpRequest);

        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), result.getCode());
        verify(totpUtils, never()).verifyCode(anyString(), anyString());
    }

    @Test
    void verify2FA_pendingTokenRejectsInvalidTotpAndBackupCode() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:login:pending:pending-1")).thenReturn("admin-1");
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn("SECRET");
        when(totpUtils.verifyCode("SECRET", "123456")).thenReturn(false);
        // 并发修复后 verifyBackupCode 以原子 DELETE 的返回值为准：false = 备用码不存在/已被消费
        when(redisTemplate.delete("admin:totp:backup:admin-1:123456")).thenReturn(false);

        CommonResult<?> result = controller.verify2FA(request("pending-1", "123456"), httpRequest);

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), result.getCode());
        verify(redisTemplate, never()).delete("admin:login:pending:pending-1");
    }

    @Test
    void verify2FA_pendingTokenAcceptsBackupCodeAndReturnsTokens() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:login:pending:pending-1")).thenReturn("admin-1");
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn("SECRET");
        when(totpUtils.verifyCode("SECRET", "123456")).thenReturn(false);
        // 并发修复后 verifyBackupCode 以原子 DELETE 的返回值为准（不再 hasKey 探测）
        when(redisTemplate.delete("admin:totp:backup:admin-1:123456")).thenReturn(true);
        when(userService.getById("admin-1")).thenReturn(adminUser());
        when(jwtUtils.generateAccessToken("admin-1", "admin", 7L)).thenReturn("access");
        when(jwtUtils.generateRefreshToken("admin-1")).thenReturn("refresh");

        CommonResult<?> result = controller.verify2FA(request("pending-1", "123456"), httpRequest);

        assertEquals(200, result.getCode());
        assertInstanceOf(AuthController.AdminLoginResponse.class, result.getData());
        verify(redisTemplate).delete("admin:totp:backup:admin-1:123456");
        verify(redisTemplate).delete("admin:login:pending:pending-1");
    }

    @Test
    void verify2FA_pendingTokenRejectsMissingUserAfterValidCode() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:login:pending:pending-1")).thenReturn("admin-1");
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn("SECRET");
        when(totpUtils.verifyCode("SECRET", "123456")).thenReturn(true);
        when(userService.getById("admin-1")).thenReturn(null);

        CommonResult<?> result = controller.verify2FA(request("pending-1", "123456"), httpRequest);

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), result.getCode());
        verify(redisTemplate).delete("admin:login:pending:pending-1");
    }

    @Test
    void verify2FA_setupFlowRequiresAuthenticatedUserAndSecret() {
        AuthController.TwoFactorVerifyRequest request = request(null, "123456");
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(null);
            CommonResult<?> unauthenticated = controller.verify2FA(request, httpRequest);
            assertEquals(ErrorCode.UNAUTHORIZED.getCode(), unauthenticated.getCode());

            security.when(SecurityUtils::getCurrentUserId).thenReturn("admin-1");
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn(null);
            CommonResult<?> missingSecret = controller.verify2FA(request, httpRequest);
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), missingSecret.getCode());
        }
    }

    @Test
    void verify2FA_setupFlowRejectsInvalidCode() {
        AuthController.TwoFactorVerifyRequest request = request(null, "123456");
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn("SECRET");
        when(totpUtils.verifyCode("SECRET", "123456")).thenReturn(false);
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("admin-1");

            CommonResult<?> result = controller.verify2FA(request, httpRequest);

            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
            verify(valueOperations, never()).set("admin:totp:enabled:admin-1", "1");
        }
    }

    @Test
    void verify2FA_setupFlowEnablesTwoFactorAndReturnsTenBackupCodes() {
        AuthController.TwoFactorVerifyRequest request = request(null, "123456");
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("admin:totp:secret:admin-1")).thenReturn("SECRET");
        when(totpUtils.verifyCode("SECRET", "123456")).thenReturn(true);
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("admin-1");

            CommonResult<?> result = controller.verify2FA(request, httpRequest);

            assertEquals(200, result.getCode());
            assertInstanceOf(AuthController.TwoFactorSetupConfirmResponse.class, result.getData());
            List<String> backupCodes = ((AuthController.TwoFactorSetupConfirmResponse) result.getData()).backupCodes();
            assertEquals(10, backupCodes.size());
            assertTrue(backupCodes.stream().allMatch(code -> code.matches("\\d{6}")));
            verify(valueOperations).set("admin:totp:enabled:admin-1", "1");
            verify(valueOperations).set("admin:totp:secret:admin-1", "SECRET");
            verify(valueOperations, times(10)).set(startsWith("admin:totp:backup:admin-1:"), eq("1"));
        }
    }

    private AuthController.TwoFactorVerifyRequest request(String pendingToken, String code) {
        AuthController.TwoFactorVerifyRequest request = new AuthController.TwoFactorVerifyRequest();
        request.setPendingToken(pendingToken);
        request.setCode(code);
        return request;
    }

    private User adminUser() {
        User user = new User();
        user.setUserId("admin-1");
        user.setNickName("Admin");
        user.setHeadimgUrl("avatar");
        user.setSchoolId(7);
        return user;
    }
}
