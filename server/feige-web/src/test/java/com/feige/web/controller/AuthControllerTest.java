package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.web.controller.AuthController.AdminLoginRequest;
import com.feige.web.controller.AuthController.PhoneLoginRequest;
import com.feige.web.controller.AuthController.RefreshRequest;
import com.feige.web.controller.AuthController.SmsCodeRequest;
import com.feige.web.controller.AuthController.WxLoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("认证控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class AuthControllerTest {

    @Mock private UserService userService;
    @Mock private RsaUtils rsaUtils;
    @Mock private JwtUtils jwtUtils;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private com.feige.service.domain.user.service.LoginRecordService loginRecordService;
    // V58: 图形验证码 — LENIENT 模式下统一 stub 为通过，既有用例专注各自被测分支
    @Mock private com.feige.web.security.CaptchaService captchaService;
    @Mock private HttpServletRequest httpRequest;
    @InjectMocks private AuthController controller;

    @org.junit.jupiter.api.BeforeEach
    void stubCaptchaForLegacyCases() {
        org.mockito.Mockito.when(captchaService.verifyAndConsume(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
    }

    private void setField(String name, String value) throws Exception {
        Field f = AuthController.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(controller, value);
    }

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        // V3-R1-6: 补写标记用 LambdaUpdateWrapper(User::getUserId/...) — 单测环境无 MyBatis 启动流程，
        // 必须手动注册 TableInfo，否则 lambda 列解析抛 "can not find lambda cache"，
        // 异常被 AuthController 写回的 try/catch 吞掉导致 update 无法触达 mock
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                User.class);
    }

    @Test
    @DisplayName("获取RSA公钥-正常应返回")
    void testGetPublicKey_success() {
        when(rsaUtils.getPublicKeyBase64()).thenReturn("MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA...");
        CommonResult<String> result = controller.getPublicKey();
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("微信登录-正常应返回Token")
    void testWxLogin_success() {
        UserService.LoginResult loginResult = new UserService.LoginResult(
                "access-token", "refresh-token", createUser(), false);
        when(userService.loginByWechat("code001", "wxAppId")).thenReturn(loginResult);
        WxLoginRequest req = new WxLoginRequest();
        req.setCode("code001");
        req.setSchoolAppId("wxAppId");
        CommonResult<?> result = controller.wxLogin(req);
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("微信登录-新用户需要选学校应返回needSelectSchool=true")
    void testWxLogin_needSelectSchool() {
        User user = createUser();
        user.setSchoolId(null);
        UserService.LoginResult loginResult = new UserService.LoginResult(
                "access-token", "refresh-token", user, true);
        when(userService.loginByWechat("code001", "wxAppId")).thenReturn(loginResult);
        WxLoginRequest req = new WxLoginRequest();
        req.setCode("code001");
        req.setSchoolAppId("wxAppId");
        CommonResult<?> result = controller.wxLogin(req);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发送手机验证码-正常应发送成功")
    void testSendSmsCode_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("192.168.1.1");
        doNothing().when(userService).sendSmsCode("encryptedPhone", "192.168.1.1");
        SmsCodeRequest req = new SmsCodeRequest();
        req.setEncryptedPhone("encryptedPhone");
        CommonResult<Void> result = controller.sendSmsCode(req, request);
        assertEquals(200, result.getCode());
        assertEquals("验证码已发送", result.getMessage());
    }

    @Test
    @DisplayName("手机号登录-正常应返回Token")
    void testPhoneLogin_success() {
        UserService.LoginResult loginResult = new UserService.LoginResult(
                "access-token", "refresh-token", createUser(), false);
        when(userService.loginByPhone("encryptedPhone", "123456")).thenReturn(loginResult);
        PhoneLoginRequest req = new PhoneLoginRequest();
        req.setEncryptedPhone("encryptedPhone");
        req.setCode("123456");
        CommonResult<?> result = controller.phoneLogin(req);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("刷新Token-正常应返回新Token")
    void testRefresh_success() {
        when(userService.refreshToken("refresh-token-001")).thenReturn(new UserService.RefreshResult("new-access-token", "new-refresh-token"));
        RefreshRequest req = new RefreshRequest();
        req.setRefreshToken("refresh-token-001");
        CommonResult<?> result = controller.refresh(req);
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("管理员登录-RSA解密失败应返回401")
    void testAdminLogin_rsaDecryptFail() {
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenThrow(new RuntimeException("decrypt error"));
        CommonResult<?> result = controller.adminLogin(req, httpRequest);
        assertEquals(401, result.getCode());
        assertTrue(result.getMessage().contains("用户名或密码错误"));
    }

    @Test
    @DisplayName("管理员登录-用户不存在应返回401")
    void testAdminLogin_userNotFound() {
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        when(userService.getOne(any(), eq(false))).thenReturn(null);
        // hmacSha256 is static, need mockStatic
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(null);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-密码为空应返回401")
    void testAdminLogin_passwordEmpty() {
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword(null);
        user.setUserId("admin001");
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-密码错误应返回401")
    void testAdminLogin_passwordWrong() {
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("wrongPassword");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("wrongPassword", "hashedPassword")).thenReturn(false);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-非管理员用户应返回401")
    void testAdminLogin_notAdmin() {
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(1);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
            assertTrue(result.getMessage().contains("用户名或密码错误"));
        }
    }

    @Test
    @DisplayName("管理员登录-userType=9超级管理员应成功")
    void testAdminLogin_superAdmin_success() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
            assertNotNull(result.getData());
            // V3-R1-6: userType=9 但 schoolId=1 且无显式标记 → 校级管理员保持 admin 角色
            verify(jwtUtils).generateAccessToken("admin001", "admin", 1L);
            verify(jwtUtils, never()).generateAccessToken(anyString(), eq("super_admin"), anyLong());
        }
    }

    @Test
    @DisplayName("管理员登录-白名单管理员userType=3应成功")
    void testAdminLogin_whitelistAdmin_success() throws Exception {
        setField("adminUserIds", "admin001,admin002");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(3);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
        }
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("管理员登录-短用户名(长度<=4)脱敏应返回****")
    void testAdminLogin_shortUsername() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("abc");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(null);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-通过手机号查到用户应成功")
    void testAdminLogin_phoneLookup_success() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("13800138000");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            // 第一次按userId查返回null，第二次按phoneHash查返回user
            when(userService.getOne(any(), eq(false))).thenReturn(null, user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-userSchoolId为null应默认0")
    void testAdminLogin_schoolIdNull() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        user.setSchoolId(null);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            // V3-R1-6: schoolId=null 命中平台哨兵 → role=super_admin + 补写显式标记
            when(jwtUtils.generateAccessToken("admin001", "super_admin", 0L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
            verify(jwtUtils).generateAccessToken("admin001", "super_admin", 0L);
            verify(userService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        }
    }

    @Test
    @DisplayName("管理员登录-isPlatformAdmin=true应签发super_admin且无需补写(V3-R1-6)")
    void testAdminLogin_platformAdminFlag_superAdminRole() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        user.setSchoolId(1); // 校级 schoolId，但显式标记为平台超管 → 标记优先于哨兵
        user.setIsPlatformAdmin(true);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "super_admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
            verify(jwtUtils).generateAccessToken("admin001", "super_admin", 1L);
            // 标记已存在 → 不做补写
            verify(userService, never()).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        }
    }

    @Test
    @DisplayName("管理员登录-schoolId=0哨兵应签发super_admin并补写显式标记(V3-R1-6)")
    void testAdminLogin_schoolId0Sentinel_superAdminRoleAndBackfill() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        user.setSchoolId(0);
        user.setIsPlatformAdmin(null); // 标记缺失（存量老数据）→ 哨兵兜底 + 自愈补写
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "super_admin", 0L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
            verify(jwtUtils).generateAccessToken("admin001", "super_admin", 0L);
            verify(userService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        }
    }

    @Test
    @DisplayName("管理员登录-校级管理员应签发admin且不补写(V3-R1-6)")
    void testAdminLogin_schoolScopedAdmin_roleAdminNoBackfill() throws Exception {
        setField("adminUserIds", "admin001");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(3);
        user.setSchoolId(1);
        user.setIsPlatformAdmin(false);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
            verify(jwtUtils).generateAccessToken("admin001", "admin", 1L);
            verify(jwtUtils, never()).generateAccessToken(anyString(), eq("super_admin"), anyLong());
            verify(userService, never()).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        }
    }

    @Test
    @DisplayName("管理员登录-userType=3但不在白名单应返回401")
    void testAdminLogin_userType3NotInWhitelist() throws Exception {
        setField("adminUserIds", "otherAdmin");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(3);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-adminUserIds含空字符串过滤后不在白名单")
    void testAdminLogin_adminUserIdsWithEmptyStrings() throws Exception {
        setField("adminUserIds", ", ,admin001,");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(3);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-userType=2应返回401")
    void testAdminLogin_userType2() throws Exception {
        setField("adminUserIds", "admin001");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(2);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-userType为null不应NPE且应返回401(收尾14修复)")
    void testAdminLogin_userTypeNull_noNpe() throws Exception {
        setField("adminUserIds", "admin001");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(null);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(401, result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-封禁账号应被拒绝(收尾14修复)")
    void testAdminLogin_bannedUser_rejected() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        user.setUserState(2);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(com.feige.common.result.ErrorCode.USER_BANNED.getCode(), result.getCode());
        }
        verify(jwtUtils, never()).generateAccessToken(anyString(), anyString(), anyLong());
    }

    @Test
    @DisplayName("管理员登录-已注销账号应被拒绝(收尾14修复)")
    void testAdminLogin_deletedUser_rejected() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        user.setUserState(4);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(com.feige.common.result.ErrorCode.USER_BANNED.getCode(), result.getCode());
        }
    }

    @Test
    @DisplayName("管理员登录-成功应写登录记录loginType=3(收尾14修复)")
    void testAdminLogin_success_recordsLogin() throws Exception {
        setField("adminUserIds", "");
        AdminLoginRequest req = new AdminLoginRequest();
        req.setUsername("admin001");
        req.setEncryptedPassword("encryptedPassword");
        when(rsaUtils.decrypt("encryptedPassword")).thenReturn("password123");
        User user = createUser();
        user.setPassword("hashedPassword");
        user.setUserId("admin001");
        user.setUserType(9);
        try (MockedStatic<RsaUtils> mockRsa = mockStatic(RsaUtils.class)) {
            mockRsa.when(() -> RsaUtils.hmacSha256(anyString(), anyString())).thenReturn("hash001");
            when(userService.getOne(any(), eq(false))).thenReturn(user);
            when(passwordEncoder.matches("password123", "hashedPassword")).thenReturn(true);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");
            CommonResult<?> result = controller.adminLogin(req, httpRequest);
            assertEquals(200, result.getCode());
        }
        verify(loginRecordService).recordLogin(eq("admin001"), eq(3), any(), any());
    }

    @Test
    @DisplayName("validateHmacSecret-非默认密钥应正常通过")
    void testValidateHmacSecret_nonDefault() throws Exception {
        setField("phoneHmacSecret", "prod-strong-secret-key");
        java.lang.reflect.Method m = AuthController.class.getDeclaredMethod("validateHmacSecret");
        m.setAccessible(true);
        m.invoke(controller);
    }

    private User createUser() {
        User user = new User();
        user.setUserId("user001");
        user.setNickName("测试用户");
        user.setHeadimgUrl("http://example.com/avatar.jpg");
        user.setSchoolId(1);
        user.setUserType(1);
        return user;
    }
}
