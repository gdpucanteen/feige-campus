package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.constant.CommonConstants;
import com.feige.common.exception.BusinessException;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.SmsService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserServiceImpl 剩余缺口覆盖
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceImplCoverage2Test extends MybatisPlusTestBase {
    @Mock private JwtUtils jwtUtils;
    @Mock private RsaUtils rsaUtils;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ObjectMapper objectMapper;
    @Mock private SchoolMapper schoolMapper;
    @Mock private SmsService smsService;
    @Mock private UserLevelService userLevelService;
    @Mock private BusinessMetrics businessMetrics;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private UserMapper userMapper;

    private UserServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        service = spy(new UserServiceImpl(jwtUtils, rsaUtils, redisTemplate, objectMapper,
                schoolMapper, smsService, userLevelService, businessMetrics));
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(jwtUtils.generateAccessToken(anyString(), anyString(), anyLong())).thenReturn("access");
        lenient().when(jwtUtils.generateRefreshToken(anyString())).thenReturn("refresh");
        lenient().when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        ReflectionTestUtils.setField(service, "phoneHmacSecret", "test-secret");
    }

    private User user(String id) {
        return new User().setUserId(id).setUserState(0).setSchoolId(0);
    }

    @Test
    void deleteAccount_validationAndStateBranches() {
        assertThrows(BusinessException.class, () -> service.deleteAccount(""));
        doReturn(null).when(service).getById("u1");
        assertThrows(BusinessException.class, () -> service.deleteAccount("u1"));
        doReturn(user("u1").setUserState(3)).when(service).getById("u1");
        assertThrows(BusinessException.class, () -> service.deleteAccount("u1"));
        doReturn(user("u1").setUserState(4)).when(service).getById("u1");
        assertThrows(BusinessException.class, () -> service.deleteAccount("u1"));
    }

    @Test
    void deleteAccount_anonymizesAndClearsCachesWithErrorsSwallowed() {
        User u = user("u1").setOpenId("openid1").setPhone("13800000000");
        doReturn(u).when(service).getById("u1");
        doThrow(new IllegalStateException("redis down")).when(redisTemplate).delete("user:public:u1");
        doThrow(new IllegalStateException("redis down")).when(redisTemplate).delete(CommonConstants.REFRESH_TOKEN_KEY + "u1");
        doThrow(new IllegalStateException("redis down")).when(redisTemplate).delete("wechat:session:openid1");
        service.deleteAccount("u1");
        // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段），
        // 实体本身不再被改写，改为断言 DB 更新以 wrapper 形式下发
        verify(userMapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class));
    }

    @Test
    void deleteAccount_sessionKeySkippedWhenOpenIdNull() {
        User u = user("u1").setOpenId(null);
        doReturn(u).when(service).getById("u1");
        service.deleteAccount("u1");
        verify(redisTemplate, never()).delete("wechat:session:null");
    }

    @Test
    void processPendingDeletions_countsProcessed() {
        User a = user("a");
        User b = user("b");
        when(service.list(any(LambdaQueryWrapper.class))).thenReturn(java.util.List.of(a, b));
        when(service.updateById(any(User.class))).thenReturn(true);
        assertEquals(2, service.processPendingDeletions());
    }

    @Test
    void loginByPhone_decryptFailureAndExpiredCode() {
        when(rsaUtils.decrypt("enc")).thenThrow(new RuntimeException("bad rsa"));
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
        doReturn("13800000000").when(rsaUtils).decrypt("enc");
        when(valueOperations.get(anyString())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
    }

    @Test
    void loginByPhone_tooManyAttemptsAndWrongCode() {
        when(rsaUtils.decrypt("enc")).thenReturn("13800000000");
        when(valueOperations.get(anyString())).thenReturn("999999");
        when(valueOperations.get(anyString())).thenReturn("5");
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
        when(valueOperations.get(anyString())).thenReturn("999999");
        when(valueOperations.get(anyString())).thenReturn("2");
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
    }

    @Test
    void loginByPhone_userNotFoundAndBannedStates() {
        when(rsaUtils.decrypt("enc")).thenReturn("13800000000");
        when(valueOperations.get(anyString())).thenReturn("123456");
        doReturn(null).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
        User banned = user("u1").setUserState(2);
        doReturn(banned).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
        doReturn(user("u1").setUserState(4)).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByPhone("enc", "123456"));
    }

    @Test
    void loginByPhone_successPath() {
        when(rsaUtils.decrypt("enc")).thenReturn("13800000000");
        when(valueOperations.get(anyString())).thenReturn("123456", null);
        User u = user("u1").setUserType(9).setSchoolId(99);
        doReturn(u).when(service).getOne(any());
        var result = service.loginByPhone("enc", "123456");
        assertFalse(result.needSelectSchool());
        verify(valueOperations).set(contains(CommonConstants.REFRESH_TOKEN_KEY), any(), any(Duration.class));
    }

    @Test
    void loginByWechat_bannedAndDeletedStates() {
        doReturn(user("u1").setUserState(2)).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByWechat("code", "app"));
        doReturn(user("u1").setUserState(3)).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByWechat("code", "app"));
    }

    @Test
    void loginByWechat_duplicateRegistrationRetries() {
        doReturn(null).when(service).getOne(any());
        doThrow(new org.springframework.dao.DuplicateKeyException("dup")).when(service).save(any(User.class));
        User existing = user("u1");
        doReturn(existing).when(service).getOne(any());
        var result = service.loginByWechat("code", "app");
        assertNotNull(result.accessToken());
        doReturn(null).doReturn((User) null).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByWechat("code2", "app"));
    }

    @Test
    void loginByWechat_levelInitFailureSwallowedAndSchoolIdInToken() {
        doReturn(null).when(service).getOne(any());
        when(service.save(any(User.class))).thenReturn(true);
        doThrow(new IllegalStateException("level down")).when(userLevelService).initUserLevel(anyString());
        var result = service.loginByWechat("code", "app");
        assertTrue(result.needSelectSchool());
    }

    @Test
    void sendSmsCode_decryptFailureAndFrequencyLimits() {
        when(rsaUtils.decrypt("enc")).thenThrow(new RuntimeException("bad rsa"));
        assertThrows(BusinessException.class, () -> service.sendSmsCode("enc", "ip"));
        doReturn("13800000000").when(rsaUtils).decrypt("enc");
        // BUG-8修复: 手机号60秒限频改为 SET NX EX 原子占位（原为 get+TTL 读-判-写）
        when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class))).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.sendSmsCode("enc", "ip"));
        // BUG-8修复: IP限频改为先 INCR 后比较（原为 get 读-判-写），超过 10 次拒绝
        when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class))).thenReturn(true);
        when(valueOperations.increment(contains("sms:ip:"))).thenReturn(11L);
        assertThrows(BusinessException.class, () -> service.sendSmsCode("enc", "ip"));
    }

    @Test
    void sendSmsCode_prodSendFailureThrows() {
        when(rsaUtils.decrypt("enc")).thenReturn("13800000000");
        // BUG-8修复: IP限频走 INCR（未超限），手机号60秒限频走 SET NX EX 占位成功
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class))).thenReturn(true);
        ReflectionTestUtils.setField(service, "activeProfile", "prod");
        when(smsService.sendVerifyCode(anyString(), anyString())).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.sendSmsCode("enc", "ip"));
        when(smsService.sendVerifyCode(anyString(), anyString())).thenReturn(true);
        service.sendSmsCode("enc", "ip");
        verify(valueOperations, times(2)).increment(anyString());
    }

    @Test
    void sendSmsCode_devProfileSkipsSend() {
        when(rsaUtils.decrypt("enc")).thenReturn("13800000000");
        // BUG-8修复: IP限频走 INCR，手机号限频走 SET NX EX，两者都需桩化为通过
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(valueOperations.setIfAbsent(contains("sms:phone:"), anyString(), any(Duration.class))).thenReturn(true);
        ReflectionTestUtils.setField(service, "activeProfile", "dev");
        service.sendSmsCode("enc", "ip");
        verify(smsService, never()).sendVerifyCode(anyString(), anyString());
    }

    @Test
    void getPublicUserInfo_cacheHitAndMiss() throws Exception {
        User cached = user("u1").setNickName("cached");
        when(valueOperations.get("user:public:u1")).thenReturn("{}");
        when(objectMapper.readValue(eq("{}"), eq(User.class))).thenReturn(cached);
        assertSame(cached, service.getPublicUserInfo("u1"));

        when(valueOperations.get("user:public:u2")).thenReturn(null);
        doReturn(null).when(service).getById("u2");
        assertThrows(BusinessException.class, () -> service.getPublicUserInfo("u2"));

        when(valueOperations.get("user:public:u3")).thenReturn(null);
        doReturn(user("u3").setNickName("n").setPassword("secret")).when(service).getById("u3");
        User publicUser = service.getPublicUserInfo("u3");
        assertNull(publicUser.getPassword());
        verify(valueOperations).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void getPublicUserInfo_cacheCorruptFallsBack() throws Exception {
        when(valueOperations.get("user:public:u1")).thenReturn("not-json");
        when(objectMapper.readValue(eq("not-json"), eq(User.class)))
                .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("bad") {});
        doReturn(user("u1").setNickName("n")).when(service).getById("u1");
        assertNotNull(service.getPublicUserInfo("u1"));
    }

    @Test
    void wxCode2Session_prodRejectsMissingConfig() {
        ReflectionTestUtils.setField(service, "activeProfile", "prod");
        doReturn(user("u1")).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.loginByWechat("code", "app"));
    }

    @Test
    void safeParseInt_invalidAndNullValues() {
        assertEquals(5, (int) ReflectionTestUtils.invokeMethod(service, "safeParseInt", "abc", 5));
        assertEquals(5, (int) ReflectionTestUtils.invokeMethod(service, "safeParseInt", null, 5));
        assertEquals(42, (int) ReflectionTestUtils.invokeMethod(service, "safeParseInt", "42", 5));
    }

    @Test
    void refreshToken_invalidTokenPaths() {
        when(jwtUtils.getUserIdFromRefreshToken("bad")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.refreshToken("bad"));
        when(jwtUtils.getUserIdFromRefreshToken("stale")).thenReturn("u1");
        when(valueOperations.get(CommonConstants.REFRESH_TOKEN_KEY + "u1")).thenReturn("other");
        assertThrows(BusinessException.class, () -> service.refreshToken("stale"));
    }

    @Test
    void refreshToken_rotatesTokens() {
        when(jwtUtils.getUserIdFromRefreshToken("good")).thenReturn("u1");
        when(valueOperations.get(CommonConstants.REFRESH_TOKEN_KEY + "u1")).thenReturn("good");
        doReturn(user("u1").setUserType(9)).when(service).getById("u1");
        var result = service.refreshToken("good");
        assertEquals("access", result.accessToken());
        verify(valueOperations).set(eq(CommonConstants.REFRESH_TOKEN_KEY + "u1"), eq("refresh"), any(Duration.class));
    }

    @Test
    void validateHmacSecret_acceptsConfiguredSecret() {
        ReflectionTestUtils.setField(service, "phoneHmacSecret", "test-secret");
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(service, "validateHmacSecret"));
    }
}
