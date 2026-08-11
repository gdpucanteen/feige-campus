package com.feige.gateway.config;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/**
 * Gateway 限流配置
 */
@Configuration
public class RateLimiterConfig {

    /**
     * 按客户端 IP 限流
     * INFRA-019修复: 不再信任 X-Forwarded-For 头，直接从 remoteAddress 获取真实 IP
     * 防止攻击者伪造 X-Forwarded-For 头绕过限流
     * 网关层已有Nginx代理设置真实客户端IP，此处直接使用TCP连接的远端地址
     */
    @Bean
    public KeyResolver ipKeyResolver() {
        return exchange -> {
            String ip = exchange.getRequest().getRemoteAddress() != null
                ? exchange.getRequest().getRemoteAddress().getAddress().getHostAddress()
                : "unknown";
            return Mono.just(ip);
        };
    }

    /**
     * 按用户 ID 限流 (需要 Auth 过滤器先解析 Token)
     */
    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> {
            String userId = exchange.getRequest().getHeaders().getFirst("X-User-Id");
            return Mono.just(userId != null ? userId : "anonymous");
        };
    }

    /**
     * 按 API 路径限流
     */
    @Bean
    public KeyResolver apiKeyResolver() {
        return exchange -> Mono.just(exchange.getRequest().getPath().value());
    }
}
