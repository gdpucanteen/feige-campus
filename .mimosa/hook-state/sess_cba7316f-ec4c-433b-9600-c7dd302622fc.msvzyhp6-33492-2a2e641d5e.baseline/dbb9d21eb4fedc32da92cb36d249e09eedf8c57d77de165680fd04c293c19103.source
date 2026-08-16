package com.feige.web.config;

import com.feige.web.security.JwtHandshakeInterceptor;
import com.feige.web.ws.ChatWebSocketHandler;
import com.feige.web.ws.RemindWebSocketHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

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
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final ChatWebSocketHandler chatWebSocketHandler;
    private final RemindWebSocketHandler remindWebSocketHandler;
    private final JwtHandshakeInterceptor jwtHandshakeInterceptor;

    @Value("${spring.profiles.active:dev}")
    private String activeProfile;

    public WebSocketConfig(ChatWebSocketHandler chatWebSocketHandler,
                           RemindWebSocketHandler remindWebSocketHandler,
                           JwtHandshakeInterceptor jwtHandshakeInterceptor) {
        this.chatWebSocketHandler = chatWebSocketHandler;
        this.remindWebSocketHandler = remindWebSocketHandler;
        this.jwtHandshakeInterceptor = jwtHandshakeInterceptor;
    }

    /**
     * BUG-P1-7修复: 根据环境动态生成允许的 Origin 模式列表
     * 生产环境: 仅允许官方域名
     * 开发环境: 追加 localhost / 127.0.0.1
     */
    private String[] getAllowedOriginPatterns() {
        List<String> origins = new ArrayList<>();
        origins.add("https://*.feige-campus.com");
        origins.add("https://feige-campus.com");

        boolean isProd = "prod".equals(activeProfile);
        if (!isProd) {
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
}
