package com.feige.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * P1新增: RabbitMQ 配置 — 异步消息队列
 *
 * 队列设计:
 *   1. feige.notification.queue  — 通知推送（私信/系统消息/订单状态）
 *   2. feige.es.index.queue      — ES 索引异步同步
 *   3. feige.payment.callback.queue — 支付回调异步处理
 *
 * Exchange: feige.topic.exchange (Topic 类型，支持路由键模式匹配)
 * DLX: feige.dlx.exchange + feige.dlx.queue (死信队列，消息消费失败后进入)
 */
@Configuration
@Slf4j
public class RabbitMQConfig {

    // ===== Exchange =====
    public static final String TOPIC_EXCHANGE = "feige.topic.exchange";
    public static final String DLX_EXCHANGE = "feige.dlx.exchange";

    // ===== Queue =====
    public static final String NOTIFICATION_QUEUE = "feige.notification.queue";
    public static final String ES_INDEX_QUEUE = "feige.es.index.queue";
    public static final String PAYMENT_CALLBACK_QUEUE = "feige.payment.callback.queue";
    public static final String DLX_QUEUE = "feige.dlx.queue";

    // ===== Routing Key =====
    public static final String NOTIFICATION_ROUTING_KEY = "feige.notification.#";
    public static final String ES_INDEX_ROUTING_KEY = "feige.es.index.#";
    public static final String PAYMENT_CALLBACK_ROUTING_KEY = "feige.payment.callback.#";

    // ===== 消息转换器 (JSON) =====
    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jsonMessageConverter());
        // 消息发布确认
        template.setConfirmCallback((correlationData, ack, cause) -> {
            if (!ack) {
                // 消息未到达 Exchange，记录日志
                log.error("RabbitMQ 消息未到达 Exchange: {}", cause);
            }
        });
        // 消息返回回调（Exchange 到 Queue 路由失败）
        template.setReturnsCallback(returned -> {
            log.error("RabbitMQ 消息路由失败: {}", returned.getReplyText());
        });
        return template;
    }

    // ===== 死信队列 (DLX) =====
    @Bean
    public DirectExchange dlxExchange() {
        return new DirectExchange(DLX_EXCHANGE);
    }

    @Bean
    public Queue dlxQueue() {
        return QueueBuilder.durable(DLX_QUEUE).build();
    }

    @Bean
    public Binding dlxBinding() {
        return BindingBuilder.bind(dlxQueue()).to(dlxExchange()).with("#");
    }

    // ===== 通知队列 =====
    @Bean
    public TopicExchange topicExchange() {
        return new TopicExchange(TOPIC_EXCHANGE);
    }

    @Bean
    public Queue notificationQueue() {
        return QueueBuilder.durable(NOTIFICATION_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", "#")
                .withArgument("x-message-ttl", 86400000) // 24h TTL
                .build();
    }

    @Bean
    public Binding notificationBinding() {
        return BindingBuilder.bind(notificationQueue()).to(topicExchange()).with(NOTIFICATION_ROUTING_KEY);
    }

    // ===== ES 索引队列 =====
    @Bean
    public Queue esIndexQueue() {
        return QueueBuilder.durable(ES_INDEX_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", "#")
                .withArgument("x-message-ttl", 3600000) // 1h TTL
                .build();
    }

    @Bean
    public Binding esIndexBinding() {
        return BindingBuilder.bind(esIndexQueue()).to(topicExchange()).with(ES_INDEX_ROUTING_KEY);
    }

    // ===== 支付回调队列 =====
    @Bean
    public Queue paymentCallbackQueue() {
        return QueueBuilder.durable(PAYMENT_CALLBACK_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", "#")
                .withArgument("x-message-ttl", 7200000) // 2h TTL
                .build();
    }

    @Bean
    public Binding paymentCallbackBinding() {
        return BindingBuilder.bind(paymentCallbackQueue()).to(topicExchange()).with(PAYMENT_CALLBACK_ROUTING_KEY);
    }
}
