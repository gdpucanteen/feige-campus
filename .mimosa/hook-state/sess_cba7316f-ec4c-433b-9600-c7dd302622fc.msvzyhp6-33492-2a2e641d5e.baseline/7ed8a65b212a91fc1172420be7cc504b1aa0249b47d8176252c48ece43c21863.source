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
 * 为每个请求注入 requestId / traceId（日志关联 ID），便于全链路追踪。
 * logback-spring.xml 的 pattern 中使用 [%X{requestId:-}] / [%X{traceId:-}] 读取此值。
 *
 * BUG-P3-4修复: 新增 traceId 链路追踪支持:
 *   - 优先从上游 X-Trace-Id 请求头获取（支持分布式链路追踪）
 *   - 若无则生成新的 traceId
 *   - 写入 MDC + 响应头 X-Trace-Id，方便前端/调用方排查
 *
 * 执行顺序：最高优先级，确保在所有业务日志之前注入 MDC
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcRequestFilter extends OncePerRequestFilter {

    private static final String MDC_REQUEST_ID = "requestId";
    private static final String MDC_TRACE_ID = "traceId";
    private static final String MDC_USER_ID = "userId";
    private static final String HEADER_REQUEST_ID = "X-Request-Id";
    private static final String HEADER_TRACE_ID = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            // 1. requestId: 优先从请求头获取（支持上游链路追踪），否则生成
            String requestId = request.getHeader(HEADER_REQUEST_ID);
            if (!StringUtils.hasText(requestId)) {
                requestId = IdUtils.generateId().substring(0, 16);
            }
            MDC.put(MDC_REQUEST_ID, requestId);
            response.setHeader(HEADER_REQUEST_ID, requestId);

            // 2. BUG-P3-4: traceId: 优先从上游 X-Trace-Id 获取（分布式链路追踪），
            //    否则与 requestId 共用（单体架构下两者一致，简化排查）
            String traceId = request.getHeader(HEADER_TRACE_ID);
            if (!StringUtils.hasText(traceId)) {
                traceId = requestId;
            }
            MDC.put(MDC_TRACE_ID, traceId);
            response.setHeader(HEADER_TRACE_ID, traceId);

            // userId 由 JwtAuthenticationFilter 在认证成功后注入 MDC
            filterChain.doFilter(request, response);
        } finally {
            // 必须清理，防止线程池复用导致 MDC 泄漏
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_USER_ID);
        }
    }
}
