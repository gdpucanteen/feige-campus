package com.feige.web.security;

import com.feige.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RateLimitAspectTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ProceedingJoinPoint joinPoint;
    @Mock private Signature signature;
    @Mock private RateLimit rateLimit;

    private RateLimitAspect aspect;

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void allowedRequestUsesGlobalIdentityAndProceeds() throws Throwable {
        aspect = new RateLimitAspect(redisTemplate);
        when(rateLimit.name()).thenReturn("test");
        when(rateLimit.key()).thenReturn("global");
        when(rateLimit.limit()).thenReturn(3);
        when(rateLimit.window()).thenReturn(60);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(1L);
        when(joinPoint.proceed()).thenReturn("ok");

        assertEquals("ok", aspect.around(joinPoint, rateLimit));
        verify(joinPoint).proceed();
    }

    @Test
    void userIdentityUsesAuthenticatedRequestAttribute() throws Throwable {
        aspect = new RateLimitAspect(redisTemplate);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.10");
        request.setAttribute("userId", "user-7");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(rateLimit.name()).thenReturn("user-test");
        when(rateLimit.key()).thenReturn("user");
        when(rateLimit.limit()).thenReturn(1);
        when(rateLimit.window()).thenReturn(10);
        lenient().when(joinPoint.getSignature()).thenReturn(signature);
        lenient().when(signature.toShortString()).thenReturn("demo()");
        when(redisTemplate.execute(any(RedisScript.class), anyList(), eq("1"), eq("10"))).thenReturn(1L);
        when(joinPoint.proceed()).thenReturn(Boolean.TRUE);

        assertEquals(Boolean.TRUE, aspect.around(joinPoint, rateLimit));
        verify(redisTemplate).execute(any(RedisScript.class),
                eq(java.util.List.of("feige:rate:limit:user-test:user:user-7")), eq("1"), eq("10"));
    }

    @Test
    void ipIdentityFallsBackToUnknownWithoutRequestContext() throws Throwable {
        aspect = new RateLimitAspect(redisTemplate);
        when(rateLimit.name()).thenReturn("ip-test");
        when(rateLimit.key()).thenReturn("ip");
        when(rateLimit.limit()).thenReturn(5);
        when(rateLimit.window()).thenReturn(30);
        lenient().when(joinPoint.getSignature()).thenReturn(signature);
        lenient().when(signature.toShortString()).thenReturn("demo()");
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(1L);
        when(joinPoint.proceed()).thenReturn(null);

        assertNull(aspect.around(joinPoint, rateLimit));
        verify(redisTemplate).execute(any(RedisScript.class),
                eq(java.util.List.of("feige:rate:limit:ip-test:ip:unknown")), eq("5"), eq("30"));
    }

    @Test
    void deniedOrUnavailableRedisFailsClosed() throws Throwable {
        aspect = new RateLimitAspect(redisTemplate);
        when(rateLimit.name()).thenReturn("test");
        when(rateLimit.key()).thenReturn("invalid");
        when(rateLimit.limit()).thenReturn(1);
        when(rateLimit.window()).thenReturn(60);
        lenient().when(joinPoint.getSignature()).thenReturn(signature);
        lenient().when(signature.toShortString()).thenReturn("demo()");

        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(0L);
        assertThrows(BusinessException.class, () -> aspect.around(joinPoint, rateLimit));
        verify(joinPoint, never()).proceed();

        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(null);
        assertThrows(BusinessException.class, () -> aspect.around(joinPoint, rateLimit));
        doThrow(new IllegalStateException("down")).when(redisTemplate)
                .execute(any(RedisScript.class), anyList(), anyString(), anyString());
        assertThrows(BusinessException.class, () -> aspect.around(joinPoint, rateLimit));
    }

    @Test
    void userIdentityFallsBackToIpWhenAttributeMissing() throws Throwable {
        aspect = new RateLimitAspect(redisTemplate);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.5");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(rateLimit.name()).thenReturn("user-test");
        when(rateLimit.key()).thenReturn("user");
        when(rateLimit.limit()).thenReturn(1);
        when(rateLimit.window()).thenReturn(10);
        lenient().when(joinPoint.getSignature()).thenReturn(signature);
        lenient().when(signature.toShortString()).thenReturn("demo()");
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(1L);
        when(joinPoint.proceed()).thenReturn("ok");

        assertEquals("ok", aspect.around(joinPoint, rateLimit));
        verify(redisTemplate).execute(any(RedisScript.class),
                eq(java.util.List.of("feige:rate:limit:user-test:user:203.0.113.5")), eq("1"), eq("10"));
    }
}
