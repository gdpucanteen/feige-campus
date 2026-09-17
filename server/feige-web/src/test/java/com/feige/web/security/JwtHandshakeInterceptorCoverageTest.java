package com.feige.web.security;

import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.feige.common.security.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * JwtHandshakeInterceptor：握手鉴权全分支（Authorization/子协议/黑名单/异常/非Servlet）
 */
class JwtHandshakeInterceptorCoverageTest {

    @Mock private JwtUtils jwtUtils;
    @Mock private JwtBlacklistService jwtBlacklistService;
    @Mock private HttpServletRequest httpRequest;
    @Mock private ServerHttpResponse response;
    @Mock private WebSocketHandler wsHandler;
    @Mock private DecodedJWT jwt;
    @Mock private Claim claim;

    private JwtHandshakeInterceptor interceptor;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        interceptor = new JwtHandshakeInterceptor(jwtUtils, jwtBlacklistService);
        when(httpRequest.getRequestURL()).thenReturn(new StringBuffer("http://localhost/ws"));
        when(httpRequest.getRequestURI()).thenReturn("/ws");
        when(jwt.getClaim("userId")).thenReturn(claim);
        when(jwt.getClaim("role")).thenReturn(claim);
        when(claim.asString()).thenReturn("u1");
    }

    private ServletServerHttpRequest servletRequest() {
        return new ServletServerHttpRequest(httpRequest);
    }

    @Test
    void nonServletRequest_rejected() {
        ServerHttpRequest plain = mock(ServerHttpRequest.class);
        assertFalse(interceptor.beforeHandshake(plain, response, wsHandler, new HashMap<>()));
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void noToken_rejected() {
        when(httpRequest.getHeader("Authorization")).thenReturn(null);
        when(httpRequest.getHeader("Sec-WebSocket-Protocol")).thenReturn(null);
        Map<String, Object> attrs = new HashMap<>();
        assertFalse(interceptor.beforeHandshake(servletRequest(), response, wsHandler, attrs));
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void blacklisted_rejected() throws Exception {
        when(httpRequest.getHeader("Authorization")).thenReturn("Bearer tok1");
        when(jwtUtils.verify("tok1")).thenReturn(jwt);
        when(jwt.getIssuedAt()).thenReturn(new java.util.Date(1000L));
        when(jwtBlacklistService.isTokenValid("tok1", "u1", 1000L)).thenReturn(false);
        Map<String, Object> attrs = new HashMap<>();
        assertFalse(interceptor.beforeHandshake(servletRequest(), response, wsHandler, attrs));
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validToken_setsAttributes() throws Exception {
        when(httpRequest.getHeader("Authorization")).thenReturn("Bearer tok1");
        when(jwtUtils.verify("tok1")).thenReturn(jwt);
        when(jwt.getIssuedAt()).thenReturn(new java.util.Date(2000L));
        when(jwt.getClaim("role")).thenReturn(claim);
        when(jwtBlacklistService.isTokenValid("tok1", "u1", 2000L)).thenReturn(true);
        Map<String, Object> attrs = new HashMap<>();
        assertTrue(interceptor.beforeHandshake(servletRequest(), response, wsHandler, attrs));
        assertEquals("u1", attrs.get("userId"));
        assertEquals("u1", attrs.get("role"));
    }

    @Test
    void secWebSocketProtocolToken() throws Exception {
        when(httpRequest.getHeader("Authorization")).thenReturn(null);
        when(httpRequest.getHeader("Sec-WebSocket-Protocol")).thenReturn("Bearer tok2");
        when(jwtUtils.verify("tok2")).thenReturn(jwt);
        when(jwt.getIssuedAt()).thenReturn(null); // issuedAt null → 0
        when(jwtBlacklistService.isTokenValid("tok2", "u1", 0L)).thenReturn(true);
        Map<String, Object> attrs = new HashMap<>();
        assertTrue(interceptor.beforeHandshake(servletRequest(), response, wsHandler, attrs));
        assertEquals("u1", attrs.get("userId"));
    }

    @Test
    void verifyThrows_orNullJwt_orNullUserId_rejected() throws Exception {
        when(httpRequest.getHeader("Authorization")).thenReturn("Bearer tok1");
        // verify 抛异常
        doThrow(new RuntimeException("bad sig")).when(jwtUtils).verify("tok1");
        Map<String, Object> attrs = new HashMap<>();
        assertFalse(interceptor.beforeHandshake(servletRequest(), response, wsHandler, attrs));

        // verify 返回 null
        doReturn(null).when(jwtUtils).verify("tok1");
        assertFalse(interceptor.beforeHandshake(servletRequest(), response, wsHandler, new HashMap<>()));

        // userId 为 null
        doReturn(jwt).when(jwtUtils).verify("tok1");
        when(claim.asString()).thenReturn(null);
        assertFalse(interceptor.beforeHandshake(servletRequest(), response, wsHandler, new HashMap<>()));
    }

    @Test
    void afterHandshake_noop() {
        interceptor.afterHandshake(servletRequest(), response, wsHandler, null);
    }
}
