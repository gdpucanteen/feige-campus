package com.feige.web.config;

import com.feige.web.security.JwtHandshakeInterceptor;
import com.feige.web.ws.ChatWebSocketHandler;
import com.feige.web.ws.RemindWebSocketHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.util.ArrayList;
import java.util.List;

/**
 * WebSocket配置 — 实时聊天 + 提醒推送
 * 端点:
 *   /ws/chat   — 私信聊天
 *   /ws/remind — 提醒推送(任务#12)
 *
 * BUG-P1-7修复: WebSocket CORS 不再使用通配符"*"，改为明确域名白名单。
 * 生产环境仅允许 https://*.feige-campus.com，开发环境追加 localhost。
 *
 * Bug #192修复: 配置WebSocket容器级别的空闲超时和缓冲区大小
 * - setMaxSessionIdleTimeout: 5分钟空闲超时
 * - setMaxTextMessageBufferSize: 8KB 最大文本消息缓冲区
 */
@Configuration
@EnableWebSocket
@ConditionalOnProperty(name = "websocket.enabled", havingValue = "true", matchIfMissing = true)
public class WebSocketConfig implements WebSocketConfigurer {

    private final ChatWebSocketHandler chatWebSocketHandler;
    private final RemindWebSocketHandler remindWebSocketHandler;
    private final JwtHandshakeInterceptor jwtHandshakeInterceptor;

    // R10-BUG-7修复: 改用 Environment.matchesProfiles("prod") —
    // 原 "prod".equals(spring.profiles.active) 在 prod,sharding 多 profile 生产部署下失效
    private final Environment environment;

    public WebSocketConfig(ChatWebSocketHandler chatWebSocketHandler,
                           RemindWebSocketHandler remindWebSocketHandler,
                           JwtHandshakeInterceptor jwtHandshakeInterceptor,
                           Environment environment) {
        this.chatWebSocketHandler = chatWebSocketHandler;
        this.remindWebSocketHandler = remindWebSocketHandler;
        this.jwtHandshakeInterceptor = jwtHandshakeInterceptor;
        this.environment = environment;
    }

    /**
     * BUG-P1-7修复: 根据环境动态生成允许的 Origin 模式列表
     * 生产环境: 仅允许官方域名
     * 开发环境: 追加 localhost / 127.0.0.1
     * R10-BUG-7修复: matchesProfiles 支持 prod,sharding 等多 profile 生产部署
     */
    private String[] getAllowedOriginPatterns() {
        List<String> origins = new ArrayList<>();
        origins.add("https://*.feige-campus.com");
        origins.add("https://feige-campus.com");

        if (!environment.matchesProfiles("prod")) {
            origins.add("http://localhost:*");
            origins.add("http://127.0.0.1:*");
        }

        return origins.toArray(new String[0]);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        String[] allowedOrigins = getAllowedOriginPatterns();

        // 聊天 WebSocket
        registry.addHandler(chatWebSocketHandler, "/ws/chat")
                .addInterceptors(jwtHandshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins);

        // 提醒推送 WebSocket (任务#12)
        registry.addHandler(remindWebSocketHandler, "/ws/remind")
                .addInterceptors(jwtHandshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins);
    }

    /**
     * Bug #192修复: 配置WebSocket容器参数
     * - 最大空闲超时: 5分钟（300000ms），超过后容器自动关闭连接
     * - 最大文本消息缓冲区: 8KB，防止单条消息过大撑爆内存
     * - 最大二进制消息缓冲区: 8KB
     */
    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        // Bug #192: 5分钟空闲超时
        container.setMaxSessionIdleTimeout(5L * 60 * 1000);
        // Bug #191: 消息大小限制 8KB
        container.setMaxTextMessageBufferSize(8 * 1024);
        container.setMaxBinaryMessageBufferSize(8 * 1024);
        // 连接超时: 10秒
        container.setAsyncSendTimeout(10L * 1000);
        return container;
    }
}
