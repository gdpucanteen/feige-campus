package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.RsaUtils;
import com.feige.service.domain.course.service.EduSystemService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * EduSystemController：登录导入 校验/RSA 解密/参数校验 全分支
 */
class EduSystemControllerCoverage2Test {

    @Mock private EduSystemService eduSystemService;
    @Mock private RsaUtils rsaUtils;
    @Mock private HttpServletRequest request;

    private EduSystemController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new EduSystemController(eduSystemService, rsaUtils);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
    }

    private EduSystemService.LoginRequest req() {
        EduSystemService.LoginRequest r = new EduSystemService.LoginRequest();
        r.setUsername("stu");
        r.setPassword("p1");
        return r;
    }

    @Test
    void getCaptcha() {
        EduSystemService.CaptchaResult captcha = mock(EduSystemService.CaptchaResult.class);
        when(eduSystemService.getCaptcha()).thenReturn(captcha);
        assertSame(captcha, controller.getCaptcha().getData());
    }

    @Test
    void loginImport_branches() throws Exception {
        // 未登录
        when(request.getAttribute("userId")).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), controller.loginImport(req(), request).getCode());
        when(request.getAttribute("userId")).thenReturn("u1");

        // 密码为空
        EduSystemService.LoginRequest r1 = req();
        r1.setPassword("");
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), controller.loginImport(r1, request).getCode());
        // 密码超长
        EduSystemService.LoginRequest r2 = req();
        r2.setPassword("x".repeat(600));
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), controller.loginImport(r2, request).getCode());
        // RSA 解密失败
        doThrow(new RuntimeException("bad")).when(rsaUtils).decrypt("p1");
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), controller.loginImport(req(), request).getCode());
        // 解密后为空
        doReturn("").when(rsaUtils).decrypt("p1");
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), controller.loginImport(req(), request).getCode());
        // 解密后超长
        doReturn("y".repeat(100)).when(rsaUtils).decrypt("p1");
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), controller.loginImport(req(), request).getCode());
        // 用户名为空
        doReturn("pw").when(rsaUtils).decrypt("p1");
        EduSystemService.LoginRequest r3 = req();
        r3.setUsername("");
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), controller.loginImport(r3, request).getCode());
        // 成功
        List<Map<String, Object>> courses = List.of(Map.of("name", "math"));
        when(eduSystemService.loginAndImport(any(), eq("u1"), eq(1))).thenReturn(courses);
        CommonResult<List<Map<String, Object>>> ok = controller.loginImport(req(), request);
        assertEquals(1, ok.getData().size());
        verify(eduSystemService).loginAndImport(any(), eq("u1"), eq(1));
        // schoolId null
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(eduSystemService.loginAndImport(any(), eq("u1"), isNull())).thenReturn(courses);
        controller.loginImport(req(), request);
    }
}
