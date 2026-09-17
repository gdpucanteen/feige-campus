package com.feige.web.security;

import com.feige.common.security.JwtUtils;
import com.auth0.jwt.interfaces.DecodedJWT;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * WebSocket STOMP 握手拦截器 — 安全修复
 * 
 * 在STOMP握手阶段验证JWT，防止未授权连接监听他人消息。
 * 
 * INFRA-006修复: 禁止通过URL查询参数传递Token，防止Token被日志/Referer/浏览器历史记录泄露。
 * 客户端可通过以下方式传递Token:
 *   1. Authorization请求头: Bearer xxx (推荐)
 *   2. Sec-WebSocket-Protocol子协议头: Bearer xxx (SockJS兼容)
 *   3. STOMP CONNECT帧的 native header (由ChannelInterceptor处理，需与C协调)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtHandshakeInterceptor implements HandshakeInterceptor {

    private final JwtUtils jwtUtils;
    // S6修复: 注入JwtBlacklistService，握手阶段检查Token黑名单
    private final JwtBlacklistService jwtBlacklistService;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (request instanceof ServletServerHttpRequest servletRequest) {
            HttpServletRequest httpRequest = servletRequest.getServletRequest();
            String token = extractToken(httpRequest);

            if (token != null) {
                // S6修复: 使用 verify() 一次解析，避免多次验签
                // COMMON-JWT-02修复: verify() 现在抛异常而非返回null，需要try-catch
                try {
                    DecodedJWT jwt = jwtUtils.verify(token);
                    if (jwt != null) {
                        String userId = jwt.getClaim("userId").asString();
                        String role = jwt.getClaim("role").asString();
                        
                        if (userId != null) {
                            // S6修复: 检查Token黑名单（之前只验签名不查黑名单，被封禁用户仍可连接WebSocket）
                            long issuedAt = jwt.getIssuedAt() != null ? jwt.getIssuedAt().getTime() : 0;
                            if (!jwtBlacklistService.isTokenValid(token, userId, issuedAt)) {
                                log.warn("WebSocket握手拒绝(Token在黑名单中): userId={}", userId);
                                response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
                                return false;
                            }
                            
                            // 将用户信息存入WebSocket Session属性，后续消息处理可使用
                            attributes.put("userId", userId);
                            attributes.put("role", role);
                            log.info("WebSocket握手认证成功: userId={}", userId);
                            return true;
                        }
                    }
                } catch (Exception e) {
                    // COMMON-JWT-02: verify失败抛异常，此处捕获并拒绝握手
                    log.warn("WebSocket握手JWT验证失败: {}", e.getMessage());
                }
            }

            log.warn("WebSocket握手认证失败: uri={}", request.getURI());
            response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
            return false;
        }

        // 非Servlet请求（如直接TCP），拒绝
        response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 握手后无需处理
    }

    /**
     * 从请求中提取JWT
     * 
     * INFRA-006修复: 移除URL查询参数提取方式，防止Token通过URL泄露
     * (URL会被记录在nginx访问日志、浏览器历史、Referer头中)
     * 
     * 支持的传递方式:
     *   1. Authorization头 (推荐)
     *   2. Sec-WebSocket-Protocol子协议头 (SockJS不支持自定义请求头时的替代方案)
     */
    private String extractToken(HttpServletRequest request) {
        // 1. Authorization头 (推荐方式)
        String bearer = request.getHeader("Authorization");
        if (bearer != null && bearer.startsWith("Bearer ")) {
            return bearer.substring(7);
        }

        // 2. 子协议头（SockJS不支持自定义头时的替代方案，Token不会出现在URL中）
        String secWebSocketProtocol = request.getHeader("Sec-WebSocket-Protocol");
        if (secWebSocketProtocol != null && secWebSocketProtocol.startsWith("Bearer ")) {
            return secWebSocketProtocol.substring(7);
        }

        // INFRA-006: 不再从URL查询参数提取Token
        // String tokenParam = request.getParameter("token");
        // if (tokenParam != null && !tokenParam.isEmpty()) {
        //     return tokenParam;
        // }

        return null;
    }
}
