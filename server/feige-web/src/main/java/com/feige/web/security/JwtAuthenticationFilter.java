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
            }

            filterChain.doFilter(request, response);
        } finally {
            // 修复Bug#15: 清理MDC防止线程池中数据泄漏到下一个请求
            MDC.remove("userId");
            MDC.remove("schoolId");
            SecurityContextHolder.clearContext();
        }
    }

    private String extractToken(HttpServletRequest request) {
        String bearer = request.getHeader("Authorization");
        if (StringUtils.hasText(bearer) && bearer.startsWith("Bearer ")) {
            return bearer.substring(7);
        }
        return null;
    }
}
