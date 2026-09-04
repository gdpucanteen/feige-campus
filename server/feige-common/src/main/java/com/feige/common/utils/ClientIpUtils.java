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
     * 解析顺序:
     * 1. 若 remoteAddr 来自可信代理 → 读取 X-Forwarded-For (取第一个) → X-Real-IP
     * 2. 否则直接使用 TCP 连接 IP (remoteAddr)
     *
     * @param request HTTP 请求
     * @return 客户端真实 IP，无法确定时返回 "unknown"
     */
    public static String getClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";

        String remoteAddr = request.getRemoteAddr();

        if (isTrustedProxy(remoteAddr)) {
            String ip = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
                if (ip.contains(",")) {
                    ip = ip.split(",")[0].trim();
                }
                return ip;
            }
            ip = request.getHeader("X-Real-IP");
            if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
                return ip.trim();
            }
        }

        return remoteAddr != null ? remoteAddr : "unknown";
    }
}
