package com.feige.web.controller;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.feige.common.constant.CommonConstants;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.common.security.TotpUtils;
import com.feige.service.domain.user.service.LoginRecordService;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.security.JwtBlacklistService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * E1修复: POST /v1/auth/logout 测试 —
 * 1. 有效 token 登出 → blacklistToken(剩余有效期) + 删除 refresh token key
 * 2. 验签失败(过期/伪造) → 不入黑名单，但仍删除 refresh key
 * 3. 无 Authorization 头（防御分支）→ 直接返回，零副作用
 *
 * 黑名单消费端已有覆盖: InfrastructureCoverageTest 断言 JwtAuthenticationFilter 在
 * isTokenValid=false 时拒绝认证（SecurityContext 不设置），即"黑名单后原 token 不可用"。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("登出端点测试(E1修复: access token 入黑名单 + 删除 refresh token)")
class AuthControllerLogoutTest {

    @Mock private UserService userService;
    @Mock private RsaUtils rsaUtils;
    @Mock private JwtUtils jwtUtils;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TotpUtils totpUtils;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private JwtBlacklistService jwtBlacklistService;
    @Mock private LoginRecordService loginRecordService;
    @Mock private HttpServletRequest httpRequest;

    private AuthController controller;

    @BeforeEach
    void setUp() {
        // P2: AuthController 构造器新增 CaptchaService —— 测试注入 mock（登录验证码用例内部自行打桩）
        controller = new AuthController(userService, rsaUtils, jwtUtils, passwordEncoder,
                totpUtils, redisTemplate, jwtBlacklistService, loginRecordService,
                org.mockito.Mockito.mock(com.feige.web.security.CaptchaService.class));
    }

    /** 构造 10 分钟后过期的 access token（供 JwtUtils.verify mock 返回） */
    private DecodedJWT validJwt(String token) {
        return JWT.decode(token);
    }

    @Test
    @DisplayName("有效token登出-应入黑名单(剩余有效期)并删除refresh token")
    void logout_blacklistsTokenAndDeletesRefresh() {
        String token = JWT.create().withExpiresAt(new Date(System.currentTimeMillis() + 600_000)).sign(Algorithm.none());
        when(httpRequest.getHeader("Authorization")).thenReturn("Bearer " + token);
        when(httpRequest.getAttribute("userId")).thenReturn("u1");
        DecodedJWT jwt = validJwt(token);
        when(jwtUtils.verify(token)).thenReturn(jwt);

        com.feige.common.result.CommonResult<Void> result = controller.logout(httpRequest);

        assertEquals(200, result.getCode());
        // access token 入黑名单（剩余有效期 > 0）
        verify(jwtBlacklistService).blacklistToken(eq(token), org.mockito.ArgumentMatchers.longThat(v -> v > 0));
        // refresh token 删除（阻断续期通道）
        verify(redisTemplate).delete(CommonConstants.REFRESH_TOKEN_KEY + "u1");
    }

    @Test
    @DisplayName("过期/伪造token登出-跳过黑名单但仍删除refresh token")
    void logout_invalidTokenStillDeletesRefresh() {
        when(httpRequest.getHeader("Authorization")).thenReturn("Bearer broken.token");
        when(httpRequest.getAttribute("userId")).thenReturn("u2");
        when(jwtUtils.verify("broken.token")).thenThrow(new RuntimeException("expired"));

        com.feige.common.result.CommonResult<Void> result = controller.logout(httpRequest);

        assertEquals(200, result.getCode());
        verify(jwtBlacklistService, never()).blacklistToken(anyString(), org.mockito.ArgumentMatchers.anyLong());
        verify(redisTemplate).delete(CommonConstants.REFRESH_TOKEN_KEY + "u2");
    }

    @Test
    @DisplayName("无Authorization头-防御分支直接返回且零副作用")
    void logout_noToken_noSideEffects() {
        when(httpRequest.getHeader("Authorization")).thenReturn(null);
        when(httpRequest.getAttribute("userId")).thenReturn(null);

        com.feige.common.result.CommonResult<Void> result = controller.logout(httpRequest);

        assertEquals(200, result.getCode());
        verify(jwtBlacklistService, never()).blacklistToken(anyString(), org.mockito.ArgumentMatchers.anyLong());
        verify(redisTemplate, never()).delete(anyString());
    }
}
