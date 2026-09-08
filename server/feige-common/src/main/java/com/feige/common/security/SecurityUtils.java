package com.feige.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 安全上下文工具类 — 从当前HTTP请求中提取用户信息
 *
 * JwtAuthenticationFilter 将 userId / schoolId 放入 request attribute,
 * 本工具类提供静态方法在任何层获取当前用户信息。
 *
 * INFRA-027修复: 通过Spring事件注入Environment，替代System.getProperty获取profile
 */
@Component
public final class SecurityUtils {

    private SecurityUtils() {}

    // INFRA-027修复: 使用Environment获取profile，替代System.getProperty
    private static volatile Environment environment;

    /**
     * 由Spring容器在启动时通过ContextRefreshedEvent注入Environment
     * INFRA-027修复: 从ApplicationContext中获取Environment，确保profile检测准确
     * SpotBugs ST_WRITE_TO_STATIC_FROM_INSTANCE_METHOD 修复: 实例监听器仅桥接，
     * 静态字段的写入收敛在静态 setter 中（标准静态持有模式）
     */
    @EventListener(ContextRefreshedEvent.class)
    public void onContextRefreshed(ContextRefreshedEvent event) {
        setEnvironment(event.getApplicationContext().getEnvironment());
    }

    private static void setEnvironment(Environment env) {
        environment = env;
    }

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
        if (!hasAuthority("ROLE_ADMIN")) return false;
        HttpServletRequest request = getCurrentRequest();
        return request != null && request.getAttribute("userId") != null;
    }

    /**
     * 检查当前用户是否为超级管理员（平台级，跨学校租户）
     * 角色由 JwtAuthenticationFilter 根据 JWT role claim 映射为 ROLE_SUPER_ADMIN
     */
    public static boolean isSuperAdmin() {
        return hasAuthority("ROLE_SUPER_ADMIN");
    }

    private static boolean hasAuthority(String authority) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream()
                    .anyMatch(a -> a.getAuthority().equals(authority));
        }
        return false;
    }

    /**
     * S8修复: 验证密钥不能在生产环境使用开发默认值
     * 提取自 AuthController 和 UserServiceImpl 中重复的 validateHmacSecret 逻辑
     *
     * INFRA-027修复: 改用 Environment.getActiveProfiles() 获取 profile，
     * 替代 System.getProperty/System.getenv，防止通过系统属性绕过profile检测
     *
     * @param secretValue 密钥值
     * @param secretName 密钥名称（用于错误消息）
     * @throws IllegalStateException 如果生产环境使用了开发默认密钥
     */
    public static void validateSecret(String secretValue, String secretName) {
        if ("dev-hmac-secret-do-not-use-in-production".equals(secretValue)) {
            boolean isProd = false;
            if (environment != null) {
                // INFRA-027修复: 使用 Environment.getActiveProfiles()
                for (String profile : environment.getActiveProfiles()) {
                    if ("prod".equals(profile)) {
                        isProd = true;
                        break;
                    }
                }
            }
            // Bug #229修复: 移除 System.getProperty/System.getenv 降级路径
            // Environment 未注入时，保守处理为非生产环境（不阻止启动）
            // 生产环境的强制校验由 ProductionSecurityValidator 负责
            if (isProd) {
                throw new IllegalStateException(
                        "生产环境必须配置 " + secretName + "，不能使用默认开发值");
            }
        }
    }
}
