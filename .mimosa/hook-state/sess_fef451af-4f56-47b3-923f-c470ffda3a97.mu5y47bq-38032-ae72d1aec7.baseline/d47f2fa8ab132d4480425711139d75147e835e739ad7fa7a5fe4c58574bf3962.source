package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.user.entity.School;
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
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceWechatApiCoverageTest extends MybatisPlusTestBase {
    @Mock UserMapper userMapper;
    @Mock JwtUtils jwtUtils;
    @Mock RsaUtils rsaUtils;
    @Mock StringRedisTemplate redisTemplate;
    @Mock ValueOperations<String, String> values;
    @Mock SchoolMapper schoolMapper;
    @Mock SmsService smsService;
    @Mock UserLevelService userLevelService;
    @Mock BusinessMetrics businessMetrics;
    @Mock RestClient restClient;
    @Mock RestClient.RequestHeadersUriSpec uriSpec;
    @Mock RestClient.RequestHeadersSpec headersSpec;
    @Mock RestClient.ResponseSpec responseSpec;

    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new UserServiceImpl(jwtUtils, rsaUtils, redisTemplate, new ObjectMapper(), schoolMapper,
                smsService, userLevelService, businessMetrics));
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        ReflectionTestUtils.setField(service, "activeProfile", "dev");
        ReflectionTestUtils.setField(service, "defaultAppSecret", "fallback-secret");
        lenient().when(redisTemplate.opsForValue()).thenReturn(values);
        doReturn(uriSpec).when(restClient).get();
        doReturn(headersSpec).when(uriSpec).uri(anyString());
        doReturn(responseSpec).when(headersSpec).retrieve();
        ReflectionTestUtils.setField(service, "sharedRestClient", restClient);
    }

    @Test
    void code2SessionSuccessCachesSessionAndReturnsOpenId() throws Exception {
        when(responseSpec.toEntity(any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(Map.of("openid", "openid-1", "session_key", "session-1", "unionid", "union-1")));
        String openId = ReflectionTestUtils.invokeMethod(service, "wxCode2Session", "code with space", "wx-app");
        assertEquals("openid-1", openId);
        verify(values).set(eq("wechat:session:openid-1"), eq("session-1"), any());
        verify(uriSpec).uri(contains("code+with+space"));
    }

    @Test
    void code2SessionApiErrorAndMissingOpenIdAreRejected() {
        when(responseSpec.toEntity(any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(Map.of("errcode", 40013, "errmsg", "bad app")));
        BusinessException apiError = assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "wxCode2Session", "code", "wx-app"));
        assertTrue(apiError.getMessage().contains("bad app"));

        when(responseSpec.toEntity(any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(Map.of("session_key", "only-session")));
        assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "wxCode2Session", "code", "wx-app"));
    }

    @Test
    void code2SessionNullBodyFallsBackInDevAndRejectsInProd() {
        when(responseSpec.toEntity(any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenThrow(new IllegalStateException("network down"));
        assertEquals("mock_open_id_code", ReflectionTestUtils.invokeMethod(service, "wxCode2Session", "code", "wx-app"));

        ReflectionTestUtils.setField(service, "activeProfile", "prod");
        assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "wxCode2Session", "code", "wx-app"));
    }

    @Test
    void schoolSecretUsesFallbackWhenMissingAndDecryptsWhenConfigured() throws Exception {
        when(schoolMapper.selectOne(any())).thenReturn(null);
        assertEquals("fallback-secret", ReflectionTestUtils.invokeMethod(service, "getWeChatAppSecret", "wx-app"));
        when(schoolMapper.selectOne(any())).thenReturn(new School().setAppSecret("encrypted"));
        ReflectionTestUtils.setField(service, "schoolEncryptConfig", null);
        assertEquals("encrypted", ReflectionTestUtils.invokeMethod(service, "getWeChatAppSecret", "wx-app"));
        assertEquals("fallback-secret", ReflectionTestUtils.invokeMethod(service, "getWeChatAppSecret", ""));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("V10-5(P2): wxCode2Session 入口日志不再打印明文 js_code，仅 codeLen+前4位掩码")
    void wxCode2Session_doesNotLogRawJsCode() {
        // dev + 空 appId → 走 mock 分支，不触 HTTP；入口 INFO 日志在分支之前已产生
        String rawCode = "js_code_secret_0123456789";
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(UserServiceImpl.class);
        ch.qos.logback.classic.Level oldLevel = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.INFO);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ReflectionTestUtils.invokeMethod(service, "wxCode2Session", rawCode, "");
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(oldLevel);
        }
        String allLogs = appender.list.stream()
                .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                .reduce("", (a, b) -> a + "\n" + b);
        assertFalse(allLogs.contains(rawCode), "明文 js_code 不应出现在任何日志行");
        assertTrue(allLogs.contains("codeLen=" + rawCode.length()), "应输出 codeLen 保留可关联性");
        assertTrue(allLogs.contains("codePrefix=js_c***"), "应输出前4位掩码 codePrefix");
    }
}
