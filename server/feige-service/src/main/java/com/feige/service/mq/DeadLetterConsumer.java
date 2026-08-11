package com.feige.service.mq;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import com.rabbitmq.client.Channel;

/**
 * MQ-1修复: 死信队列消费者
 * <p>
 * 监听死信队列 feige.dlx.queue，处理消费失败的消息。
 * <p>
 * 死信队列中的消息来源:
 * 1. 消费失败（异常/nack）后进入死信队列
 * 2. 消息TTL过期后进入死信队列
 * 3. 队列长度超限后进入死信队列
 * <p>
 * 处理策略:
 * - 记录详细日志（消息体、路由键、头信息、原始队列）
 * - 记录告警日志（ERROR级别，便于日志监控系统集成 Sentry/ELK）
 * - 手动ACK确认，避免消息反复进入死信队列
 * <p>
 * 注意: 死信队列消费者不做业务重试，仅记录日志和告警。
 * 如需重试，应由运维人员或定时任务手动处理。
 */
@Slf4j
@Component
public class DeadLetterConsumer {

    /**
     * 死信队列名称（与 RabbitMQConfig.DLX_QUEUE 保持一致）
     */
    private static final String DLX_QUEUE = "feige.dlx.queue";

    /**
     * 监听死信队列
     * <p>
     * 使用手动ACK模式，消费后确认消息，避免死信消息反复投递。
     *
     * @param message 死信消息
     * @param channel RabbitMQ Channel
     * @param tag     消息delivery tag
     */
    @RabbitListener(queues = DLX_QUEUE)
    public void handleDeadLetterMessage(
            Message message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long tag) {
        try {
            // 提取死信消息的元信息
            // BUG-P3-23修复: 使用 StandardCharsets.UTF_8 替代默认字符集，确保跨服务器一致性\n            String messageBody = new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8);
            String routingKey = message.getMessageProperties().getReceivedRoutingKey();
            String consumerQueue = message.getMessageProperties().getConsumerQueue();
            String correlationId = message.getMessageProperties().getCorrelationId();

            // 提取死信原因（x-death header 包含原始队列和死因）
            Object xDeathHeader = message.getMessageProperties().getXDeathHeader();
            String deathReason = xDeathHeader != null ? xDeathHeader.toString() : "unknown";

            // 记录告警日志（ERROR级别，便于 Sentry/ELK 等监控系统集成）
            log.error("死信队列告警 | queue={}, routingKey={}, correlationId={}, body={}, deathReason={}",
                    consumerQueue, routingKey, correlationId,
                    truncateMessage(messageBody), deathReason);

            // MQ-1: 记录详细死信信息，便于后续分析和告警
            // 在生产环境中，此处应集成 Sentry/Slack/钉钉等告警通道
            log.warn("死信消息详情 | 原始队列={}, 死因={}, 消息体(截断)={}",
                    consumerQueue, extractDeathReason(xDeathHeader), truncateMessage(messageBody));

            // 手动ACK，确认死信消息已处理
            channel.basicAck(tag, false);
        } catch (Exception e) {
            log.error("死信消息处理异常: {}", e.getMessage(), e);
            try {
                // 即使处理异常也ACK，避免死信消息在死信队列中无限循环
                channel.basicAck(tag, false);
            } catch (Exception nackEx) {
                log.error("死信消息ACK失败: {}", nackEx.getMessage());
            }
        }
    }

    /**
     * 截断过长的消息体，防止日志爆炸
     */
    private String truncateMessage(String body) {
        if (body == null) return "null";
        return body.length() > 500 ? body.substring(0, 500) + "...(truncated)" : body;
    }

    /**
     * 从 x-death header 中提取死因描述
     */
    private String extractDeathReason(Object xDeathHeader) {
        if (xDeathHeader == null) return "unknown";
        String str = xDeathHeader.toString();
        // 简化输出，提取关键信息
        if (str.contains("expired")) return "message_ttl_expired";
        if (str.contains("maxlen")) return "queue_max_length_exceeded";
        if (str.contains("rejected")) return "consumer_rejected";
        return str.length() > 200 ? str.substring(0, 200) + "..." : str;
    }
}
