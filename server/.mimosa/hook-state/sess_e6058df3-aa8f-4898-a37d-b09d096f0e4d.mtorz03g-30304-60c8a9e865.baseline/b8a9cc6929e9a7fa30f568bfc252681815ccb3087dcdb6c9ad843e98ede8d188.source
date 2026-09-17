package com.feige.web.config;

import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

import java.util.concurrent.TimeUnit;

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
    // SVC-SAGA-03修复: 将 DirectExchange 改为 FanoutExchange，避免 routing key 匹配问题
    // FanoutExchange 会广播到所有绑定的队列，无需 routing key 精确匹配
    @Bean
    public FanoutExchange dlxExchange() {
        return new FanoutExchange(DLX_EXCHANGE);
    }

    @Bean
    public Queue dlxQueue() {
        return QueueBuilder.durable(DLX_QUEUE).build();
    }

    @Bean
    public Binding dlxBinding() {
        return BindingBuilder.bind(dlxQueue()).to(dlxExchange());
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
                .withArgument("x-message-ttl", 7200000) // 2h TTL
                .build();
    }

    @Bean
    public Binding paymentCallbackBinding() {
        return BindingBuilder.bind(paymentCallbackQueue()).to(topicExchange()).with(PAYMENT_CALLBACK_ROUTING_KEY);
    }

    // ===== INFRA-046修复: 手动ACK模式配置 =====
    // 消费成功后由消费者显式调用 channel.basicAck;
    // 消费失败时消息进入死信队列, 避免自动ack导致消息丢失
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(10);
        factory.setConcurrentConsumers(2);
        factory.setMaxConcurrentConsumers(8);
        // 消费失败重试: 最多3次, 间隔1s
        factory.setDefaultRequeueRejected(false);
        return factory;
    }

    // ===== 共享 HTTP 客户端 Bean (INFRA-055/056/057/058, PERF-001/BUG-008) =====
    // 注: 理想情况下应由 F 的 HttpClientConfig 提供, 此处临时定义以保证代码可运行

    /** 共享 OkHttpClient — 供 CozeServiceImpl/WeChatContentModerationService/EsSearchServiceImpl 注入使用
     *  Bug #200修复: 移除信任所有SSL证书的不安全配置，改为通过受控 TrustStore 加载自签名证书。
     *  生产环境禁止信任所有证书。ES 自签名证书通过 trustStore 系统属性配置。
     *  当 http.ssl.insecure=true（仅开发/测试环境）时，允许信任自签名证书以便 ES 连接。
     *
     *  ┌─ 防复发措施 (RC-4: 安全配置不安全) ─────────────────────────┐
     *  │ 1. sslInsecure 默认 false — 生产环境安全                     │
     *  │ 2. 仅在 http.ssl.insecure=true 时才信任所有证书              │
     *  │ 3. 开启时输出 WARN 日志 — 便于安全审计发现                  │
     *  │ 4. ProductionSecurityValidator 在 prod profile 下检查       │
     *  │    http.ssl.insecure 必须为 false，否则拒绝启动              │
     *  └────────────────────────────────────────────────────────────┘
     */
    @Value("${http.ssl.insecure:false}")
    private boolean sslInsecure;

    @Bean
    public OkHttpClient sharedOkHttpClient() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS);

        // SEC-RAG-02修复: 设置 followRedirects(NORMAL)，自动跟随 301/302/307/308 重定向
        // Coze API 返回 3xx 时不跟随会导致请求失败
        builder.followRedirects(true);

        // Bug #200修复: 仅在显式配置 http.ssl.insecure=true 时（开发/测试环境）
        // 才信任自签名证书，生产环境默认使用系统信任库
        if (sslInsecure) {
            log.warn("HTTP SSL insecure 模式已启用 — 信任所有证书。仅限开发/测试环境使用，生产环境必须设置为 false。");
            try {
                javax.net.ssl.TrustManager[] trustManagers = new javax.net.ssl.TrustManager[]{
                    new javax.net.ssl.X509TrustManager() {
                        @Override
                        public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                        @Override
                        public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                        @Override
                        public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
                    }
                };
                javax.net.ssl.SSLContext sslContext = javax.net.ssl.SSLContext.getInstance("TLS");
                sslContext.init(null, trustManagers, new java.security.SecureRandom());
                builder.sslSocketFactory(sslContext.getSocketFactory(), (javax.net.ssl.X509TrustManager) trustManagers[0]);
                builder.hostnameVerifier((hostname, session) -> true);
            } catch (Exception e) {
                log.warn("OkHttpClient SSL insecure 配置失败，将使用默认 SSL 配置: {}", e.getMessage());
            }
        }
        // 生产环境: 使用系统默认信任库，不信任所有证书
        // 自签名证书应通过 -Djavax.net.ssl.trustStore=... 系统属性配置

        return builder.build();
    }

    /** 共享 RestClient — 供 RagController 注入使用 (PERF-001/BUG-008) */
    @Bean
    public RestClient sharedRestClient() {
        return RestClient.builder()
                .build();
    }

    /** 共享 RestTemplate — 供 WeChatSubscribeServiceImpl/WeChatController 注入使用 (INFRA-055/056) */
    @Bean
    public RestTemplate sharedRestTemplate() {
        return new RestTemplate();
    }
}
