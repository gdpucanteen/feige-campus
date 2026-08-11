package com.feige.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * API 请求日志过滤器
 *
 * BUG-P3-21修复: 新增请求日志中间件，记录每个 HTTP 请求的方法/URL/耗时/状态码。
 *
 * 安全原则:
 *   - 不记录请求体（防止密码、Token 等敏感信息泄露到日志）
 *   - 不记录响应体（防止返回的敏感数据泄露）
 *   - 仅记录元数据: 方法、URI、状态码、耗时、客户端IP
 *   - 静态资源请求（如 .js/.css/.png）不记录，减少日志噪音
 *   - 健康检查请求（/actuator/health）降级为 DEBUG 级别
 *
 * 日志格式: [方法] [URI] [状态码] [耗时ms] [客户端IP]
 * 示例:     POST /v1/auth/wx-login 200 125ms 192.168.1.100
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1) // 紧随 MdcRequestFilter 之后
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final String ATTRIBUTE_START_TIME = "requestStartTime";

    /** 静态资源后缀 — 跳过日志记录 */
    private static final java.util.Set<String> STATIC_RESOURCE_SUFFIXES = java.util.Set.of(
            ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".ico", ".svg",
            ".woff", ".woff2", ".ttf", ".eot", ".map", ".webp"
    );

    /** 健康检查路径 — 降级为 DEBUG */
    private static final String HEALTH_CHECK_PATH = "/actuator/health";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String requestURI = request.getRequestURI();

        // 跳过静态资源
        if (isStaticResource(requestURI)) {
            filterChain.doFilter(request, response);
            return;
        }

        // 记录开始时间
        long startTime = System.currentTimeMillis();
        request.setAttribute(ATTRIBUTE_START_TIME, startTime);

        try {
            filterChain.doFilter(request, response);
        } finally {
            long duration = System.currentTimeMillis() - startTime;
            int status = response.getStatus();
            String method = request.getMethod();
            String clientIp = getClientIp(request);

            // 构建日志消息
            String logMessage = String.format("%s %s %d %dms %s",
                    method, requestURI, status, duration, clientIp);

            // 健康检查降级为 DEBUG
            if (HEALTH_CHECK_PATH.equals(requestURI)) {
                log.debug(logMessage);
                return;
            }

            // 根据状态码选择日志级别
            if (status >= 500) {
                log.error(logMessage);
            } else if (status >= 400) {
                log.warn(logMessage);
            } else {
                // 慢请求（>3秒）用 WARN 级别
                if (duration > 3000) {
                    log.warn("慢请求: {}", logMessage);
                } else {
                    log.info(logMessage);
                }
            }
        }
    }

    /**
     * 判断是否为静态资源请求
     */
    private boolean isStaticResource(String uri) {
        if (uri == null) return false;
        String lowerUri = uri.toLowerCase();
        return STATIC_RESOURCE_SUFFIXES.stream().anyMatch(lowerUri::endsWith);
    }

    /**
     * 获取客户端IP
     */
    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            if (ip.contains(",")) {
                ip = ip.split(",")[0].trim();
            }
            return ip;
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip.trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
