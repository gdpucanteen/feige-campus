package com.feige.common.utils;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 客户端真实 IP 解析工具 — 统一可信代理判断逻辑
 * <p>
 * H6修复: 仅当请求直接来自已知 Nginx 代理（内网 IP）时，
 * 才信任 X-Forwarded-For / X-Real-IP 头，防止攻击者伪造。
 * <p>
 * 以下组件共用此逻辑:
 *   - RateLimitAspect (限流)
 *   - PaymentCallbackIpFilter (支付回调 IP 白名单)
 *   - RequestLoggingFilter (请求日志)
 * <p>
 * P3-7修复 (COMMON-IP-01): 可信代理前缀列表从硬编码改为 @Value 配置注入。
 * 默认值覆盖 Docker/K8s 常见内网网段，可通过 application.yml 的
 * security.trusted-proxy-prefixes 属性自定义。
 */
public final class ClientIpUtils {

    /**
     * 可信代理 IP 前缀集合
     * P3-7修复: 从 application.yml 读取，默认覆盖 Docker/K8s 内网网段
     */
    private static volatile Set<String> trustedProxyPrefixes = defaultTrustedPrefixes();

    private static Set<String> defaultTrustedPrefixes() {
        return Set.of(
                "172.16.", "172.17.", "172.18.", "172.19.", "172.20.", "172.21.",
                "172.22.", "172.23.", "172.24.", "172.25.", "172.26.", "172.27.",
                "172.28.", "172.29.", "172.30.", "172.31.",
                "10.", "192.168.", "127.",
                "::1", "0:0:0:0:0:0:0:1"
        );
    }

    private ClientIpUtils() {}

    /**
     * P3-7修复: 从配置注入可信代理前缀列表
     * 由 Spring 配置类在启动时调用
     * @param prefixes 逗号分隔的前缀列表，如 "172.16.,10.,192.168.,127."
     */
    public static void setTrustedProxyPrefixes(String prefixes) {
        if (StringUtils.hasText(prefixes)) {
            trustedProxyPrefixes = Arrays.stream(prefixes.split(","))
                    .map(String::trim)
                    .filter(StringUtils::hasText)
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    /**
     * 判断 remoteAddr 是否来自可信代理
     */
    public static boolean isTrustedProxy(String remoteAddr) {
        if (remoteAddr == null) return false;
        return trustedProxyPrefixes.stream().anyMatch(remoteAddr::startsWith);
    }

    /**
     * 获取客户端真实 IP（支持代理转发）
     * <p>
     * BUG-2修复: nginx 使用 {@code proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for}
     * （追加式），客户端可自带伪造 XFF 头，到达后端的头为 {@code <伪造值>, <真实IP>}，
     * 取第一个（最左）值即被攻击者完全控制（可绕过支付回调 IP 白名单与按 IP 限流）。
     * 现改为：
     * 1. 优先读 X-Real-IP — nginx 用 {@code proxy_set_header X-Real-IP $remote_addr;} 覆盖设置，
     *    客户端无法伪造；
     * 2. 若读 X-Forwarded-For，则从右往左跳过可信代理/私有网段 IP，取第一个非可信 IP
     *    （最右侧紧邻可信代理的值由代理追加，客户端伪造值位于左侧会被跳过）。
     * <p>
     * 解析顺序:
     * 1. 若 remoteAddr 来自可信代理 → X-Real-IP（覆盖式，不可伪造）→ X-Forwarded-For（最右非可信段）
     * 2. 否则直接使用 TCP 连接 IP (remoteAddr)
     *
     * @param request HTTP 请求
     * @return 客户端真实 IP，无法确定时返回 "unknown"
     */
    public static String getClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";

        String remoteAddr = request.getRemoteAddr();

        if (isTrustedProxy(remoteAddr)) {
            // X-Real-IP 由可信 Nginx 覆盖设置（$remote_addr），客户端无法伪造
            String ip = request.getHeader("X-Real-IP");
            if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
                return ip.trim();
            }
            ip = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
                // 从右向左跳过可信代理，取第一个非可信（公网）IP — 最左侧可能是客户端伪造的值
                String[] parts = ip.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = parts[i].trim();
                    if (StringUtils.hasText(candidate) && !isTrustedProxy(candidate)) {
                        return candidate;
                    }
                }
            }
        }

        return remoteAddr != null ? remoteAddr : "unknown";
    }
}
