package com.feige.web.security;

import com.feige.common.utils.ClientIpUtils;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * BUG-P2-49修复: 支付回调端点 IP 白名单过滤器
 * 防止攻击者构造大量伪造请求冲击支付回调验签逻辑
 * <p>
 * 安全修复:
 * - 使用 ClientIpUtils 统一处理可信代理 IP 判断，防止伪造 X-Forwarded-For 绕过
 * - 生产环境未配置白名单时阻断启动（与 ProductionSecurityValidator 策略一致）
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class PaymentCallbackIpFilter implements Filter {

    @Value("${payment.callback.allowed-ips:}")
    private String allowedIpsStr;

    private final Environment environment;

    private volatile Set<String> allowedIpsCache;

    public PaymentCallbackIpFilter(Environment environment) {
        this.environment = environment;
    }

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
            // 非生产环境: 允许跳过（开发/测试环境无 Nginx 代理）
            log.debug("支付回调 IP 白名单未配置，跳过校验: uri={}, ip={}", requestUri, ClientIpUtils.getClientIp(httpRequest));
            chain.doFilter(request, response);
            return;
        }

        String clientIp = ClientIpUtils.getClientIp(httpRequest);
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
            uri.equals("/v1/payment/transferSuccess") ||
            // V4-R3-T2修复: 微信虚拟支付回调（PaymentController.virtualPaySuccessNotify，微信侧调用
            // + PayCallbackHelper SDK 验签）此前仅验签无 IP 白名单，现与普通支付回调同等纳管。
            // 白名单按微信支付回调网段配置，虚拟支付回调与普通回调同源微信支付通知通道。
            uri.equals("/v1/payment/virtual/callback")
        );
    }

    private Set<String> getAllowedIps() {
        if (allowedIpsCache != null) {
            return allowedIpsCache;
        }
        if (!StringUtils.hasText(allowedIpsStr)) {
            allowedIpsCache = Set.of();
            return allowedIpsCache;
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
            // 生产环境未配置白名单 → 阻断启动
            boolean isProd = environment != null
                    && java.util.Arrays.asList(environment.getActiveProfiles()).contains("prod");
            if (isProd) {
                throw new IllegalStateException(
                        "生产环境必须配置 payment.callback.allowed-ips，不能为空。"
                        + "请在 application-prod.yml 或环境变量中设置微信支付回调 IP 白名单。");
            }
            log.warn("支付回调 IP 白名单未配置，将允许所有 IP (请在 application.yml 中配置 payment.callback.allowed-ips)");
        }
    }

    @Override
    public void destroy() {
        allowedIpsCache = null;
    }
}
