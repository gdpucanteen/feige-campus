package com.feige.gateway.filter;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.util.Set;

/**
 * 全局鉴权过滤器 — 校验 JWT Token 并传递用户信息
 *
 * INFRA-016修复: 使用 UriComponents 规范化路径，防止 %2e%2e 等编码绕过路径遍历防护
 * INFRA-017修复: 白名单改用精确匹配，避免 startsWith 导致的过宽放行
 * INFRA-018修复: 网关层验证 JWT 签名和有效期，不再仅传递 Token 到下游
 *
 * BUG-P1-8修复: 白名单路径改为实际 Controller 路径，移除不存在的 /api/v1/ 前缀。
 *   实际 Controller 路径使用 /v1/ 前缀（如 /v1/auth/wx-login），非 /api/v1/。
 */
@Slf4j
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    // BUG-P1-8修复: 白名单路径改为实际 Controller 路径（/v1/ 前缀，非 /api/v1/）
    // INFRA-017修复: 白名单改用精确匹配的路径集合，避免 startsWith 过宽放行
    private static final Set<String> WHITE_LIST = Set.of(
        "/v1/auth/wx-login",       // 微信登录
        "/v1/auth/phone-login",    // 手机号登录
        "/v1/auth/sms/send",       // 发送短信验证码
        "/v1/auth/refresh",        // 刷新Token
        "/v1/auth/public-key",     // 获取RSA公钥
        "/v1/auth/admin/login",    // 管理员登录
        "/actuator/health",        // 健康检查
        "/v1/plate/list",          // 板块列表公开
        "/v1/ad/list"              // 广告公开列表
    );

    // INFRA-018修复: 网关层 JWT 验证
    private final Algorithm accessAlgorithm;

    public AuthGlobalFilter(
            @Value("${jwt.access-secret:dev-access-secret-do-not-use-in-production}") String accessSecret
    ) {
        this.accessAlgorithm = Algorithm.HMAC256(accessSecret);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String rawPath = request.getPath().value();

        // INFRA-016修复: 使用 UriComponentsBuilder 规范化路径
        // 处理 %2e%2e 编码的路径遍历攻击，如 /v1/auth/login%2f..%2f..%2fadmin%2fusers
        String normalizedPath;
        try {
            // 先对原始路径进行URI解码，再规范化，防止双重编码绕过
            String decoded = UriComponentsBuilder.fromPath(rawPath).build().toUri().getPath();
            if (decoded == null || decoded.isEmpty()) {
                decoded = rawPath;
            }
            // 使用 UriComponentsBuilder 重新构建，自动处理 .. 和 . 路径段
            normalizedPath = UriComponentsBuilder.fromPath(decoded).build().normalize().toUri().getPath();
            if (normalizedPath == null || normalizedPath.isEmpty()) {
                normalizedPath = rawPath;
            }
        } catch (Exception e) {
            // 路径解析异常，拒绝请求
            log.warn("路径解析异常，拒绝请求: path={}, error={}", rawPath, e.getMessage());
            exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
            return exchange.getResponse().setComplete();
        }

        // 安全检查: 规范化后路径不应包含 .. 或 .
        if (normalizedPath.contains("..") || normalizedPath.contains("/./")) {
            log.warn("检测到路径遍历攻击: rawPath={}, normalizedPath={}", rawPath, normalizedPath);
            exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
            return exchange.getResponse().setComplete();
        }

        // INFRA-017修复: 白名单使用精确匹配（equals）而非 startsWith
        if (WHITE_LIST.contains(normalizedPath)) {
            return chain.filter(exchange);
        }

        // 获取 Token
        String token = request.getHeaders().getFirst("Authorization");
        if (token == null || token.isEmpty()) {
            log.warn("未携带 Token: path={}", normalizedPath);
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }

        // 移除 Bearer 前缀
        if (token.startsWith("Bearer ")) {
            token = token.substring(7);
        }

        // INFRA-018修复: 网关层验证 JWT 签名和有效期
        // 不再仅传递 Token 到下游，在网关层即拦截无效 Token
        DecodedJWT jwt;
        try {
            jwt = JWT.require(accessAlgorithm).build().verify(token);
        } catch (Exception e) {
            log.warn("网关层JWT验证失败: path={}, error={}", normalizedPath, e.getMessage());
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }

        // 从JWT提取用户信息，传递到下游服务
        String userId = jwt.getClaim("userId").asString();
        String role = jwt.getClaim("role").asString();
        Long schoolId = jwt.getClaim("schoolId").asLong();

        ServerHttpRequest mutatedRequest = request.mutate()
            .header("X-Auth-Token", token)
            .header("X-User-Id", userId != null ? userId : "")
            .header("X-User-Role", role != null ? role : "")
            .header("X-School-Id", schoolId != null ? String.valueOf(schoolId) : "")
            .header("X-Gateway-Request", "true")
            .build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    @Override
    public int getOrder() {
        return -100; // 最高优先级
    }
}
