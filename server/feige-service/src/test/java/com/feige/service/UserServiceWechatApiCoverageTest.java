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
}
