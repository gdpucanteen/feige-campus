package com.feige.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.result.CommonResult;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.LoginRecordService;
import com.feige.service.domain.user.service.UserService;
import com.feige.common.security.TotpUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AuthController.adminLogin 全分支：RSA 解密/手机号回退/密码校验/管理员校验/2FA 流程
 */
class AuthControllerCoverage2Test {

    @Mock private UserService userService;
    @Mock private RsaUtils rsaUtils;
    @Mock private JwtUtils jwtUtils;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TotpUtils totpUtils;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    // E1修复: 新增 JwtBlacklistService 依赖
    @Mock private com.feige.web.security.JwtBlacklistService jwtBlacklistService;
    @Mock private LoginRecordService loginRecordService;
    @Mock private HttpServletRequest httpRequest;

    private AuthController controller;
    private User admin;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // 收尾14修复: 构造器新增 loginRecordService 依赖；E1修复: 新增 jwtBlacklistService 依赖
        // P2: AuthController 构造器新增 CaptchaService —— 测试注入 mock
        com.feige.web.security.CaptchaService captchaService =
                org.mockito.Mockito.mock(com.feige.web.security.CaptchaService.class);
        // V58: 默认放行图形验证码，既有用例专注各自被测分支
        when(captchaService.verifyAndConsume(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        controller = new AuthController(userService, rsaUtils, jwtUtils, passwordEncoder, totpUtils, redisTemplate, jwtBlacklistService, loginRecordService,
                captchaService);
        ReflectionTestUtils.setField(controller, "phoneHmacSecret", "test-secret");
        ReflectionTestUtils.setField(controller, "adminUserIds", "a1,a2");
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        admin = new User();
        admin.setUserId("a1");
        admin.setPassword("$2a$10$hash");
        admin.setUserType(9);
        admin.setSchoolId(3);
        admin.setNickName("admin");
        admin.setHeadimgUrl("http://img");
        doReturn(admin).when(userService).getOne(any(LambdaQueryWrapper.class), eq(false));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(jwtUtils.generateAccessToken(anyString(), anyString(), anyLong())).thenReturn("AT");
        when(jwtUtils.generateRefreshToken(anyString())).thenReturn("RT");
    }

    private AuthController.AdminLoginRequest req(String username, String encrypted) {
        AuthController.AdminLoginRequest r = new AuthController.AdminLoginRequest();
        r.setUsername(username);
        r.setEncryptedPassword(encrypted);
        return r;
    }

    @Test
    void rsaDecryptFailure_unauthorized() throws Exception {
        when(rsaUtils.decrypt("enc")).thenThrow(new RuntimeException("bad"));
        CommonResult<?> r = controller.adminLogin(req("admin1", "enc"), httpRequest);
        assertEquals(401, r.getCode());
    }

    @Test
    void shortUsername_andPhoneFallback() {
        // 短用户名（≤4）masked 分支
        when(rsaUtils.decrypt("enc")).thenReturn("pw");
        // 手机号格式：phoneHash 查不到 → userId 回退查不到 → 用户不存在
        doReturn(null).when(userService).getOne(any(LambdaQueryWrapper.class), eq(false));
        CommonResult<?> r = controller.adminLogin(req("13800138000", "enc"), httpRequest);
        assertEquals(401, r.getCode());
        verify(userService, times(2)).getOne(any(LambdaQueryWrapper.class), eq(false));
        // 非手机号：直接 userId 查不到
        CommonResult<?> r2 = controller.adminLogin(req("abc", "enc"), httpRequest);
        assertEquals(401, r2.getCode());
    }

    @Test
    void emptyPassword_andWrongPassword() {
        when(rsaUtils.decrypt("enc")).thenReturn("pw");
        User u = new User();
        u.setUserId("a1");
        u.setPassword(null);
        u.setUserType(9);
        doReturn(u).when(userService).getOne(any(LambdaQueryWrapper.class), eq(false));
        assertEquals(401, controller.adminLogin(req("a1", "enc"), httpRequest).getCode());

        u.setPassword("hash");
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        assertEquals(401, controller.adminLogin(req("a1", "enc"), httpRequest).getCode());
    }

    @Test
    void notAdmin_userTypeAndWhitelist() {
        when(rsaUtils.decrypt("enc")).thenReturn("pw");
        User u = new User();
        u.setUserId("a9");
        u.setPassword("hash");
        u.setUserType(1);
        doReturn(u).when(userService).getOne(any(LambdaQueryWrapper.class), eq(false));
        // userType=1 非管理员
        assertEquals(401, controller.adminLogin(req("a9", "enc"), httpRequest).getCode());
        // userType=3 但不在白名单 → 拒绝
        u.setUserType(3);
        assertEquals(401, controller.adminLogin(req("a9", "enc"), httpRequest).getCode());
        // userType=3 且在白名单 → 通过
        u.setUserId("a2");
        when(jwtUtils.generateAccessToken(anyString(), anyString(), anyLong())).thenReturn("AT");
        CommonResult<?> ok = controller.adminLogin(req("a2", "enc"), httpRequest);
        assertTrue(ok.isSuccess());
        assertEquals("AT", ((AuthController.AdminLoginResponse) ok.getData()).accessToken());
    }

    @Test
    void twoFactorEnabled_pendingToken() {
        when(rsaUtils.decrypt("enc")).thenReturn("pw");
        when(redisTemplate.hasKey("admin:totp:enabled:a1")).thenReturn(true);
        CommonResult<?> r = controller.adminLogin(req("a1", "enc"), httpRequest);
        assertTrue(r.isSuccess());
        assertTrue(((AuthController.AdminLoginPendingResponse) r.getData()).twoFactorRequired());
        verify(valueOps).set(startsWith("admin:login:pending:"), eq("a1"), eq(300L), any());
    }

    @Test
    void success_directToken() {
        when(rsaUtils.decrypt("enc")).thenReturn("pw");
        when(redisTemplate.hasKey("admin:totp:enabled:a1")).thenReturn(false);
        CommonResult<?> r = controller.adminLogin(req("a1", "enc"), httpRequest);
        assertTrue(r.isSuccess());
        AuthController.AdminLoginResponse resp = (AuthController.AdminLoginResponse) r.getData();
        assertEquals("a1", resp.userId());
        assertEquals(3L, resp.schoolId());
    }
}
