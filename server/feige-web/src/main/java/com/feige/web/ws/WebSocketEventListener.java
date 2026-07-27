package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.event.ContentPublishedEvent;
import com.feige.common.event.ErrandOrderCreatedEvent;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.event.UserRegisteredEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * P2-13: 领域事件 → WebSocket 推送监听器
 * <p>
 * 监听跨限界上下文的领域事件，将通知通过 WebSocket 推送给相关用户
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSocketEventListener {

    private final WebSocketSessionRegistry sessionRegistry;
    private final ObjectMapper objectMapper;

    /**
     * 监听支付完成事件 → 通知用户支付结果
     */
    @Async
    @EventListener
    public void handlePaymentCompleted(PaymentCompletedEvent event) {
        log.info("WebSocket推送支付完成通知: userId={}, orderNum={}", event.getUserId(), event.getOrderNum());

        WebSocketMessage msg = WebSocketMessage.system(
                "支付成功",
                java.util.Map.of(
                        "orderNum", event.getOrderNum(),
                        "amount", event.getAmount(),
                        "orderType", event.getOrderType()
                )
        );
        pushToUser(event.getUserId(), msg);
    }

    /**
     * 监听内容发布事件 → 通知关注者
     * TODO: 需要注入 FocusService 查询关注者列表
     */
    @Async
    @EventListener
    public void handleContentPublished(ContentPublishedEvent event) {
        log.debug("WebSocket推送内容发布通知: userId={}, contentId={}", event.getUserId(), event.getContentId());
        // 关注者通知由 Social 上下文的 NotificationConsumer 处理
        // 此处仅作为 WebSocket 推送的扩展点
    }

    /**
     * 监听跑腿订单创建事件 → 通知附近骑手
     */
    @Async
    @EventListener
    public void handleErrandOrderCreated(ErrandOrderCreatedEvent event) {
        log.info("WebSocket推送跑腿订单创建通知: orderId={}, schoolId={}", event.getOrderId(), event.getSchoolId());
        // 骑手通知由 Errand 上下文处理
        // 此处作为 WebSocket 推送的扩展点
    }

    /**
     * 监听用户注册事件 → 发送欢迎消息
     */
    @Async
    @EventListener
    public void handleUserRegistered(UserRegisteredEvent event) {
        log.info("WebSocket推送用户注册欢迎通知: userId={}", event.getUserId());

        WebSocketMessage msg = WebSocketMessage.system(
                "欢迎加入肥哥校园",
                java.util.Map.of("message", "欢迎使用肥哥校园！快去完善个人资料吧~")
        );
        pushToUser(event.getUserId(), msg);
    }

    /**
     * 向用户推送消息 — 在线直接推送，离线缓冲到 Redis
     */
    private void pushToUser(String userId, WebSocketMessage message) {
        try {
            String json = objectMapper.writeValueAsString(message);

            org.springframework.web.socket.WebSocketSession session = sessionRegistry.getLocalSession(userId);
            if (session != null && session.isOpen()) {
                session.sendMessage(new org.springframework.web.socket.TextMessage(json));
                log.debug("WebSocket消息推送成功: userId={}, type={}", userId, message.getType());
            } else {
                // 用户离线，缓冲消息
                sessionRegistry.bufferOfflineMessage(userId, json);
                log.debug("WebSocket消息离线缓冲: userId={}, type={}", userId, message.getType());
            }
        } catch (Exception e) {
            log.error("WebSocket消息推送失败: userId={}, err={}", userId, e.getMessage());
        }
    }
}
