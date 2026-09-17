package com.feige.common.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * SecurityUtils 安全上下文工具类单元测试
 *
 * 覆盖:
 *  - getCurrentUserId: 有请求/无请求
 *  - getCurrentSchoolId: Long类型/Number类型/null
 *  - isAdmin: 有ADMIN角色/无ADMIN角色/无请求
 *  - validateSecret: 开发默认值/生产环境/非默认值
 */
@Tag("unit")
class SecurityUtilsTest {

    @BeforeEach
    void setUp() {
        // 清理 SecurityContext
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("getCurrentUserId-无请求时返回null")
    void getCurrentUserId_noRequest_returnsNull() {
        RequestContextHolder.resetRequestAttributes();
        assertNull(SecurityUtils.getCurrentUserId());
    }

    @Test
    @DisplayName("getCurrentUserId-有请求时返回userId")
    void getCurrentUserId_withRequest_returnsUserId() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", "user123");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertEquals("user123", SecurityUtils.getCurrentUserId());
    }

    @Test
    @DisplayName("getCurrentUserId-请求中无userId属性返回null")
    void getCurrentUserId_noUserIdAttr_returnsNull() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertNull(SecurityUtils.getCurrentUserId());
    }

    @Test
    @DisplayName("getCurrentSchoolId-无请求时返回null")
    void getCurrentSchoolId_noRequest_returnsNull() {
        RequestContextHolder.resetRequestAttributes();
        assertNull(SecurityUtils.getCurrentSchoolId());
    }

    @Test
    @DisplayName("getCurrentSchoolId-Long类型返回正确值")
    void getCurrentSchoolId_longType_returnsCorrectValue() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("schoolId", 5L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertEquals(5L, SecurityUtils.getCurrentSchoolId());
    }

    @Test
    @DisplayName("getCurrentSchoolId-Integer类型转换为Long")
    void getCurrentSchoolId_integerType_convertsToLong() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("schoolId", 3);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertEquals(3L, SecurityUtils.getCurrentSchoolId());
    }

    @Test
    @DisplayName("getCurrentSchoolId-null属性返回null")
    void getCurrentSchoolId_nullAttr_returnsNull() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertNull(SecurityUtils.getCurrentSchoolId());
    }

    @Test
    @DisplayName("getCurrentSchoolId-字符串类型返回null")
    void getCurrentSchoolId_stringType_returnsNull() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("schoolId", "not-a-number");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertNull(SecurityUtils.getCurrentSchoolId());
    }

    @Test
    @DisplayName("isAdmin-有ROLE_ADMIN返回true")
    void isAdmin_withAdminRole_returnsTrue() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", "admin001");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin001", null,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertTrue(SecurityUtils.isAdmin());
    }

    @Test
    @DisplayName("isAdmin-有ROLE_USER返回false")
    void isAdmin_withUserRole_returnsFalse() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", "user001");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user001", null,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_USER"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertFalse(SecurityUtils.isAdmin());
    }

    @Test
    @DisplayName("isAdmin-无Authentication返回false")
    void isAdmin_noAuth_returnsFalse() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", "user001");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SecurityContextHolder.clearContext();
        assertFalse(SecurityUtils.isAdmin());
    }

    @Test
    @DisplayName("isAdmin-无请求返回false")
    void isAdmin_noRequest_returnsFalse() {
        RequestContextHolder.resetRequestAttributes();
        assertFalse(SecurityUtils.isAdmin());
    }

    @Test
    @DisplayName("isAdmin-无userId属性返回false")
    void isAdmin_noUserIdAttr_returnsFalse() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin001", null,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertFalse(SecurityUtils.isAdmin());
    }

    @Nested
    @DisplayName("validateSecret 密钥验证")
    class ValidateSecretTest {

        @Test
        @DisplayName("非默认密钥不抛出异常")
        void validateSecret_nonDefault_noException() {
            assertDoesNotThrow(() -> SecurityUtils.validateSecret("my-custom-secret", "jwt.secret"));
        }

        @Test
        @DisplayName("开发环境默认密钥不抛出异常")
        void validateSecret_devDefault_noException() {
            // 清空 environment
            ReflectionTestUtils.setField(SecurityUtils.class, "environment", null);
            // 默认为dev环境
            assertDoesNotThrow(() -> SecurityUtils.validateSecret("dev-hmac-secret-do-not-use-in-production", "hmac.secret"));
        }

        @Test
        @DisplayName("生产环境默认密钥抛出IllegalStateException")
        void validateSecret_prodDefault_throwsException() {
            Environment mockEnv = mock(Environment.class);
            when(mockEnv.getActiveProfiles()).thenReturn(new String[]{"prod"});
            ReflectionTestUtils.setField(SecurityUtils.class, "environment", mockEnv);

            assertThrows(IllegalStateException.class,
                    () -> SecurityUtils.validateSecret("dev-hmac-secret-do-not-use-in-production", "hmac.secret"));
        }

        @Test
        @DisplayName("生产环境非默认密钥不抛出异常")
        void validateSecret_prodCustom_noException() {
            Environment mockEnv = mock(Environment.class);
            when(mockEnv.getActiveProfiles()).thenReturn(new String[]{"prod"});
            ReflectionTestUtils.setField(SecurityUtils.class, "environment", mockEnv);

            assertDoesNotThrow(() -> SecurityUtils.validateSecret("prod-strong-secret-key", "hmac.secret"));
        }

        @Test
        @DisplayName("Environment为null时降级到系统属性检查dev环境")
        void validateSecret_nullEnv_fallbackToSystemProperty() {
            ReflectionTestUtils.setField(SecurityUtils.class, "environment", null);
            // 不设置prod系统属性，默认dev环境
            assertDoesNotThrow(() -> SecurityUtils.validateSecret("dev-hmac-secret-do-not-use-in-production", "hmac.secret"));
        }
    }
}
