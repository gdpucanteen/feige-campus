package com.feige.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import com.feige.common.utils.IdUtils;
import java.io.IOException;

/**
 * MDC 请求上下文过滤器
 * 为每个请求注入 requestId（日志关联 ID），便于全链路追踪。
 * logback-spring.xml 的 pattern 中使用 [%X{requestId:-}] 读取此值。
 *
 * 执行顺序：最高优先级，确保在所有业务日志之前注入 MDC
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcRequestFilter extends OncePerRequestFilter {

    private static final String MDC_REQUEST_ID = "requestId";
    private static final String MDC_USER_ID = "userId";
    private static final String HEADER_REQUEST_ID = "X-Request-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            // 优先从请求头获取（支持上游链路追踪），否则生成 UUID
            String requestId = request.getHeader(HEADER_REQUEST_ID);
            if (!StringUtils.hasText(requestId)) {
                requestId = IdUtils.generateId().substring(0, 16);
            }
            MDC.put(MDC_REQUEST_ID, requestId);
            // 回写响应头，方便前端/调用方排查
            response.setHeader(HEADER_REQUEST_ID, requestId);

            // userId 由 JwtAuthenticationFilter 在认证成功后注入 MDC
            filterChain.doFilter(request, response);
        } finally {
            // 必须清理，防止线程池复用导致 MDC 泄漏
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_USER_ID);
        }
    }
}
