package com.feige.common.security;

import com.auth0.jwt.exceptions.JWTVerificationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityAndCryptoCoverageTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        ReflectionTestUtils.setField(SecurityUtils.class, "environment", null);
    }

    @Test
    void securityUtils_contextRefreshLoadsEnvironment() {
        Environment environment = mock(Environment.class);
        org.springframework.context.ApplicationContext context = mock(org.springframework.context.ApplicationContext.class);
        when(context.getEnvironment()).thenReturn(environment);

        ReflectionTestUtils.invokeMethod(newSecurityUtils(), "onContextRefreshed",
                new org.springframework.context.event.ContextRefreshedEvent(context));
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});

        assertThrows(IllegalStateException.class,
                () -> SecurityUtils.validateSecret("dev-hmac-secret-do-not-use-in-production", "hmac"));
    }

    @Test
    void securityUtils_adminRequiresUserIdAndRole() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user", null, java.util.List.of()));
        assertFalse(SecurityUtils.isAdmin());
    }

    @Test
    void rsa_rejectsNullHmacInputsAsBusinessError() {
        assertThrows(Exception.class, () -> RsaUtils.hmacSha256(null, "secret"));
        assertThrows(Exception.class, () -> RsaUtils.hmacSha256("data", null));
    }

    @Test
    void jwt_rejectsMissingOrShortSecrets() {
        assertThrows(IllegalStateException.class,
                () -> new JwtUtils(null, "refresh-secret-which-is-long-enough-123", 1, 1, "issuer", "audience"));
        assertThrows(IllegalStateException.class,
                () -> new JwtUtils("short", "refresh-secret-which-is-long-enough-123", 1, 1, "issuer", "audience"));
    }

    @Test
    void jwt_refreshVerificationRejectsBlankToken() {
        JwtUtils jwt = new JwtUtils("access-secret-which-is-long-enough-123", "refresh-secret-which-is-long-enough-123", 60, 60, "issuer", "audience");

        assertThrows(JWTVerificationException.class, () -> jwt.verifyRefreshToken(" "));
        assertNull(jwt.getSchoolId(" "));
    }

    private SecurityUtils newSecurityUtils() {
        try {
            var constructor = SecurityUtils.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
