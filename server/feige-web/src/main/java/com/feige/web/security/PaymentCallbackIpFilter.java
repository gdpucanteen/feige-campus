package com.feige.web.security;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * BUG-P2-49修复: 支付回调端点 IP 白名单过滤器
 * 防止攻击者构造大量伪造请求冲击支付回调验签逻辑
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class PaymentCallbackIpFilter implements Filter {

    @Value("${payment.callback.allowed-ips:}")
    private String allowedIpsStr;

    private volatile Set<String> allowedIpsCache;

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        String requestUri = httpRequest.getRequestURI();

        if (!isPaymentCallbackEndpoint(requestUri)) {
            chain.doFilter(request, response);
            return;
        }

        Set<String> allowedIps = getAllowedIps();
        if (allowedIps.isEmpty()) {
            log.debug("支付回调 IP 白名单未配置，跳过校验: uri={}, ip={}", requestUri, getClientIp(httpRequest));
            chain.doFilter(request, response);
            return;
        }

        String clientIp = getClientIp(httpRequest);
        if (!isIpAllowed(clientIp, allowedIps)) {
            log.warn("支付回调 IP 白名单校验失败: uri={}, ip={}, allowed={}", requestUri, clientIp, allowedIps);
            httpResponse.setStatus(HttpServletResponse.SC_FORBIDDEN);
            httpResponse.setContentType("application/json;charset=UTF-8");
            httpResponse.getWriter().write("{\"code\":403,\"message\":\"IP not allowed\"}");
            return;
        }

        log.debug("支付回调 IP 白名单校验通过: uri={}, ip={}", requestUri, clientIp);
        chain.doFilter(request, response);
    }

    private boolean isPaymentCallbackEndpoint(String uri) {
        return uri != null && (
            uri.equals("/v1/payment/paySuccess") ||
            uri.equals("/v1/payment/refundSuccess") ||
            uri.equals("/v1/payment/transferSuccess")
        );
    }

    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(ip)) {
            int index = ip.indexOf(',');
            if (index > 0) {
                ip = ip.substring(0, index).trim();
            }
            return ip;
        }
        ip = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(ip)) {
            return ip;
        }
        return request.getRemoteAddr();
    }

    private Set<String> getAllowedIps() {
        if (allowedIpsCache != null) {
            return allowedIpsCache;
        }
        if (!StringUtils.hasText(allowedIpsStr)) {
            return Set.of();
        }
        Set<String> ips = Stream.of(allowedIpsStr.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .collect(Collectors.toSet());
        allowedIpsCache = ips;
        return ips;
    }

    private boolean isIpAllowed(String clientIp, Set<String> allowedIps) {
        if (clientIp == null || allowedIps.isEmpty()) {
            return false;
        }
        if (allowedIps.contains(clientIp)) {
            return true;
        }
        log.debug("IP 不在白名单中 (仅支持精确匹配): ip={}", clientIp);
        return false;
    }

    @Override
    public void init(FilterConfig filterConfig) {
        getAllowedIps();
        if (!allowedIpsCache.isEmpty()) {
            log.info("支付回调 IP 白名单已配置: {}", allowedIpsCache);
        } else {
            log.warn("支付回调 IP 白名单未配置，将允许所有 IP (请在 application.yml 中配置 payment.callback.allowed-ips)");
        }
    }

    @Override
    public void destroy() {
        allowedIpsCache = null;
    }
}