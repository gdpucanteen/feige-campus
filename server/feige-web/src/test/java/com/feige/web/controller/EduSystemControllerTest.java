package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.course.service.EduSystemService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("教务系统导入控制器测试")
class EduSystemControllerTest {

    @InjectMocks
    private EduSystemController eduSystemController;

    @Mock
    private EduSystemService eduSystemService;

    @Mock
    private com.feige.common.security.RsaUtils rsaUtils;

    @Mock
    private HttpServletRequest request;

    private EduSystemService.LoginRequest buildLoginRequest(String username, String password) {
        EduSystemService.LoginRequest req = new EduSystemService.LoginRequest();
        req.setUsername(username);
        req.setPassword(password);
        return req;
    }

    @Test
    @DisplayName("正常场景 - 获取教务系统登录验证码")
    void testGetCaptcha_success() {
        EduSystemService.CaptchaResult captcha = new EduSystemService.CaptchaResult();
        when(eduSystemService.getCaptcha()).thenReturn(captcha);

        CommonResult<EduSystemService.CaptchaResult> result = eduSystemController.getCaptcha();

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 登录教务系统并导入课表成功")
    void testLoginImport_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        EduSystemService.LoginRequest req = buildLoginRequest("student001", "password123");
        when(rsaUtils.decrypt(anyString())).thenReturn("password123");
        when(eduSystemService.loginAndImport(any(), eq("user001"), eq(1)))
                    .thenReturn(List.of(Map.of("course", "数学")));

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - userId为null时返回UNAUTHORIZED")
    void testLoginImport_userIdNull() {
        when(request.getAttribute("userId")).thenReturn(null);
        EduSystemService.LoginRequest req = buildLoginRequest("student001", "password123");

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(401, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 密码为空")
    void testLoginImport_emptyPassword() {
        when(request.getAttribute("userId")).thenReturn("user001");
        EduSystemService.LoginRequest req = buildLoginRequest("student001", "");

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 密码超长")
    void testLoginImport_passwordTooLong() {
        when(request.getAttribute("userId")).thenReturn("user001");
        EduSystemService.LoginRequest req = buildLoginRequest("student001", "a".repeat(65));
        when(rsaUtils.decrypt(anyString())).thenReturn("a".repeat(65));

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 账号为空")
    void testLoginImport_emptyUsername() {
        when(request.getAttribute("userId")).thenReturn("user001");
        EduSystemService.LoginRequest req = buildLoginRequest("", "password123");
        when(rsaUtils.decrypt(anyString())).thenReturn("password123");

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - schoolId为null时登录导入")
    void testLoginImport_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        EduSystemService.LoginRequest req = buildLoginRequest("student001", "password123");
        when(rsaUtils.decrypt(anyString())).thenReturn("password123");
        when(eduSystemService.loginAndImport(any(), eq("user001"), isNull()))
                    .thenReturn(List.of());

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("参数校验 - 密码为null")
    void testLoginImport_nullPassword() {
        when(request.getAttribute("userId")).thenReturn("user001");
        EduSystemService.LoginRequest req = buildLoginRequest("student001", null);

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 账号为null")
    void testLoginImport_nullUsername() {
        when(request.getAttribute("userId")).thenReturn("user001");
        EduSystemService.LoginRequest req = buildLoginRequest(null, "password123");
        when(rsaUtils.decrypt(anyString())).thenReturn("password123");

        CommonResult<List<Map<String, Object>>> result = eduSystemController.loginImport(req, request);

        assertEquals(400, result.getCode());
    }
}
