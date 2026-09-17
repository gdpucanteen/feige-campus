package com.feige.web.security;

import com.feige.common.security.JwtUtils;
import com.auth0.jwt.interfaces.DecodedJWT;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.slf4j.MDC;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * JWT认证过滤器
 * 从请求头提取Token → 验证签名 → 检查黑名单 → 设置SecurityContext
 *
 * 安全修复: 集成JWT黑名单服务，吊销的Token将无法通过认证
 * 性能修复: 一次验签提取所有Claim，避免5次重复verify
 *
 * INFRA-033修复: SecurityContext清理移到finally块最后，确保清理顺序正确
 * INFRA-020支撑: 支持从Sec-WebSocket-Protocol头提取Token，使WebSocket的authenticated()生效
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtils jwtUtils;
    private final JwtBlacklistService jwtBlacklistService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String token = extractToken(request);

            if (StringUtils.hasText(token)) {
                // 性能修复: 仅验签一次，复用 DecodedJWT 提取所有Claim
                // COMMON-JWT-02修复: verify() 现在抛异常而非返回null，需要try-catch
                try {
                    DecodedJWT jwt = jwtUtils.verify(token);

                    if (jwt != null) {
                        String userId = jwt.getClaim("userId").asString();
                        String role = jwt.getClaim("role").asString();
                        Long schoolId = jwt.getClaim("schoolId").asLong();
                        long issuedAt = jwt.getIssuedAt().getTime();

                        if (userId != null) {
                            if (jwtBlacklistService.isTokenValid(token, userId, issuedAt)) {
                                var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + (role != null ? role.toUpperCase() : "USER")));
                                UsernamePasswordAuthenticationToken auth =
                                        new UsernamePasswordAuthenticationToken(userId, null, authorities);
                                SecurityContextHolder.getContext().setAuthentication(auth);

                                request.setAttribute("userId", userId);
                                MDC.put("userId", userId);
                                if (schoolId != null) {
                                    request.setAttribute("schoolId", schoolId);
                                    MDC.put("schoolId", String.valueOf(schoolId));
                                }
                            } else {
                                log.warn("JWT Token已被吊销: userId={}", userId);
                                SecurityContextHolder.clearContext();
                            }
                        }
                    }
                } catch (Exception e) {
                    // COMMON-JWT-02: verify失败抛异常，此处捕获并记录日志，不中断请求链
                    log.debug("JWT验证失败: {}", e.getMessage());
                }
            }

            filterChain.doFilter(request, response);
        } finally {
            // INFRA-033修复: SecurityContext清理移到finally块最后
            // 先清理MDC，再清理SecurityContext，确保SecurityContext在清理前对下游可用
            try {
                MDC.remove("userId");
                MDC.remove("schoolId");
            } finally {
                // clearContext必须在最后执行，确保异步任务完成后再清理
                // SEC-JWT-01修复: 仅在实际设置了 Authentication 时才清理，避免掩盖其他过滤器设置 Context 的场景
                if (SecurityContextHolder.getContext().getAuthentication() != null) {
                    SecurityContextHolder.clearContext();
                }
            }
        }
    }

    /**
     * 从请求中提取JWT Token
     * 
     * 支持的传递方式:
     *   1. Authorization头: Bearer xxx (标准方式)
     *   2. Sec-WebSocket-Protocol子协议头: Bearer xxx (INFRA-020支撑: WebSocket认证)
     */
    private String extractToken(HttpServletRequest request) {
        // 1. Authorization头
        String bearer = request.getHeader("Authorization");
        if (StringUtils.hasText(bearer) && bearer.startsWith("Bearer ")) {
            return bearer.substring(7);
        }

        // 2. Sec-WebSocket-Protocol子协议头（WebSocket连接认证）
        // INFRA-020支撑: /ws/**改为authenticated()后，需要从Sec-WebSocket-Protocol提取Token
        String secWebSocketProtocol = request.getHeader("Sec-WebSocket-Protocol");
        if (StringUtils.hasText(secWebSocketProtocol) && secWebSocketProtocol.startsWith("Bearer ")) {
            return secWebSocketProtocol.substring(7);
        }

        return null;
    }
}
