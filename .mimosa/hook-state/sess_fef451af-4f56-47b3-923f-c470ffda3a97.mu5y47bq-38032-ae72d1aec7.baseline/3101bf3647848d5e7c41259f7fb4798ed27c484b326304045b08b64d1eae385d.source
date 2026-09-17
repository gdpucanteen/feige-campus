package com.feige.web.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.function.Supplier;

/**
 * 基于注解的公开API授权管理器
 *
 * INFRA-049修复: 替代SecurityConfig中30+硬编码URL的permitAll配置。
 * 在运行时通过RequestMappingHandlerMapping查找请求对应的Controller方法，
 * 检查是否标记了@PublicApi注解：
 *   - 标记了@PublicApi → 放行（无需认证）
 *   - 未标记@PublicApi → 要求认证
 *
 * 优势:
 *   1. 消除SecurityConfig中30+硬编码URL，新增公开接口只需加注解
 *   2. 默认安全：未标记的接口自动要求认证，减少遗漏风险
 *   3. 运行时检查，无启动时Bean初始化顺序问题
 *
 * 兼容性修复: Spring Security 6.x 中 AuthorizationManager 的泛型参数
 * 应为 RequestAuthorizationContext（非 HttpServletRequest），
 * AuthorizationDecision.ALLOWED 已移除，改用 new AuthorizationDecision(true)。
 */
@Slf4j
@Component
public class PublicApiAuthorizationManager implements AuthorizationManager<RequestAuthorizationContext> {

    private final RequestMappingHandlerMapping handlerMapping;

    public PublicApiAuthorizationManager(@Lazy RequestMappingHandlerMapping handlerMapping) {
        this.handlerMapping = handlerMapping;
    }

    @Override
    public AuthorizationDecision check(Supplier<Authentication> authentication, RequestAuthorizationContext context) {
        HttpServletRequest request = context.getRequest();

        // 1. 检查请求是否匹配@PublicApi标记的Controller方法
        if (isPublicApi(request)) {
            return new AuthorizationDecision(true);
        }

        // 2. 非公开API，要求认证
        Authentication auth = authentication.get();
        boolean authenticated = auth != null
                && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken);
        return new AuthorizationDecision(authenticated);
    }

    /**
     * 判断请求是否匹配@PublicApi标记的Controller方法
     */
    private boolean isPublicApi(HttpServletRequest request) {
        try {
            // Security filters run before DispatcherServlet stores the selected handler
            // on the request. Match the registered mappings directly instead of calling
            // getHandler(request), which depends on that later lifecycle step.
            for (var entry : handlerMapping.getHandlerMethods().entrySet()) {
                RequestMappingInfo mapping = entry.getKey();
                HandlerMethod handlerMethod = entry.getValue();
                if ((handlerMethod.hasMethodAnnotation(PublicApi.class)
                        || handlerMethod.getBeanType().isAnnotationPresent(PublicApi.class))
                        && mapping.getMatchingCondition(request) != null) {
                    return true;
                }
            }
        } catch (Exception e) {
            // 查找handler失败时，保守处理：不视为公开API
            log.debug("PublicApi检查时查找handler失败: path={}, error={}", request.getRequestURI(), e.getMessage());
        }
        return false;
    }
}
