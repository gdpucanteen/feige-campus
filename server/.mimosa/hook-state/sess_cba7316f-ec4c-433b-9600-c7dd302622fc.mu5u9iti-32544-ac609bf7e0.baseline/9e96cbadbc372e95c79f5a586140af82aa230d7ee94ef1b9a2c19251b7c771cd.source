package com.feige.service.mq;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * P1新增: 消息生产者 — 发送异步消息到 RabbitMQ
 *
 * 使用方式:
 *   messageProducer.sendNotification(NotificationMessage.builder()
 *       .type(NotificationMessage.NotificationType.LIKE)
     *       .toUserId("user123")
     *       .fromUserId("user456")
 *       .title("收到一个赞")
 *       .content("用户A赞了你的帖子")
 *       .bizId("content-001")
 *       .build());
 */
@Slf4j
@Component
public class MessageProducer {

    @Autowired
    private RabbitTemplate rabbitTemplate;

    /**
     * 发送通知消息
     */
    public void sendNotification(NotificationMessage message) {
        String routingKey = "feige.notification." + message.getType().name().toLowerCase();
        rabbitTemplate.convertAndSend(
                "feige.topic.exchange",
                routingKey,
                message
        );
        log.info("发送通知消息: type={}, toUserId={}, routingKey={}",
                message.getType(), message.getToUserId(), routingKey);
    }

    /**
     * 发送 ES 索引同步消息
     *
     * @param contentId 帖子ID
     * @param action    操作类型: INDEX / DELETE
     */
    public void sendEsIndexMessage(String contentId, String action) {
        String routingKey = "feige.es.index." + action.toLowerCase();
        rabbitTemplate.convertAndSend(
                "feige.topic.exchange",
                routingKey,
                new EsIndexMessage(contentId, action)
        );
        log.info("发送ES索引消息: contentId={}, action={}, routingKey={}",
                contentId, action, routingKey);
    }

    /**
     * 发送支付回调消息
     *
     * @param orderNum 订单号
     * @param event    事件类型: PAY_SUCCESS / REFUND_SUCCESS / TRANSFER_SUCCESS
     */
    public void sendPaymentCallbackMessage(String orderNum, String event) {
        String routingKey = "feige.payment.callback." + event.toLowerCase();
        rabbitTemplate.convertAndSend(
                "feige.topic.exchange",
                routingKey,
                new PaymentCallbackMessage(orderNum, event)
        );
        log.info("发送支付回调消息: orderNum={}, event={}, routingKey={}",
                orderNum, event, routingKey);
    }

    /**
     * P0-2: 发送 AI 内容审核消息
     *
     * @param task 内容审核任务
     */
    public void sendAiModerationMessage(com.feige.service.ai.ContentModerationTask task) {
        String routingKey = "feige.ai.moderation.content";
        rabbitTemplate.convertAndSend(
                "feige.topic.exchange",
                routingKey,
                task
        );
        log.info("发送AI审核消息: contentId={}, userId={}, contentType={}",
                task.getContentId(), task.getUserId(), task.getContentType());
    }

    /**
     * ES 索引消息模型
     */
    public record EsIndexMessage(String contentId, String action) {}

    /**
     * 支付回调消息模型
     */
    public record PaymentCallbackMessage(String orderNum, String event) {}
}
