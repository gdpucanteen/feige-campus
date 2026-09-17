package com.feige.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.core.env.Environment;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PaymentCallbackIpFilter：端点识别/白名单/403/初始化 全分支
 */
class PaymentCallbackIpFilterCoverage2Test {

    @Mock private Environment environment;
    @Mock private HttpServletRequest request;
    @Mock private HttpServletResponse response;
    @Mock private FilterChain chain;

    private PaymentCallbackIpFilter filter;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        filter = new PaymentCallbackIpFilter(environment);
    }

    @Test
    void nonCallbackEndpoint_passes() throws Exception {
        when(request.getRequestURI()).thenReturn("/v1/other");
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
    }

    @Test
    void emptyWhitelist_passes() throws Exception {
        when(request.getRequestURI()).thenReturn("/v1/payment/paySuccess");
        filter.doFilter(request, response, chain);
        verify(chain, times(1)).doFilter(request, response);
    }

    @Test
    void forbidden_ip() throws Exception {
        ReflectionTestUtils.setField(filter, "allowedIpsStr", "1.2.3.4, 5.6.7.8");
        when(request.getRequestURI()).thenReturn("/v1/payment/refundSuccess");
        when(request.getRemoteAddr()).thenReturn(null); // unknown
        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));
        filter.doFilter(request, response, chain);
        verify(response).setStatus(403);
        verify(response).setContentType("application/json;charset=UTF-8");
        assertTrue(sw.toString().contains("403"));
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void allowed_ip_and_endpoints() throws Exception {
        ReflectionTestUtils.setField(filter, "allowedIpsStr", "1.2.3.4");
        when(request.getRequestURI()).thenReturn("/v1/payment/transferSuccess");
        when(request.getRemoteAddr()).thenReturn("1.2.3.4");
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
        filter.doFilter(request, response, chain);
        verify(chain, times(1)).doFilter(request, response);
        // 可信代理 + XFF
        // H6修复: XFF 改为从右往左取第一个非可信 IP（最左值可能是客户端伪造的），
        // 因此伪造值放左侧、真实客户端 IP 放右侧
        when(request.getRemoteAddr()).thenReturn("10.0.0.1");
        when(request.getHeader("X-Forwarded-For")).thenReturn("1.1.1.1, 1.2.3.4");
        filter.doFilter(request, response, chain);
        verify(chain, times(2)).doFilter(request, response);
        // 无逗号 XFF → X-Real-IP
        when(request.getHeader("X-Forwarded-For")).thenReturn("9.9.9.9");
        filter.doFilter(request, response, chain);
        // XFF unknown → X-Real-IP
        when(request.getHeader("X-Forwarded-For")).thenReturn("unknown");
        when(request.getHeader("X-Real-IP")).thenReturn("7.7.7.7");
        filter.doFilter(request, response, chain);
    }

    @Test
    void init_branches() {
        // 空白名单 + prod → 抛
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        assertThrows(IllegalStateException.class, () -> filter.init(null));
        // 空白名单 + 非 prod → 不抛
        when(environment.getActiveProfiles()).thenReturn(new String[]{"dev"});
        filter.init(null);
        // 有白名单 → info
        ReflectionTestUtils.setField(filter, "allowedIpsStr", "1.2.3.4");
        filter.init(null);
        assertNotNull(ReflectionTestUtils.getField(filter, "allowedIpsCache"));
        filter.destroy();
        assertNull(ReflectionTestUtils.getField(filter, "allowedIpsCache"));
    }
}
