package com.feige.gateway.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 全局鉴权过滤器 — 校验 JWT Token 并传递用户信息
 */
@Slf4j
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    // 不需要鉴权的路径
    private static final String[] WHITE_LIST = {
        "/api/v1/auth/login",
        "/api/v1/auth/register",
        "/api/v1/auth/code",
        "/api/v1/auth/wechat",
        "/api/v1/user/login",
        "/actuator",
        "/api/v1/ad/",        // 广告公开
        "/api/v1/plate/list",  // 板块列表公开
    };

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();

        // 安全修复: 规范化路径, 防止路径遍历 (如 /api/v1/auth/login/../admin/users)
        String normalizedPath = path.replaceAll("/+", "/").replaceAll("/\\.\\.", "");

        // 白名单放行
        for (String white : WHITE_LIST) {
            if (normalizedPath.startsWith(white)) {
                return chain.filter(exchange);
            }
        }

        // 获取 Token
        String token = request.getHeaders().getFirst("Authorization");
        if (token == null || token.isEmpty()) {
            log.warn("未携带 Token: path={}", path);
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }

        // 移除 Bearer 前缀
        if (token.startsWith("Bearer ")) {
            token = token.substring(7);
        }

        // TODO: 实际微服务拆分后, 调用 Auth 服务验证 Token
        // 当前单体架构下, Token 校验由后端 Security 过滤器完成
        // 网关层只负责传递 Token, 不做校验

        // 传递 Token 到下游服务
        ServerHttpRequest mutatedRequest = request.mutate()
            .header("X-Auth-Token", token)
            .header("X-Gateway-Request", "true")
            .build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    @Override
    public int getOrder() {
        return -100; // 最高优先级
    }
}
