package com.feige.service;

import com.feige.common.constant.CommonConstants;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.SmsService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.config.SchoolEncryptConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 用户服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - loginByWechat: 新用户自动注册/老用户登录/封禁用户拒绝
 *  - loginByPhone: RSA解密失败/验证码过期/验证码错误/爆破防护/用户不存在/封禁拒绝
 *  - sendSmsCode: RSA解密失败/手机号限频/IP限频/正常发送
 *  - refreshToken: 无效Token/缓存不匹配/普通用户/管理员角色
 *  - getPublicUserInfo: 不存在/敏感信息脱敏
 *  - pageUsers: 关键词搜索/状态过滤
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class UserServiceUnitTest extends MybatisPlusTestBase {

    @Mock private UserMapper userMapper;
    @Mock private JwtUtils jwtUtils;
    @Mock private RsaUtils rsaUtils;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SchoolMapper schoolMapper; // 构造器新增依赖
    @Mock private SmsService smsService;     // 构造器新增依赖
    @Mock private ObjectMapper objectMapper; // 构造器新增依赖
    @Mock private UserLevelService userLevelService; // P2: 构造器新增依赖
    @Mock private com.feige.service.config.BusinessMetrics businessMetrics; // P3: 业务指标

    private UserServiceImpl userService;

    @BeforeEach
    void setUp() {
        // 手动创建实例确保依赖正确注入
        userService = spy(new UserServiceImpl(jwtUtils, rsaUtils, redisTemplate, objectMapper, schoolMapper, smsService, userLevelService, businessMetrics));
        ReflectionTestUtils.setField(userService, "baseMapper", userMapper);
        ReflectionTestUtils.setField(userService, "phoneHmacSecret", "test-hmac-secret-key-32chars!!!");
        ReflectionTestUtils.setField(userService, "activeProfile", "dev");
        ReflectionTestUtils.setField(userService, "defaultAppId", "");
        ReflectionTestUtils.setField(userService, "defaultAppSecret", "");
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        // selectOne 是 default 方法，内部调用 selectList
        lenient().when(userMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        lenient().doReturn(null).when(userService).getOne(any(Wrapper.class));
    }

    // ==================== loginByWechat ====================

    @Nested
    @DisplayName("loginByWechat 微信登录")
    class LoginByWechatTests {

        @Test
        @DisplayName("新用户首次登录: 自动注册并返回双Token")
        void newUser_autoRegister_returnsTokens() {
            // dev环境 + 空AppId → wxCode2Session返回 mock_open_id_ + code
            when(userMapper.selectList(any())).thenReturn(java.util.Collections.emptyList()); // 用户不存在
            when(userMapper.insert(any(User.class))).thenReturn(1); // save成功
            when(userMapper.updateById(any(User.class))).thenReturn(1); // updateById成功
            when(jwtUtils.generateAccessToken(anyString(), anyString(), anyLong())).thenReturn("access-token");
            when(jwtUtils.generateRefreshToken(anyString())).thenReturn("refresh-token");

            UserService.LoginResult result = userService.loginByWechat("test_code_001", "test_app_id");

            assertNotNull(result);
            assertEquals("access-token", result.accessToken());
            assertEquals("refresh-token", result.refreshToken());
            assertNotNull(result.user());
            assertNotNull(result.user().getUserId());
            assertEquals(0, result.user().getUserState());
            assertEquals(0, result.user().getScores());
            assertEquals(0, result.user().getPlateNum());
            assertEquals(0, result.user().getHomepageView());

            // 验证refreshToken被缓存到Redis
            verify(valueOperations).set(
                    eq(CommonConstants.REFRESH_TOKEN_KEY + result.user().getUserId()),
                    eq("refresh-token"),
                    any(Duration.class));
        }

        @Test
        @DisplayName("老用户登录: 不重复注册，更新登录时间")
        void existingUser_noDuplicateRegister_updatesLoginTime() {
            User existingUser = new User();
            existingUser.setUserId("user001");
            existingUser.setOpenId("mock_open_id_test_code_002");
            existingUser.setUserState(0);
            existingUser.setSchoolId(5);

            doReturn(existingUser).when(userService).getOne(any(Wrapper.class));
            when(userMapper.updateById(any(User.class))).thenReturn(1);
            when(jwtUtils.generateAccessToken("user001", "user", 5L)).thenReturn("access-token");
            when(jwtUtils.generateRefreshToken("user001")).thenReturn("refresh-token");

            UserService.LoginResult result = userService.loginByWechat("test_code_002", "test_app_id");

            assertNotNull(result);
            assertEquals("user001", result.user().getUserId());
            assertNotNull(result.user().getLastLoginTime()); // 登录时间被更新
            // 不应调用insert（不重复注册）
            verify(userMapper, never()).insert(any(User.class));
        }

        @Test
        @DisplayName("被封禁用户(userState=2)登录时抛出USER_BANNED异常")
        void bannedUser_throwsUserBanned() {
            User bannedUser = new User();
            bannedUser.setUserId("user002");
            bannedUser.setOpenId("mock_open_id_test_code_003");
            bannedUser.setUserState(2); // 封禁

            doReturn(bannedUser).when(userService).getOne(any(Wrapper.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByWechat("test_code_003", "test_app_id"));
            assertEquals(ErrorCode.USER_BANNED.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("T2.4: 注销冷静期用户(user<State=3)登录时抛出异常")
        void deletingUser_throwsException() {
            User deletingUser = new User();
            deletingUser.setUserId("user_del");
            deletingUser.setOpenId("mock_open_id_test_code_del");
            deletingUser.setUserState(3); // 注销冷静期

            doReturn(deletingUser).when(userService).getOne(any(Wrapper.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByWechat("test_code_del", "test_app_id"));
            assertEquals(ErrorCode.USER_BANNED.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已注销"));
        }

        @Test
        @DisplayName("T2.4: 已注销用户(userState=4)登录时抛出异常")
        void deletedUser_throwsException() {
            User deletedUser = new User();
            deletedUser.setUserId("user_gone");
            deletedUser.setOpenId("mock_open_id_test_code_gone");
            deletedUser.setUserState(4); // 已注销

            doReturn(deletedUser).when(userService).getOne(any(Wrapper.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByWechat("test_code_gone", "test_app_id"));
            assertEquals(ErrorCode.USER_BANNED.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已注销"));
        }

        @Test
        @DisplayName("禁言用户(userState=1)允许登录")
        void mutedUser_canLogin() {
            User mutedUser = new User();
            mutedUser.setUserId("user003");
            mutedUser.setOpenId("mock_open_id_test_code_004");
            mutedUser.setUserState(1); // 禁言但未封禁

            doReturn(mutedUser).when(userService).getOne(any(Wrapper.class));
            when(userMapper.updateById(any(User.class))).thenReturn(1);
            when(jwtUtils.generateAccessToken(anyString(), anyString(), anyLong())).thenReturn("access-token");
            when(jwtUtils.generateRefreshToken(anyString())).thenReturn("refresh-token");

            UserService.LoginResult result = userService.loginByWechat("test_code_004", "test_app_id");
            assertNotNull(result);
            assertEquals("user003", result.user().getUserId());
        }

        @Test
        @DisplayName("T2.9: 管理员用户(userType=9)登录时JWT角色为admin")
        void adminUser_loginWithAdminRole() {
            User adminUser = new User();
            adminUser.setUserId("admin001");
            adminUser.setOpenId("mock_open_id_test_code_admin");
            adminUser.setUserState(0);
            adminUser.setUserType(9); // 管理员
            adminUser.setSchoolId(1);

            doReturn(adminUser).when(userService).getOne(any(Wrapper.class));
            when(userMapper.updateById(any(User.class))).thenReturn(1);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");
            when(jwtUtils.generateRefreshToken("admin001")).thenReturn("admin-refresh-token");

            UserService.LoginResult result = userService.loginByWechat("test_code_admin", "test_app_id");

            assertNotNull(result);
            assertEquals("admin-access-token", result.accessToken());
            // 验证JWT使用admin角色而非硬编码的user
            verify(jwtUtils).generateAccessToken("admin001", "admin", 1L);
            verify(jwtUtils, never()).generateAccessToken("admin001", "user", 1L);
        }

        @Test
        @DisplayName("新用户注册时schoolId为null时Token中使用0作为schoolId")
        void newUser_nullSchoolId_usesZeroInToken() {
            when(userMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
            when(userMapper.insert(any(User.class))).thenReturn(1);
            when(userMapper.updateById(any(User.class))).thenReturn(1);
            when(jwtUtils.generateAccessToken(anyString(), anyString(), eq(0L))).thenReturn("access-token");
            when(jwtUtils.generateRefreshToken(anyString())).thenReturn("refresh-token");

            UserService.LoginResult result = userService.loginByWechat("test_code_005", "test_app_id");

            assertNotNull(result);
            verify(jwtUtils).generateAccessToken(anyString(), anyString(), eq(0L));
        }
    }

    // ==================== loginByPhone ====================

    @Nested
    @DisplayName("loginByPhone 手机号登录")
    class LoginByPhoneTests {

        @Test
        @DisplayName("RSA解密失败时抛出VALIDATION_ERROR")
        void rsaDecryptFailed_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenThrow(new RuntimeException("decrypt error"));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByPhone("encrypted_phone", "123456"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("解密失败"));
        }

        @Test
        @DisplayName("验证码已过期(storedCode为null)时抛出CODE_INVALID")
        void codeExpired_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.get(contains("verify:code:"))).thenReturn(null); // 验证码过期

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByPhone("encrypted_phone", "123456"));
            assertEquals(ErrorCode.CODE_INVALID.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("过期"));
        }

        @Test
        @DisplayName("验证码错误时递增错误次数并抛出异常")
        void wrongCode_incrementsAttempts_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.get(contains("verify:code:"))).thenReturn("654321"); // 正确码
            when(valueOperations.get(contains("attempt:"))).thenReturn("2"); // 已错2次

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByPhone("encrypted_phone", "123456")); // 输入错误码
            assertEquals(ErrorCode.CODE_INVALID.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("验证码错误"));

            // 验证错误次数+1
            verify(valueOperations).increment(contains("attempt:"));
        }

        @Test
        @DisplayName("验证码错误次数达到5次时清除验证码并锁定")
        void bruteForce_locksAndClearsCode() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.get(contains("verify:code:"))).thenReturn("123456");
            when(valueOperations.get(contains("attempt:"))).thenReturn("5"); // 已达上限

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByPhone("encrypted_phone", "123456"));
            assertEquals(ErrorCode.CODE_INVALID.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("次数过多"));

            // 验证码和尝试次数被清除(codeKey和attemptKey都含"verify:code:"前缀)
            verify(redisTemplate, times(2)).delete(contains("verify:code:"));
        }

        @Test
        @DisplayName("验证码正确但用户未注册时抛出USER_NOT_FOUND")
        void correctCode_userNotRegistered_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.get(contains("verify:code:"))).thenReturn("123456");
            when(valueOperations.get(contains("attempt:"))).thenReturn("0");
            when(userMapper.selectList(any())).thenReturn(java.util.Collections.emptyList()); // 用户不存在

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByPhone("encrypted_phone", "123456"));
            assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), ex.getCode());

            // 验证码被清除(codeKey含"verify:code:"前缀, attemptKey也含)
            verify(redisTemplate, atLeast(1)).delete(contains("verify:code:"));
        }

        @Test
        @DisplayName("验证码正确且封禁用户登录时抛出USER_BANNED")
        void correctCode_bannedUser_throwsException() {
            User bannedUser = new User();
            bannedUser.setUserId("user_banned");
            bannedUser.setUserState(2);

            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.get(contains("verify:code:"))).thenReturn("123456");
            when(valueOperations.get(contains("attempt:"))).thenReturn("0");
            doReturn(bannedUser).when(userService).getOne(any(Wrapper.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.loginByPhone("encrypted_phone", "123456"));
            assertEquals(ErrorCode.USER_BANNED.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常登录: 验证码正确+用户正常→返回双Token")
        void normalLogin_success() {
            User user = new User();
            user.setUserId("user001");
            user.setUserState(0);
            user.setSchoolId(3);
            user.setUserType(0);

            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.get(contains("verify:code:"))).thenReturn("123456");
            when(valueOperations.get(contains("attempt:"))).thenReturn("0");
            doReturn(user).when(userService).getOne(any(Wrapper.class));
            when(userMapper.updateById(any(User.class))).thenReturn(1);
            when(jwtUtils.generateAccessToken("user001", "user", 3L)).thenReturn("access-token");
            when(jwtUtils.generateRefreshToken("user001")).thenReturn("refresh-token");

            UserService.LoginResult result = userService.loginByPhone("encrypted_phone", "123456");

            assertNotNull(result);
            assertEquals("access-token", result.accessToken());
            assertEquals("refresh-token", result.refreshToken());

            // 验证验证码和尝试次数被清除(codeKey和attemptKey都含"verify:code:"前缀)
            verify(redisTemplate, times(2)).delete(contains("verify:code:"));
        }
    }

    // ==================== sendSmsCode ====================

    @Nested
    @DisplayName("sendSmsCode 发送验证码")
    class SendSmsCodeTests {

        @Test
        @DisplayName("RSA解密失败时抛出VALIDATION_ERROR")
        void rsaDecryptFailed_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenThrow(new RuntimeException("decrypt error"));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.sendSmsCode("encrypted_phone", "192.168.1.1"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("同一手机号60秒内重复发送时抛出CODE_SEND_TOO_FREQUENTLY")
        void phoneRateLimit_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            // BUG-8修复: 手机号60秒限频改为 SET NX EX 原子占位，占位失败即拒绝
            when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class)))
                    .thenReturn(false);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.sendSmsCode("encrypted_phone", "192.168.1.1"));
            assertEquals(ErrorCode.CODE_SEND_TOO_FREQUENTLY.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("同一IP每小时超过10次时抛出CODE_SEND_TOO_FREQUENTLY")
        void ipRateLimit_throwsException() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class)))
                    .thenReturn(true);
            // BUG-8修复: IP限频改为先 INCR 后比较，超过 10 次拒绝
            when(valueOperations.increment(contains("sms:ip:"))).thenReturn(11L);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.sendSmsCode("encrypted_phone", "192.168.1.1"));
            assertEquals(ErrorCode.CODE_SEND_TOO_FREQUENTLY.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常发送: 生成6位验证码并存入Redis，IP计数+1")
        void normalSend_success() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.increment(contains("sms:ip:"))).thenReturn(2L); // 非首次，不超限
            // BUG-8修复: 手机号60秒限频改为 SET NX EX 原子占位，需桩化为占位成功
            when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class)))
                    .thenReturn(true);

            assertDoesNotThrow(() -> userService.sendSmsCode("encrypted_phone", "192.168.1.1"));

            // 验证验证码被存入Redis（5分钟过期）
            verify(valueOperations).set(contains("verify:code:"), matches("\\d{6}"), eq(Duration.ofMinutes(5)));
            // 验证IP计数+1
            verify(valueOperations).increment(contains("sms:ip:"));
        }

        @Test
        @DisplayName("首次IP请求时设置1小时过期时间")
        void firstIpRequest_setsExpire() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.increment(contains("sms:ip:"))).thenReturn(1L); // 首次
            // BUG-8修复: 手机号60秒限频改为 SET NX EX 原子占位，需桩化为占位成功
            when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class)))
                    .thenReturn(true);

            assertDoesNotThrow(() -> userService.sendSmsCode("encrypted_phone", "192.168.1.1"));

            // 首次请求设置IP过期时间
            verify(redisTemplate).expire(contains("sms:ip:"), eq(Duration.ofHours(1)));
        }

        @Test
        @DisplayName("IP计数为null时安全解析为0不NPE")
        void ipCountNull_safeParsedAsZero() {
            when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
            when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class)))
                    .thenReturn(true);
            // increment 返回 null（Redis 异常等场景）→ 不限流，继续发送
            assertDoesNotThrow(() -> userService.sendSmsCode("encrypted_phone", "192.168.1.1"));
            verify(valueOperations).increment(contains("sms:ip:"));
        }
    }

    // ==================== refreshToken ====================

    @Nested
    @DisplayName("refreshToken 刷新令牌")
    class RefreshTokenTests {

        @Test
        @DisplayName("无效RefreshToken(userId为null)时抛出REFRESH_TOKEN_INVALID")
        void invalidToken_throwsException() {
            when(jwtUtils.getUserIdFromRefreshToken("invalid-token")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.refreshToken("invalid-token"));
            assertEquals(ErrorCode.REFRESH_TOKEN_INVALID.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("RefreshToken与缓存不匹配时抛出REFRESH_TOKEN_INVALID")
        void tokenMismatch_throwsException() {
            when(jwtUtils.getUserIdFromRefreshToken("valid-token")).thenReturn("user001");
            when(valueOperations.get(CommonConstants.REFRESH_TOKEN_KEY + "user001"))
                    .thenReturn("different-token"); // 缓存中是不同的token

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.refreshToken("valid-token"));
            assertEquals(ErrorCode.REFRESH_TOKEN_INVALID.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("普通用户刷新Token: 使用user角色")
        void normalUser_refreshSuccess() {
            User user = new User();
            user.setUserId("user001");
            user.setSchoolId(2);
            user.setUserType(0); // 普通用户

            when(jwtUtils.getUserIdFromRefreshToken("valid-token")).thenReturn("user001");
            when(valueOperations.get(CommonConstants.REFRESH_TOKEN_KEY + "user001"))
                    .thenReturn("valid-token");
            when(userMapper.selectById("user001")).thenReturn(user);
            when(jwtUtils.generateAccessToken("user001", "user", 2L)).thenReturn("new-access-token");

            String newToken = userService.refreshToken("valid-token").accessToken();
            assertEquals("new-access-token", newToken);
            verify(jwtUtils).generateAccessToken("user001", "user", 2L);
        }

        @Test
        @DisplayName("管理员刷新Token: 使用admin角色(userType=9)")
        void adminUser_refreshWithAdminRole() {
            User admin = new User();
            admin.setUserId("admin001");
            admin.setSchoolId(1);
            admin.setUserType(9); // 管理员

            when(jwtUtils.getUserIdFromRefreshToken("valid-token")).thenReturn("admin001");
            when(valueOperations.get(CommonConstants.REFRESH_TOKEN_KEY + "admin001"))
                    .thenReturn("valid-token");
            when(userMapper.selectById("admin001")).thenReturn(admin);
            when(jwtUtils.generateAccessToken("admin001", "admin", 1L)).thenReturn("admin-access-token");

            String newToken = userService.refreshToken("valid-token").accessToken();
            assertEquals("admin-access-token", newToken);
            verify(jwtUtils).generateAccessToken("admin001", "admin", 1L);
        }

        @Test
        @DisplayName("用户已被删除(getById返回null)时拒绝刷新并吊销refreshToken")
        void userDeleted_rejectedAndRefreshTokenRevoked() {
            // BUG-9修复: 刷新时校验用户状态，用户不存在直接拒绝（原实现继续签发新token）
            when(jwtUtils.getUserIdFromRefreshToken("valid-token")).thenReturn("user001");
            when(valueOperations.get(CommonConstants.REFRESH_TOKEN_KEY + "user001"))
                    .thenReturn("valid-token");
            when(userMapper.selectById("user001")).thenReturn(null); // 用户已删除

            assertThrows(BusinessException.class, () -> userService.refreshToken("valid-token"));
            verify(redisTemplate).delete(CommonConstants.REFRESH_TOKEN_KEY + "user001");
            verify(jwtUtils, never()).generateAccessToken(anyString(), anyString(), anyLong());
        }
    }

    // ==================== getPublicUserInfo ====================

    @Nested
    @DisplayName("getPublicUserInfo 获取公开信息")
    class GetPublicUserInfoTests {

        @Test
        @DisplayName("用户不存在时抛出USER_NOT_FOUND")
        void userNotFound_throwsException() {
            when(userMapper.selectById("unknown")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.getPublicUserInfo("unknown"));
            assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常获取: 敏感信息(password/phone/idCardUrl)被清除")
        void normalGet_sensitiveInfoCleared() {
            User user = new User();
            user.setUserId("user001");
            user.setPassword("hashed_password");
            user.setPhone("13800138000");
            user.setIdCardUrl("https://example.com/idcard.jpg");
            user.setNickName("测试用户");

            when(userMapper.selectById("user001")).thenReturn(user);

            User result = userService.getPublicUserInfo("user001");

            assertNotNull(result);
            assertEquals("user001", result.getUserId());
            assertEquals("测试用户", result.getNickName());
            assertNull(result.getPassword(), "password应被清除");
            assertNull(result.getPhone(), "phone应被清除");
            assertNull(result.getIdCardUrl(), "idCardUrl应被清除");
        }
    }

    // ==================== pageUsers ====================

    @Nested
    @DisplayName("pageUsers 分页查询用户")
    class PageUsersTests {

        @Test
        @DisplayName("无关键词无状态过滤: 返回分页结果")
        void noFilter_success() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<User> mockPage =
                    new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
            when(userMapper.selectPage(any(), any())).thenReturn(mockPage);

            var result = userService.pageUsers(1, 10, null, null);

            assertNotNull(result);
            verify(userMapper).selectPage(any(), any());
        }

        @Test
        @DisplayName("有关键词: 按昵称模糊搜索")
        void withKeyword_success() {
            var mockPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<User>(1, 10);
            when(userMapper.selectPage(any(), any())).thenReturn(mockPage);

            var result = userService.pageUsers(1, 10, "测试", null);

            assertNotNull(result);
            verify(userMapper).selectPage(any(), any());
        }

        @Test
        @DisplayName("有状态过滤: 按userState筛选")
        void withStateFilter_success() {
            var mockPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<User>(1, 10);
            when(userMapper.selectPage(any(), any())).thenReturn(mockPage);

            var result = userService.pageUsers(1, 10, null, 2); // 只看封禁用户

            assertNotNull(result);
            verify(userMapper).selectPage(any(), any());
        }
    }

    // ==================== incrementHomepageView ====================

    @Test
    @DisplayName("incrementHomepageView: 调用原子SQL递增浏览量")
    void incrementHomepageView_callsAtomicUpdate() {
        when(userMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> userService.incrementHomepageView("user001"));

        verify(userMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("微信登录从学校表读取加密密钥时应先解密")
    void encryptedSchoolSecret_isDecryptedBeforeWechatCall() throws Exception {
        SchoolEncryptConfig encryptConfig = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(encryptConfig, "aesKey", "test-school-aes-key-32-bytes-long");
        encryptConfig.init();
        String encrypted = encryptConfig.encrypt("plain-wechat-secret");
        when(schoolMapper.selectOne(any(Wrapper.class))).thenReturn(new com.feige.service.domain.user.entity.School()
                .setAppSecret(encrypted));
        ReflectionTestUtils.setField(userService, "schoolEncryptConfig", encryptConfig);

        String result = ReflectionTestUtils.invokeMethod(userService, "getWeChatAppSecret", "wx_app");

        assertEquals("plain-wechat-secret", result);
    }

    @Test
    @DisplayName("getPublicUserInfo: 缓存命中直接反序列化且不查询数据库")
    void publicInfo_cacheHit_returnsCachedUser() throws Exception {
        ReflectionTestUtils.setField(userService, "objectMapper", new ObjectMapper());
        when(valueOperations.get("user:public:user001"))
                .thenReturn("{\"userId\":\"user001\",\"nickName\":\"缓存用户\"}");

        User result = userService.getPublicUserInfo("user001");

        assertEquals("user001", result.getUserId());
        assertEquals("缓存用户", result.getNickName());
        verify(userMapper, never()).selectById(anyString());
    }

    @Test
    @DisplayName("getPublicUserInfo: 缓存损坏后回退数据库并尝试重建缓存")
    void publicInfo_corruptCache_fallsBackToDatabase() throws Exception {
        ReflectionTestUtils.setField(userService, "objectMapper", new ObjectMapper());
        when(valueOperations.get("user:public:user001")).thenReturn("not-json");
        User source = new User().setUserId("user001").setNickName("数据库用户").setPassword("secret");
        when(userMapper.selectById("user001")).thenReturn(source);

        User result = userService.getPublicUserInfo("user001");

        assertEquals("数据库用户", result.getNickName());
        assertNull(result.getPassword());
        verify(valueOperations).set(eq("user:public:user001"), contains("数据库用户"), any(Duration.class));
    }

    @Test
    @DisplayName("sendSmsCode: 生产环境短信服务失败时抛出系统错误")
    void sendSmsCode_prodProviderFailure_throwsSystemError() {
        ReflectionTestUtils.setField(userService, "activeProfile", "prod");
        when(rsaUtils.decrypt("encrypted_phone")).thenReturn("13800138000");
        // BUG-8修复: 限频原语改为 INCR + SET NX EX，替换旧的 GET 桩
        when(valueOperations.increment(contains("sms:ip:"))).thenReturn(1L);
        when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class)))
                .thenReturn(true);
        when(smsService.sendVerifyCode(eq("13800138000"), matches("\\d{6}"))).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> userService.sendSmsCode("encrypted_phone", "192.0.2.1"));

        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), ex.getCode());
        verify(smsService).sendVerifyCode(eq("13800138000"), matches("\\d{6}"));
    }

    @Test
    @DisplayName("loginByWechat: openId唯一键冲突后读取并继续登录")
    void loginByWechat_duplicateRegistration_usesExistingWinner() {
        User winner = new User().setUserId("winner").setOpenId("mock_open_id_code").setUserState(0).setSchoolId(1);
        doReturn(null, winner).when(userService).getOne(any(Wrapper.class));
        doThrow(new DuplicateKeyException("openId duplicate")).when(userService).save(any(User.class));
        when(jwtUtils.generateAccessToken("winner", "user", 1L)).thenReturn("access");
        when(jwtUtils.generateRefreshToken("winner")).thenReturn("refresh");

        UserService.LoginResult result = userService.loginByWechat("code", "test_app_id");

        assertEquals("winner", result.user().getUserId());
        verify(userService).save(any(User.class));
        verify(userLevelService).initUserLevel("winner");
    }

    @Test
    @DisplayName("processPendingDeletions: 冷静期到期用户转为已注销")
    void processPendingDeletions_marksExpiredUsersDeleted() {
        User first = new User().setUserId("u1").setUserState(3);
        User second = new User().setUserId("u2").setUserState(3);
        doReturn(java.util.List.of(first, second)).when(userService).list(any(Wrapper.class));
        doReturn(true).when(userService).updateById(any(User.class));

        assertEquals(2, userService.processPendingDeletions());
        assertEquals(4, first.getUserState());
        assertEquals(4, second.getUserState());
        verify(userService, times(2)).updateById(any(User.class));
    }

    @Test
    @DisplayName("loginByWechat: 生产环境未配置微信密钥时拒绝登录")
    void loginByWechat_prodMissingWechatConfig_rejectsInsteadOfMockOpenId() {
        ReflectionTestUtils.setField(userService, "activeProfile", "prod");
        ReflectionTestUtils.setField(userService, "defaultAppSecret", "");
        assertThrows(BusinessException.class, () -> userService.loginByWechat("code", ""));
        verify(userMapper, never()).insert(any(User.class));
    }

    // ==================== T2.4: deleteAccount ====================

    @Nested
    @DisplayName("T2.4: deleteAccount 账号注销")
    class DeleteAccountTests {

        @Test
        @DisplayName("注销成功: PII字段全部经 LambdaUpdateWrapper 显式置空，状态置为3(冷静期)")
        @SuppressWarnings("unchecked")
        void deleteAccount_success_piiAnonymized() {
            User user = new User();
            user.setUserId("user001");
            user.setNickName("张三");
            user.setPhone("13800138000");
            user.setPhoneHash("hash123");
            user.setPassword("bcrypt_hash");
            user.setEmail("zhangsan@test.com");
            user.setIdCardUrl("https://oss.com/idcard.jpg");
            user.setStuNum("2024001");
            user.setOpenId("wx_open_id_123");
            user.setUnionId("wx_union_id_456");
            user.setCity("南京");
            user.setIntroduction("我是张三");
            user.setLastIp("192.168.1.1");
            user.setInviter("inviter001");
            user.setUserState(0);

            when(userMapper.selectById("user001")).thenReturn(user);
            // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段导致假注销）
            when(userMapper.update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);

            userService.deleteAccount("user001");

            // 捕获 wrapper，验证全部 PII 列都在 SET 子句中被显式置空
            org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<User>> captor =
                    org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
            verify(userMapper).update(isNull(), captor.capture());
            assertTrue(captor.getValue() instanceof com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper);
            String sqlSet = ((com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>) captor.getValue())
                    .getSqlSet().toLowerCase();
            for (String col : new String[]{"nickname", "headimgurl", "phone", "phonehash", "password",
                    "email", "idcardurl", "stunum", "openid", "unionid", "city", "introduction",
                    "lastip", "inviter", "userstate", "updatetime"}) {
                assertTrue(sqlSet.contains(col), "SET 子句缺少列: " + col + " in " + sqlSet);
            }
            // BUG-7修复: openId 在置空前被读出，注销后应清理其 wechat:session 缓存
            verify(redisTemplate).delete("wechat:session:wx_open_id_123");
            verify(redisTemplate).delete("user:public:user001");
            verify(redisTemplate).delete(CommonConstants.REFRESH_TOKEN_KEY + "user001");
        }

        @Test
        @DisplayName("用户不存在时抛出USER_NOT_FOUND")
        void deleteAccount_userNotFound_throwsException() {
            when(userMapper.selectById("unknown")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.deleteAccount("unknown"));
            assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("已注销用户(userState=3)再次注销时抛出异常")
        void deleteAccount_alreadyPending_throwsException() {
            User user = new User();
            user.setUserId("user001");
            user.setUserState(3); // 已在冷静期

            when(userMapper.selectById("user001")).thenReturn(user);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.deleteAccount("user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("已注销完成用户(userState=4)再次注销时抛出异常")
        void deleteAccount_alreadyDeleted_throwsException() {
            User user = new User();
            user.setUserId("user001");
            user.setUserState(4); // 已注销

            when(userMapper.selectById("user001")).thenReturn(user);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.deleteAccount("user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("空userId时抛出VALIDATION_ERROR")
        void deleteAccount_emptyUserId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> userService.deleteAccount(""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }
    }
}
