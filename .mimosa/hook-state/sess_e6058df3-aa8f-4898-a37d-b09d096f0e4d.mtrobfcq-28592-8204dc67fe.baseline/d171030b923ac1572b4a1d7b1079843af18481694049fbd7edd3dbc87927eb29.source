package com.feige.web.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.actuate.health.Health;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.filter.OncePerRequestFilter;
import com.feige.web.ws.WebSocketHealthIndicator;
import com.feige.web.ws.WebSocketPushService;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WebSecurityCoverageTest {
    @Mock FilterChain chain;
    @Mock RequestMappingHandlerMapping handlerMapping;
    @Mock WebSocketPushService pushService;

    @AfterEach
    void clearMdc() { org.slf4j.MDC.clear(); }

    @Test
    void requestLoggingFilterSkipsStaticAndLogsResponseStatusPaths() throws Exception {
        ExposedRequestLoggingFilter filter = new ExposedRequestLoggingFilter();
        MockHttpServletRequest staticRequest = new MockHttpServletRequest("GET", "/assets/app.js");
        MockHttpServletResponse staticResponse = new MockHttpServletResponse();
        filter.run(staticRequest, staticResponse, chain);
        verify(chain).doFilter(staticRequest, staticResponse);

        for (int status : new int[]{200, 404, 500}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/content");
            request.setRemoteAddr("192.0.2.10");
            MockHttpServletResponse response = new MockHttpServletResponse();
            response.setStatus(status);
            filter.run(request, response, chain);
            assertNotNull(request.getAttribute("requestStartTime"));
        }
        MockHttpServletRequest health = new MockHttpServletRequest("GET", "/actuator/health");
        filter.run(health, new MockHttpServletResponse(), chain);
        verify(chain, times(5)).doFilter(any(), any());
    }

    @Test
    void mdcFilterPropagatesProvidedHeadersAndGeneratesMissingRequestId() throws Exception {
        ExposedMdcFilter filter = new ExposedMdcFilter();
        MockHttpServletRequest provided = new MockHttpServletRequest();
        provided.addHeader("X-Request-Id", "req-1");
        provided.addHeader("X-Trace-Id", "trace-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        doAnswer(invocation -> {
            assertEquals("req-1", org.slf4j.MDC.get("requestId"));
            assertEquals("trace-1", org.slf4j.MDC.get("traceId"));
            return null;
        }).when(chain).doFilter(provided, response);
        filter.run(provided, response, chain);
        assertEquals("req-1", response.getHeader("X-Request-Id"));
        assertEquals("trace-1", response.getHeader("X-Trace-Id"));
        assertNull(org.slf4j.MDC.get("requestId"));

        MockHttpServletRequest generated = new MockHttpServletRequest();
        MockHttpServletResponse generatedResponse = new MockHttpServletResponse();
        filter.run(generated, generatedResponse, chain);
        assertNotNull(generatedResponse.getHeader("X-Request-Id"));
        assertEquals(generatedResponse.getHeader("X-Request-Id"), generatedResponse.getHeader("X-Trace-Id"));
    }

    @Test
    void authenticationEntryPointWritesUnauthorizedJson() throws Exception {
        JwtAuthenticationEntryPoint entryPoint = new JwtAuthenticationEntryPoint(new ObjectMapper());
        MockHttpServletResponse response = new MockHttpServletResponse();
        entryPoint.commence(new MockHttpServletRequest(), response,
                new org.springframework.security.authentication.BadCredentialsException("bad"));
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("401"));
        assertTrue(response.getContentType().contains("application/json"));
    }

    @Test
    void publicApiAuthorizationAllowsAnnotatedMappingAndRequiresRealAuthentication() throws Exception {
        Method publicMethod = PublicEndpoint.class.getDeclaredMethod("publicEndpoint");
        HandlerMethod publicHandler = new HandlerMethod(new PublicEndpoint(), publicMethod);
        RequestMappingInfo publicMapping = mock(RequestMappingInfo.class);
        when(publicMapping.getMatchingCondition(any())).thenAnswer(invocation ->
                "/public".equals(((jakarta.servlet.http.HttpServletRequest) invocation.getArgument(0)).getRequestURI())
                        ? publicMapping : null);
        Map<RequestMappingInfo, HandlerMethod> mappings = new LinkedHashMap<>();
        mappings.put(publicMapping, publicHandler);
        when(handlerMapping.getHandlerMethods()).thenReturn(mappings);
        PublicApiAuthorizationManager manager = new PublicApiAuthorizationManager(handlerMapping);

        MockHttpServletRequest publicRequest = new MockHttpServletRequest("GET", "/public");
        AuthorizationDecision publicDecision = manager.check(() -> null,
                new org.springframework.security.web.access.intercept.RequestAuthorizationContext(publicRequest));
        assertTrue(publicDecision.isGranted());

        MockHttpServletRequest privateRequest = new MockHttpServletRequest("GET", "/private");
        assertFalse(manager.check(() -> null,
                new org.springframework.security.web.access.intercept.RequestAuthorizationContext(privateRequest)).isGranted());
        Authentication authenticated = new UsernamePasswordAuthenticationToken("u", "n",
                java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER")));
        assertTrue(manager.check(() -> authenticated,
                new org.springframework.security.web.access.intercept.RequestAuthorizationContext(privateRequest)).isGranted());
        Authentication anonymous = new AnonymousAuthenticationToken("key", "anon",
                java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        assertFalse(manager.check(() -> anonymous,
                new org.springframework.security.web.access.intercept.RequestAuthorizationContext(privateRequest)).isGranted());
    }

    @Test
    void websocketHealthIndicatorReportsUpAndDown() {
        WebSocketHealthIndicator indicator = new WebSocketHealthIndicator(pushService);
        when(pushService.getOnlineUserCount()).thenReturn(4L);
        Health up = indicator.health();
        assertEquals("UP", up.getStatus().getCode());
        assertEquals(4L, up.getDetails().get("onlineUsers"));
        when(pushService.getOnlineUserCount()).thenThrow(new IllegalStateException("redis down"));
        Health down = indicator.health();
        assertEquals("DOWN", down.getStatus().getCode());
        assertEquals("redis down", down.getDetails().get("error"));
    }

    @PublicApi
    static class PublicEndpoint {
        public void publicEndpoint() {}
    }

    private static final class ExposedRequestLoggingFilter extends RequestLoggingFilter {
        void run(MockHttpServletRequest request, MockHttpServletResponse response, FilterChain chain)
                throws ServletException, IOException { doFilterInternal(request, response, chain); }
    }

    private static final class ExposedMdcFilter extends MdcRequestFilter {
        void run(MockHttpServletRequest request, MockHttpServletResponse response, FilterChain chain)
                throws ServletException, IOException { doFilterInternal(request, response, chain); }
    }
}
