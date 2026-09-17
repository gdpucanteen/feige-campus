package com.feige.web.ws;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

/**
 * 审计P0-4③修复: feige:ws:push:* 的 Redis pub/sub 订阅者（此前全仓无任何订阅者，
 * feige-service 发布的私信/通知/支付结果实时事件全部静默丢失，只落库靠拉取）。
 * <p>
 * 发布方与载荷:
 * <ul>
 *   <li>ChatServiceImpl.publishRealtimePush — 私信新消息（平铺 message 协议，与
 *       ChatWebSocketHandler WS send 分支直投格式一致）</li>
 *   <li>NotificationConsumer — 9 类业务通知（type/title/content/bizId...）</li>
 *   <li>PaymentCallbackConsumer — 支付/退款结果</li>
 * </ul>
 * 中继策略: 私信/通知统一经 {@link ChatWebSocketHandler#pushRawMessage} 投递——在线直投聊天
 * 连接，离线落共享 Redis 离线缓冲，重连由 deliverOfflineMessages 自动补投。前端只对认识
 * 的 type 做处理（message/recall），通知类 type 暂被忽略、由消息中心轮询展示，不会产生副作用。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WebSocketPushRelayConfig {

    private static final String WS_PUSH_CHANNEL_PREFIX = "feige:ws:push:";

    private final ChatWebSocketHandler chatWebSocketHandler;

    @Bean
    public RedisMessageListenerContainer wsPushRelayContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener((message, pattern) -> {
                    try {
                        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
                        if (channel == null || !channel.startsWith(WS_PUSH_CHANNEL_PREFIX)) {
                            return;
                        }
                        String userId = channel.substring(WS_PUSH_CHANNEL_PREFIX.length());
                        if (!StringUtils.hasText(userId) || "broadcast".equals(userId)) {
                            // broadcast 事件需要遍历在线用户，由既有通道处理，此处不放大
                            return;
                        }
                        String body = new String(message.getBody(), StandardCharsets.UTF_8);
                        chatWebSocketHandler.pushRawMessage(userId, body);
                    } catch (Exception e) {
                        log.warn("ws:push 中继失败(不影响发布方): err={}", e.getMessage());
                    }
                },
                new PatternTopic(WS_PUSH_CHANNEL_PREFIX + "*"));
        return container;
    }
}
