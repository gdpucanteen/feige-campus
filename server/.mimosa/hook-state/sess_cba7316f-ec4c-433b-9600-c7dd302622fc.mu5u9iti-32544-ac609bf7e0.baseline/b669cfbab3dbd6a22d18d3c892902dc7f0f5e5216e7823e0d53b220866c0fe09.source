package com.feige.web.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI 服务队列配置 — 扩展 RabbitMQConfig
 * <p>
 * 队列:
 *   1. feige.ai.content.moderation.queue — AI 内容审核
 *   2. feige.ai.recommendation.queue     — 推荐计算
 *   3. feige.ai.customer.service.queue   — 智能客服
 * </p>
 */
@Configuration
public class AIMqConfig {

    public static final String AI_MODERATION_QUEUE = "feige.ai.content.moderation.queue";
    public static final String AI_RECOMMENDATION_QUEUE = "feige.ai.recommendation.queue";
    public static final String AI_CUSTOMER_SERVICE_QUEUE = "feige.ai.customer.service.queue";

    public static final String AI_MODERATION_ROUTING_KEY = "feige.ai.moderation.#";
    public static final String AI_RECOMMENDATION_ROUTING_KEY = "feige.ai.recommendation.#";
    public static final String AI_CUSTOMER_SERVICE_ROUTING_KEY = "feige.ai.customer.#";

    /**
     * AI 内容审核队列
     * SVC-SAGA-03修复: DLX 改为 FanoutExchange，移除无意义的 x-dead-letter-routing-key 参数
     */
    @Bean
    public Queue aiModerationQueue() {
        return QueueBuilder.durable(AI_MODERATION_QUEUE)
            .withArgument("x-dead-letter-exchange", RabbitMQConfig.DLX_EXCHANGE)
            .withArgument("x-message-ttl", 3600000) // 1h TTL
            .build();
    }

    @Bean
    public Binding aiModerationBinding(TopicExchange topicExchange) {
        return BindingBuilder.bind(aiModerationQueue()).to(topicExchange).with(AI_MODERATION_ROUTING_KEY);
    }

    /**
     * AI 推荐计算队列
     * SVC-SAGA-03修复: DLX 改为 FanoutExchange，移除无意义的 x-dead-letter-routing-key 参数
     */
    @Bean
    public Queue aiRecommendationQueue() {
        return QueueBuilder.durable(AI_RECOMMENDATION_QUEUE)
            .withArgument("x-dead-letter-exchange", RabbitMQConfig.DLX_EXCHANGE)
            .withArgument("x-message-ttl", 600000) // 10min TTL
            .build();
    }

    @Bean
    public Binding aiRecommendationBinding(TopicExchange topicExchange) {
        return BindingBuilder.bind(aiRecommendationQueue()).to(topicExchange).with(AI_RECOMMENDATION_ROUTING_KEY);
    }

    /**
     * 智能客服队列
     * SVC-SAGA-03修复: DLX 改为 FanoutExchange，移除无意义的 x-dead-letter-routing-key 参数
     */
    @Bean
    public Queue aiCustomerServiceQueue() {
        return QueueBuilder.durable(AI_CUSTOMER_SERVICE_QUEUE)
            .withArgument("x-dead-letter-exchange", RabbitMQConfig.DLX_EXCHANGE)
            .withArgument("x-message-ttl", 1800000) // 30min TTL
            .build();
    }

    @Bean
    public Binding aiCustomerServiceBinding(TopicExchange topicExchange) {
        return BindingBuilder.bind(aiCustomerServiceQueue()).to(topicExchange).with(AI_CUSTOMER_SERVICE_ROUTING_KEY);
    }
}
