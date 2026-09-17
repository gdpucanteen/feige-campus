package com.feige.web.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.config.DynamicPayConfigManager;
import com.wechat.pay.java.core.Config;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.*;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PayCallbackHelper 单元测试
 * 覆盖: verifyAndParseNotification / verifyNotification / readBody / responseToWeixin
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("支付回调工具类测试")
class PayCallbackHelperTest {

    @Mock
    private DynamicPayConfigManager dynamicPayConfigManager;

    @Mock
    private ObjectMapper objectMapper;

    @InjectMocks
    private PayCallbackHelper payCallbackHelper;

    // ==================== verifyAndParseNotification ====================

    @Test
    @DisplayName("验签解析-SDK未初始化返回null")
    void testVerifyAndParseNotification_sdkNull_returnsNull() {
        when(dynamicPayConfigManager.getSdkConfig()).thenReturn(null);
        HttpServletRequest request = mock(HttpServletRequest.class);

        Object result = payCallbackHelper.verifyAndParseNotification(request, "body", String.class);

        assertNull(result);
    }

    @Test
    @DisplayName("验签解析-SDK配置转型异常返回null")
    void testVerifyAndParseNotification_configCastFails_returnsNull() {
        Config config = mock(Config.class);
        when(dynamicPayConfigManager.getSdkConfig()).thenReturn(config);
        HttpServletRequest request = mock(HttpServletRequest.class);

        // config 不是 NotificationConfig, 转型会抛 ClassCastException
        Object result = payCallbackHelper.verifyAndParseNotification(request, "body", String.class);

        assertNull(result);
    }

    @Test
    @DisplayName("验签解析-SDK配置为有效NotificationConfig但请求头缺失返回null")
    void testVerifyAndParseNotification_validConfigButParseFails_returnsNull() {
        Config config = mock(Config.class, withSettings().extraInterfaces(
                com.wechat.pay.java.core.notification.NotificationConfig.class));
        when(dynamicPayConfigManager.getSdkConfig()).thenReturn(config);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader(anyString())).thenReturn(null);

        Object result = payCallbackHelper.verifyAndParseNotification(request, "body", String.class);

        assertNull(result);
    }

    // ==================== verifyNotification ====================

    @Test
    @DisplayName("仅验签-SDK未初始化返回false")
    void testVerifyNotification_sdkNull_returnsFalse() {
        when(dynamicPayConfigManager.getSdkConfig()).thenReturn(null);
        HttpServletRequest request = mock(HttpServletRequest.class);

        boolean result = payCallbackHelper.verifyNotification(request, "body");

        assertFalse(result);
    }

    @Test
    @DisplayName("仅验签-SDK配置转型异常返回false")
    void testVerifyNotification_configCastFails_returnsFalse() {
        Config config = mock(Config.class);
        when(dynamicPayConfigManager.getSdkConfig()).thenReturn(config);
        HttpServletRequest request = mock(HttpServletRequest.class);

        boolean result = payCallbackHelper.verifyNotification(request, "body");

        assertFalse(result);
    }

    @Test
    @DisplayName("仅验签-有效NotificationConfig但解析失败返回false")
    void testVerifyNotification_validConfigButParseFails_returnsFalse() {
        Config config = mock(Config.class, withSettings().extraInterfaces(
                com.wechat.pay.java.core.notification.NotificationConfig.class));
        when(dynamicPayConfigManager.getSdkConfig()).thenReturn(config);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader(anyString())).thenReturn(null);

        boolean result = payCallbackHelper.verifyNotification(request, "body");

        assertFalse(result);
    }

    // ==================== readBody ====================

    @Test
    @DisplayName("读取请求体-正常多行应返回拼接结果")
    void testReadBody_multiLine_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        BufferedReader reader = new BufferedReader(new StringReader("line1\nline2\nline3"));
        when(request.getReader()).thenReturn(reader);

        String body = payCallbackHelper.readBody(request);

        assertEquals("line1\nline2\nline3", body);
    }

    @Test
    @DisplayName("读取请求体-单行应返回该行")
    void testReadBody_singleLine_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        BufferedReader reader = new BufferedReader(new StringReader("hello"));
        when(request.getReader()).thenReturn(reader);

        String body = payCallbackHelper.readBody(request);

        assertEquals("hello", body);
    }

    @Test
    @DisplayName("读取请求体-空请求体应返回空字符串")
    void testReadBody_emptyBody_success() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        BufferedReader reader = new BufferedReader(new StringReader(""));
        when(request.getReader()).thenReturn(reader);

        String body = payCallbackHelper.readBody(request);

        assertEquals("", body);
    }

    // ==================== responseToWeixin ====================

    @Test
    @DisplayName("响应微信回调-应写入SUCCESS JSON")
    void testResponseToWeixin_success() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        ServletOutputStream outputStream = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(outputStream);
        // ObjectMapper mock: writeValueAsBytes returns dummy bytes
        when(objectMapper.writeValueAsBytes(any())).thenReturn("{\"code\":\"SUCCESS\"}".getBytes(StandardCharsets.UTF_8));

        payCallbackHelper.responseToWeixin(response);

        verify(response).setStatus(200);
        verify(response).setHeader("Content-type", "application/json");
        verify(response).flushBuffer();
    }
}
