package com.feige.v2.web.ws;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WS 通道注册（契约 {@code GET /api/v2/ws/chat}）。
 *
 * <p>为什么用 WebSocketConfigurer 而不是 @GetMapping：原生 WebSocket 升级必须交给
 * {@code WebSocketHandlerMapping} 应答；同一路径再挂一条 @GetMapping 会以更高的
 * HandlerMapping 优先级把升级请求抢下来，升级从此握手失败。因此契约门禁（B2 段）把
 * {@code addHandler} 注册视作该路径的后端存在性证据，见 {@code check-contract-sync.mjs}。
 *
 * <p>{@code allowedOrigins("*")} 的依据：跨站 WS 的实际准入控制是子协议里的访问令牌
 * （见 {@link ChatHandshakeInterceptor}）——攻击者页面拿不到令牌，握手会被 401；
 * 而小程序端没有浏览器同源概念，收紧 origin 只会误伤。
 */
@Configuration
@EnableWebSocket
public class V2WebSocketConfiguration implements WebSocketConfigurer {

    private final ChatWebSocketHandler chatHandler;
    private final ChatHandshakeInterceptor handshakeInterceptor;

    public V2WebSocketConfiguration(ChatWebSocketHandler chatHandler,
                                    ChatHandshakeInterceptor handshakeInterceptor) {
        this.chatHandler = chatHandler;
        this.handshakeInterceptor = handshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(chatHandler, "/api/v2/ws/chat")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOrigins("*");
    }
}
