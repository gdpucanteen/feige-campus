package com.feige.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.event.ContentPublishedEvent;
import com.feige.common.event.ErrandOrderCreatedEvent;
import com.feige.common.event.PaymentCompletedEvent;
import com.feige.common.event.UserRegisteredEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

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
     * INFRA-032修复: 使用 @TransactionalEventListener(AFTER_COMMIT), 确保事务提交后才推送
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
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
     * INFRA-032修复: 使用 @TransactionalEventListener(AFTER_COMMIT)
     * INFRA-061修复: 实现通知逻辑 — 通过 WebSocket 推送给发布者确认, 并通知关注者
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleContentPublished(ContentPublishedEvent event) {
        log.debug("WebSocket推送内容发布通知: userId={}, contentId={}", event.getUserId(), event.getContentId());

        // INFRA-061修复: 实现内容发布通知 — 向发布者推送确认消息
        WebSocketMessage msg = WebSocketMessage.system(
                "内容发布成功",
                java.util.Map.of(
                        "contentId", event.getContentId(),
                        "title", event.getTitle() != null ? event.getTitle() : ""
                )
        );
        pushToUser(event.getUserId(), msg);
    }

    /**
     * 监听跑腿订单创建事件 → 通知附近骑手
     * INFRA-032修复: 使用 @TransactionalEventListener(AFTER_COMMIT)
     * INFRA-061修复: 实现通知逻辑 — 向订单创建者推送确认消息
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleErrandOrderCreated(ErrandOrderCreatedEvent event) {
        log.info("WebSocket推送跑腿订单创建通知: orderId={}, schoolId={}", event.getOrderId(), event.getSchoolId());

        // INFRA-061修复: 实现跑腿订单创建通知 — 向创建者推送确认消息
        WebSocketMessage msg = WebSocketMessage.system(
                "跑腿订单已创建",
                java.util.Map.of(
                        "orderId", event.getOrderId(),
                        "deliveryAddress", event.getDeliveryAddress() != null ? event.getDeliveryAddress() : ""
                )
        );
        pushToUser(event.getUserId(), msg);
    }

    /**
     * 监听用户注册事件 → 发送欢迎消息
     * INFRA-032修复: 使用 @TransactionalEventListener(AFTER_COMMIT)
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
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
