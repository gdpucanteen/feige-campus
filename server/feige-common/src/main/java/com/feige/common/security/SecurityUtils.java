package com.feige.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 安全上下文工具类 — 从当前HTTP请求中提取用户信息
 *
 * JwtAuthenticationFilter 将 userId / schoolId 放入 request attribute,
 * 本工具类提供静态方法在任何层获取当前用户信息。
 */
public final class SecurityUtils {

    private SecurityUtils() {}

    /**
     * 获取当前请求的 HttpServletRequest
     */
    private static HttpServletRequest getCurrentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attrs != null ? attrs.getRequest() : null;
    }

    /**
     * 获取当前用户ID
     */
    public static String getCurrentUserId() {
        HttpServletRequest request = getCurrentRequest();
        if (request == null) return null;
        return (String) request.getAttribute("userId");
    }

    /**
     * 获取当前学校ID（多租户标识）
     * @return schoolId，未登录或无学校信息时返回 null
     */
    public static Long getCurrentSchoolId() {
        HttpServletRequest request = getCurrentRequest();
        if (request == null) return null;
        Object schoolId = request.getAttribute("schoolId");
        if (schoolId == null) return null;
        if (schoolId instanceof Long) return (Long) schoolId;
        if (schoolId instanceof Number) return ((Number) schoolId).longValue();
        return null;
    }

    /**
     * 检查当前用户是否为管理员
     * 修复 L4: 检查 ROLE_ADMIN 权限，而非仅检查 userId 是否存在
     */
    public static boolean isAdmin() {
        HttpServletRequest request = getCurrentRequest();
        if (request == null) return false;
        Object userId = request.getAttribute("userId");
        if (userId == null) return false;
        // 检查 SecurityContext 中的 ADMIN 角色
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream()
                    .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        }
        return false;
    }

    /**
     * S8修复: 验证密钥不能在生产环境使用开发默认值
     * 提取自 AuthController 和 UserServiceImpl 中重复的 validateHmacSecret 逻辑
     *
     * @param secretValue 密钥值
     * @param secretName 密钥名称（用于错误消息）
     * @throws IllegalStateException 如果生产环境使用了开发默认密钥
     */
    public static void validateSecret(String secretValue, String secretName) {
        if ("dev-hmac-secret-do-not-use-in-production".equals(secretValue)) {
            String profile = System.getProperty("spring.profiles.active",
                    System.getenv().getOrDefault("SPRING_PROFILES_ACTIVE", "dev"));
            if ("prod".equals(profile)) {
                throw new IllegalStateException(
                        "生产环境必须配置 " + secretName + "，不能使用默认开发值");
            }
        }
    }
}
