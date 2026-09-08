package com.feige.web;

import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.event.ContentPublishedEvent;
import com.feige.common.event.ErrandOrderCreatedEvent;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.event.UserRegisteredEvent;
import com.feige.web.service.AlertServiceImpl;
import com.feige.web.config.CompositeHealthIndicator;
import com.feige.web.config.ProductionSecurityValidator;
import com.feige.web.config.WebSocketConfig;
import com.feige.web.security.JwtBlacklistService;
import com.feige.web.security.JwtHandshakeInterceptor;
import com.feige.web.security.JwtAuthenticationFilter;
import com.feige.web.security.PaymentCallbackIpFilter;
import com.feige.web.ws.NotificationEventService;
import com.feige.web.ws.WebSocketEventListener;
import com.feige.web.ws.WebSocketMessage;
import com.feige.web.ws.WebSocketSessionRegistry;
import com.feige.web.ws.WebSocketPushService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.actuate.health.Status;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.WebSocketSession;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InfrastructureCoverageTest {
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private DataSource dataSource;
    @Mock private RedisConnectionFactory redisFactory;
    @Mock private RedisConnection redisConnection;
    @Mock private RestClient restClient;
    @Mock private RestClient.RequestBodyUriSpec uriSpec;
    @Mock private RestClient.RequestBodySpec bodySpec;
    @Mock private RestClient.ResponseSpec responseSpec;
    @Mock private WebSocketSessionRegistry registry;
    @Mock private WebSocketSession session;
    @Mock private com.feige.common.security.JwtUtils jwtUtils;
    @Mock private JwtBlacklistService blacklistService;
    @Mock private ServerHttpResponse serverHttpResponse;

    @BeforeEach
    void setUpRedis() {
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void alertServiceHonorsConfigurationCooldownAndBuildsSignedMessages() throws Exception {
        AlertServiceImpl alert = new AlertServiceImpl(restClient, new ObjectMapper());
        assertFalse(alert.isWebhookConfigured());
        alert.sendAlert("cpu", "warn", 91, 80, Map.of("host", "test"));
        verifyNoInteractions(restClient);

        ReflectionTestUtils.setField(alert, "enabled", true);
        ReflectionTestUtils.setField(alert, "webhookUrl", "https://example.test/hook");
        assertTrue(alert.isWebhookConfigured());
        when(restClient.post()).thenReturn(uriSpec);
        when(uriSpec.uri(anyString())).thenReturn(bodySpec);
        when(bodySpec.contentType(any())).thenReturn(bodySpec);
        when(bodySpec.body(any(Map.class))).thenReturn(bodySpec);
        when(bodySpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.toBodilessEntity()).thenReturn(ResponseEntity.ok().build());
        alert.sendAlert("cpu", "warn", 91, 80, Map.of("host", "test"));
        alert.sendAlert("cpu", "warn", 92, 80, null);
        verify(restClient, times(1)).post();

        String message = ReflectionTestUtils.invokeMethod(alert, "buildAlertMessage",
                "cpu", "warn", 91D, 80D, Map.of("host", "test"));
        assertTrue(message.contains("cpu") && message.contains("host"));
        String signed = ReflectionTestUtils.invokeMethod(alert, "signUrl", "https://x/hook", "secret");
        assertTrue(signed.startsWith("https://x/hook&timestamp=") && signed.contains("&sign="));
    }

    @Test
    void compositeHealthReportsHealthyAndDependencyFailures() throws Exception {
        CompositeHealthIndicator indicator = new CompositeHealthIndicator(dataSource, redisFactory);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(3)).thenReturn(true);
        when(redisFactory.getConnection()).thenReturn(redisConnection);
        when(redisConnection.ping()).thenReturn("PONG");
        assertEquals(Status.UP, indicator.health().getStatus());

        when(connection.isValid(3)).thenReturn(false);
        assertEquals(Status.DOWN, indicator.health().getStatus());
        when(dataSource.getConnection()).thenThrow(new IllegalStateException("db down"));
        when(redisFactory.getConnection()).thenThrow(new IllegalStateException("redis down"));
        assertEquals(Status.DOWN, indicator.health().getStatus());
    }

    @Test
    void productionSecurityValidatorStopsUnsafeProdAndAllowsSafeConfig() {
        org.springframework.core.env.Environment env = mock(org.springframework.core.env.Environment.class);
        ProductionSecurityValidator validator = new ProductionSecurityValidator(env);
        when(env.matchesProfiles("prod")).thenReturn(false);
        assertDoesNotThrow(validator::validateProductionSecurity);

        when(env.matchesProfiles("prod")).thenReturn(true);
        ReflectionTestUtils.setField(validator, "jwtAccessSecret", "dev-access-secret");
        ReflectionTestUtils.setField(validator, "jwtRefreshSecret", "dev-refresh-secret");
        ReflectionTestUtils.setField(validator, "phoneHmacSecret", "dev-hmac-secret");
        ReflectionTestUtils.setField(validator, "dbPassword", "");
        ReflectionTestUtils.setField(validator, "redisPassword", "");
        ReflectionTestUtils.setField(validator, "wechatAppSecret", "");
        when(env.getProperty("springdoc.api-docs.enabled", Boolean.class, false)).thenReturn(true);
        assertThrows(IllegalStateException.class, validator::validateProductionSecurity);

        ReflectionTestUtils.setField(validator, "jwtAccessSecret", "access-production");
        ReflectionTestUtils.setField(validator, "jwtRefreshSecret", "refresh-production");
        ReflectionTestUtils.setField(validator, "phoneHmacSecret", "hmac-production");
        ReflectionTestUtils.setField(validator, "dbPassword", "db");
        ReflectionTestUtils.setField(validator, "redisPassword", "redis");
        ReflectionTestUtils.setField(validator, "wechatAppSecret", "wechat");
        when(env.getProperty("springdoc.api-docs.enabled", Boolean.class, false)).thenReturn(false);
        assertDoesNotThrow(validator::validateProductionSecurity);
    }

    @Test
    void jwtBlacklistServiceUsesSingleGetsAndConfiguredTtl() {
        JwtBlacklistService service = new JwtBlacklistService(redis);
        ReflectionTestUtils.setField(service, "refreshExpireSeconds", 3600L);
        service.blacklistToken("t1", 0);
        verify(values, never()).set(anyString(), anyString(), anyLong(), any());
        service.blacklistToken("t1", 60);
        verify(values).set(contains("t1"), eq("1"), eq(60L), eq(TimeUnit.SECONDS));
        when(values.get(anyString())).thenReturn("1", null);
        assertTrue(service.isBlacklisted("t1"));
        assertFalse(service.isBlacklisted("t1"));
        service.blacklistUser("u1");
        verify(values).set(contains("user:u1"), anyString(), eq(3600L), eq(TimeUnit.SECONDS));
        when(values.get(contains("user:u1"))).thenReturn(null, "bad", "100", "100");
        assertNull(service.getUserBlacklistTime("u1"));
        assertNull(service.getUserBlacklistTime("u1"));
        assertEquals(100L, service.getUserBlacklistTime("u1"));
        when(values.get(contains("token:blacklist:t2"))).thenReturn(null);
        when(values.get(contains("user:u2"))).thenReturn("200");
        assertFalse(service.isTokenValid("t2", "u2", 100));
        assertTrue(service.isTokenValid("t2", "u2", 300));
        when(values.get(contains("user:u2"))).thenReturn("bad");
        assertTrue(service.isTokenValid("t2", "u2", 100));
    }

    @Test
    void websocketEventsPushOnlineAndBufferOfflineNotifications() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        WebSocketEventListener listener = new WebSocketEventListener(registry, mapper);
        when(registry.getLocalSession("u1")).thenReturn(session);
        when(session.isOpen()).thenReturn(true);
        listener.handlePaymentCompleted(new PaymentCompletedEvent("p1", "u1", BigDecimal.ONE, "VIP"));
        listener.handleContentPublished(new ContentPublishedEvent("c1", "u1", 1, null));
        listener.handleErrandOrderCreated(new ErrandOrderCreatedEvent("o1", "u1", 1, null));
        listener.handleUserRegistered(new UserRegisteredEvent("u1", 1, "phone"));
        verify(session, atLeast(4)).sendMessage(any());

        when(registry.getLocalSession("u2")).thenReturn(null);
        listener.handlePaymentCompleted(new PaymentCompletedEvent("p2", "u2", BigDecimal.TEN, "ORDER"));
        verify(registry).bufferOfflineMessage(eq("u2"), anyString());

        WebSocketPushService push = new WebSocketPushService(registry, mapper);
        push.pushToUser("u2", WebSocketMessage.pong());
        verify(registry, atLeast(2)).bufferOfflineMessage(eq("u2"), anyString());
    }

    @Test
    void notificationEventPublishesRealtimeAndRedisEventsIncludingBatch() throws Exception {
        WebSocketPushService push = mock(WebSocketPushService.class);
        NotificationEventService service = new NotificationEventService(push, redis, new ObjectMapper());
        service.publishNotification("u1", 2, null, null, null, null);
        service.publishBatchNotification(List.of("u1", "u2"), 3, "sender", "name", "content", "r1");
        verify(push, times(3)).pushToUser(anyString(), any(WebSocketMessage.class));
        verify(redis, times(3)).convertAndSend(eq("feige:notifications"), anyString());
    }

    @Test
    void jwtHandshakeAcceptsBearerAndRejectsMissingOrBlacklistedTokens() {
        JwtHandshakeInterceptor interceptor = new JwtHandshakeInterceptor(jwtUtils, blacklistService);
        MockHttpServletRequest servlet = new MockHttpServletRequest();
        servlet.addHeader("Authorization", "Bearer token");
        ServletServerHttpRequest request = new ServletServerHttpRequest(servlet);
        DecodedJWT jwt = mock(DecodedJWT.class);
        Claim userClaim = mock(Claim.class);
        Claim roleClaim = mock(Claim.class);
        when(jwtUtils.verify("token")).thenReturn(jwt);
        when(jwt.getClaim("userId")).thenReturn(userClaim);
        when(jwt.getClaim("role")).thenReturn(roleClaim);
        when(userClaim.asString()).thenReturn("u1");
        when(roleClaim.asString()).thenReturn("user");
        when(jwt.getIssuedAt()).thenReturn(java.util.Date.from(Instant.ofEpochSecond(10)));
        when(blacklistService.isTokenValid("token", "u1", 10000L)).thenReturn(true);
        Map<String, Object> attrs = new java.util.HashMap<>();
        assertTrue(interceptor.beforeHandshake(request, serverHttpResponse, null, attrs));
        assertEquals("u1", attrs.get("userId"));
        when(blacklistService.isTokenValid(anyString(), anyString(), anyLong())).thenReturn(false);
        assertFalse(interceptor.beforeHandshake(request, serverHttpResponse, null, new java.util.HashMap<>()));
        verify(serverHttpResponse).setStatusCode(HttpStatus.UNAUTHORIZED);

        MockHttpServletRequest missing = new MockHttpServletRequest();
        assertFalse(interceptor.beforeHandshake(new ServletServerHttpRequest(missing), serverHttpResponse, null,
                new java.util.HashMap<>()));
        verify(serverHttpResponse, times(2)).setStatusCode(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void websocketConfigCreatesBoundedContainerSettings() {
        WebSocketConfig config = new WebSocketConfig(null, null, null, null);
        Object container = config.createWebSocketContainer();
        assertNotNull(container);
    }

    @Test
    void paymentCallbackIpFilterEnforcesConfiguredAllowlistOnlyOnCallbacks() throws Exception {
        org.springframework.core.env.Environment env = mock(org.springframework.core.env.Environment.class);
        PaymentCallbackIpFilter filter = new PaymentCallbackIpFilter(env);
        ReflectionTestUtils.setField(filter, "allowedIpsStr", " 10.0.0.1,10.0.0.2 ");
        when(env.getActiveProfiles()).thenReturn(new String[]{"dev"});
        filter.init(null);

        MockHttpServletRequest other = new MockHttpServletRequest();
        other.setRequestURI("/v1/content");
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(other, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());

        MockHttpServletRequest allowed = new MockHttpServletRequest();
        allowed.setRequestURI("/v1/payment/paySuccess");
        allowed.setRemoteAddr("10.0.0.1");
        MockFilterChain allowedChain = new MockFilterChain();
        filter.doFilter(allowed, new MockHttpServletResponse(), allowedChain);
        assertNotNull(allowedChain.getRequest());

        MockHttpServletRequest denied = new MockHttpServletRequest();
        denied.setRequestURI("/v1/payment/refundSuccess");
        denied.setRemoteAddr("10.0.0.9");
        MockHttpServletResponse deniedResponse = new MockHttpServletResponse();
        filter.doFilter(denied, deniedResponse, new MockFilterChain());
        assertEquals(403, deniedResponse.getStatus());

        filter.destroy();
        ReflectionTestUtils.setField(filter, "allowedIpsStr", "");
        assertDoesNotThrow(() -> filter.init(null));
        when(env.getActiveProfiles()).thenReturn(new String[]{"prod"});
        filter.destroy();
        assertThrows(IllegalStateException.class, () -> filter.init(null));
    }

    @Test
    void jwtAuthenticationFilterAcceptsBearerAndWebsocketHeadersAndAlwaysContinuesChain() throws Exception {
        ExposedJwtFilter filter = new ExposedJwtFilter(jwtUtils, blacklistService);
        DecodedJWT jwt = mock(DecodedJWT.class);
        Claim user = mock(Claim.class);
        Claim role = mock(Claim.class);
        Claim school = mock(Claim.class);
        when(jwtUtils.verify(anyString())).thenReturn(jwt);
        when(jwt.getClaim("userId")).thenReturn(user);
        when(jwt.getClaim("role")).thenReturn(role);
        when(jwt.getClaim("schoolId")).thenReturn(school);
        when(user.asString()).thenReturn("u1");
        when(role.asString()).thenReturn("admin");
        when(school.asLong()).thenReturn(7L);
        when(jwt.getIssuedAt()).thenReturn(java.util.Date.from(Instant.ofEpochSecond(5)));
        when(blacklistService.isTokenValid(anyString(), eq("u1"), eq(5000L))).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer token");
        MockFilterChain chain = new MockFilterChain();
        filter.invoke(request, new MockHttpServletResponse(), chain);
        assertEquals("u1", request.getAttribute("userId"));
        assertEquals(7L, request.getAttribute("schoolId"));
        assertNotNull(chain.getRequest());

        MockHttpServletRequest websocketRequest = new MockHttpServletRequest();
        websocketRequest.addHeader("Sec-WebSocket-Protocol", "Bearer socket-token");
        filter.invoke(websocketRequest, new MockHttpServletResponse(), new MockFilterChain());
        verify(jwtUtils).verify("socket-token");

        when(jwtUtils.verify("broken")).thenThrow(new IllegalArgumentException("bad token"));
        MockHttpServletRequest broken = new MockHttpServletRequest();
        broken.addHeader("Authorization", "Bearer broken");
        assertDoesNotThrow(() -> filter.invoke(broken, new MockHttpServletResponse(), new MockFilterChain()));

        when(blacklistService.isTokenValid(anyString(), eq("u1"), anyLong())).thenReturn(false);
        MockHttpServletRequest blacklisted = new MockHttpServletRequest();
        blacklisted.addHeader("Authorization", "Bearer token");
        assertDoesNotThrow(() -> filter.invoke(blacklisted, new MockHttpServletResponse(), new MockFilterChain()));
    }

    private static class ExposedJwtFilter extends JwtAuthenticationFilter {
        ExposedJwtFilter(com.feige.common.security.JwtUtils jwtUtils, JwtBlacklistService blacklist) {
            super(jwtUtils, blacklist);
        }
        void invoke(MockHttpServletRequest req, MockHttpServletResponse resp, FilterChain chain)
                throws ServletException, java.io.IOException {
            super.doFilterInternal(req, resp, chain);
        }
    }
}
