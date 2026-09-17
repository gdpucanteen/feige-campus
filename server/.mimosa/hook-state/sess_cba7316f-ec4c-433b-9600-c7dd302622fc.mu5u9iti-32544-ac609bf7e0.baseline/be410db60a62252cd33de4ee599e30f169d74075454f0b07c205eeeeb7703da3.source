package com.feige.service.mq;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import com.rabbitmq.client.Channel;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;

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
 * - payment 回调类死信（feige.payment.callback.*，来源 feige.payment.callback.queue）:
 *   有限次重投回原队列（默认最多3次，重投计数记录在自定义 header，防无限循环），
 *   超限后告警 + 落补偿表(bbs_payment_compensation, compType=PAYMENT_DLX)供人工介入。
 *   该兜底用于修复 R05-BUG-12: payment 队列移除 x-message-ttl 后，
 *   消费失败进入 DLX 的履约重试消息(FULFILL_RETRY)不能只记日志即丢弃（掉单）。
 * <p>
 * 非支付类死信不做业务重试，仅记录日志和告警。
 * 如需重试，应由运维人员或定时任务手动处理。
 */
@Slf4j
@Component
public class DeadLetterConsumer {

    /**
     * 死信队列名称（与 RabbitMQConfig.DLX_QUEUE 保持一致）
     */
    private static final String DLX_QUEUE = "feige.dlx.queue";

    // ===== payment 类死信有限次重投（feige-web RabbitMQConfig 中同名常量，feige-service 不可见故按字面量对齐） =====
    private static final String TOPIC_EXCHANGE = "feige.topic.exchange";
    private static final String PAYMENT_CALLBACK_QUEUE = "feige.payment.callback.queue";
    private static final String PAYMENT_CALLBACK_ROUTING_PREFIX = "feige.payment.callback.";
    /** 自定义重投计数 header（跨重投周期累计，防无限循环的最终保障） */
    private static final String RETRY_COUNT_HEADER = "x-feige-dl-retry";
    /** 同一条 payment 死信最大重投次数 */
    private static final int MAX_REDISPATCH = 3;
    /** 单条消息生命周期内允许的 x-death 死亡次数上限（超过直接判超限） */
    private static final int MAX_X_DEATH_COUNT = 3;

    private static final com.fasterxml.jackson.databind.ObjectMapper DEAD_LETTER_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentCompensationService paymentCompensationService;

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
            // BUG-P3-23修复: 使用 StandardCharsets.UTF_8 替代默认字符集，确保跨服务器一致性
            String messageBody = new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8);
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

            // 收尾修复(R05-BUG-12): payment 回调类死信有限次重投，超限告警+落库
            if (isPaymentCallbackDeadLetter(message.getMessageProperties())) {
                handlePaymentDeadLetter(message, channel, tag, messageBody);
                return;
            }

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

    // ==================== payment 类死信有限次重投 ====================

    /**
     * 判断死信是否来源于支付回调队列:
     * ① 原始路由键以 feige.payment.callback. 前缀开头；或
     * ② x-death 记录的来源队列为 feige.payment.callback.queue。
     */
    private boolean isPaymentCallbackDeadLetter(MessageProperties props) {
        String routingKey = props.getReceivedRoutingKey();
        if (routingKey != null && routingKey.startsWith(PAYMENT_CALLBACK_ROUTING_PREFIX)) {
            return true;
        }
        List<Map<String, ?>> xDeath = props.getXDeathHeader();
        if (xDeath != null) {
            for (Map<String, ?> death : xDeath) {
                if (PAYMENT_CALLBACK_QUEUE.equals(death.get("queue"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * payment 死信处理:
     * ① 未超限（自定义重投计数 &lt; 3 且 x-death count &lt;= 3）→ 带计数 header 重投回
     *    feige.topic.exchange 原路由键（重新进入 feige.payment.callback.queue），ACK；
     * ② 超限或重投失败 → ERROR 告警 + 落补偿表(compType=PAYMENT_DLX)供人工介入，ACK。
     * 重投计数使用自定义 header（republish 产生的新消息 x-death 会重置，
     * 自定义计数是防无限循环的最终保障）。
     */
    private void handlePaymentDeadLetter(Message message, Channel channel, long tag, String body)
            throws Exception {
        MessageProperties props = message.getMessageProperties();
        int retried = extractRetryCount(props);
        int xDeathCount = extractXDeathCount(props);
        String routingKey = extractOriginalRoutingKey(props);

        if (retried < MAX_REDISPATCH && xDeathCount <= MAX_X_DEATH_COUNT
                && routingKey != null && rabbitTemplate != null) {
            try {
                props.setHeader(RETRY_COUNT_HEADER, retried + 1);
                rabbitTemplate.send(TOPIC_EXCHANGE, routingKey, message);
                log.warn("payment死信第{}/{}次重投回原队列: routingKey={}, retryHeader={}, xDeathCount={}, body={}",
                        retried + 1, MAX_REDISPATCH, routingKey, retried + 1, xDeathCount,
                        truncateMessage(body));
                channel.basicAck(tag, false);
                return;
            } catch (Exception e) {
                log.error("payment死信重投失败，转告警落库: routingKey={}, err={}", routingKey, e.getMessage(), e);
            }
        }

        // 超限/无法重投: 告警(生产环境对接 Sentry/钉钉等) + 落补偿表，防无限循环
        log.error("【死信告警】payment回调消息重投超限，需人工介入: routingKey={}, retryCount={}, "
                        + "xDeathCount={}, body={}", routingKey, retried, xDeathCount, truncateMessage(body));
        persistPaymentDeadLetter(body);
        channel.basicAck(tag, false);
    }

    /** 读取自定义重投计数 header（无则视为首次） */
    private int extractRetryCount(MessageProperties props) {
        Object header = props.getHeaders().get(RETRY_COUNT_HEADER);
        return header instanceof Number n ? n.intValue() : 0;
    }

    /** 从 x-death header 提取死亡次数（默认0） */
    private int extractXDeathCount(MessageProperties props) {
        List<Map<String, ?>> xDeath = props.getXDeathHeader();
        if (xDeath != null) {
            for (Map<String, ?> death : xDeath) {
                Object count = death.get("count");
                if (count instanceof Number n) {
                    return n.intValue();
                }
            }
        }
        return 0;
    }

    /**
     * 提取原始路由键: 优先 x-death 的 routing-keys（fanout DLX 投递后
     * receivedRoutingKey 可能为空），退回 receivedRoutingKey；均无则返回 null（不重投）。
     */
    private String extractOriginalRoutingKey(MessageProperties props) {
        List<Map<String, ?>> xDeath = props.getXDeathHeader();
        if (xDeath != null) {
            for (Map<String, ?> death : xDeath) {
                Object keys = death.get("routing-keys");
                if (keys instanceof Collection<?> col && !col.isEmpty()) {
                    Object first = col.iterator().next();
                    if (first != null && !first.toString().isBlank()) {
                        return first.toString();
                    }
                }
            }
        }
        String routingKey = props.getReceivedRoutingKey();
        return (routingKey != null && !routingKey.isBlank()) ? routingKey : null;
    }

    /**
     * 超限死信落补偿表(bbs_payment_compensation, compType=PAYMENT_DLX):
     * 尽力从消息体解析 orderNum 并回查 PayRecord 补齐 userId/amount；
     * 任何失败仅记录日志，不影响 ACK（防死信队列堵塞）。
     * 该记录 status=0 待补偿，不参与自动补偿重试（事件语义各异，由人工核对后处理）。
     */
    private void persistPaymentDeadLetter(String body) {
        try {
            String orderNum = null;
            String event = null;
            try {
                JsonNode node = DEAD_LETTER_MAPPER.readTree(body);
                orderNum = node.path("orderNum").asText(null);
                event = node.path("event").asText(null);
            } catch (Exception parseEx) {
                log.warn("payment死信消息体非JSON，无法解析orderNum: {}", truncateMessage(body));
            }
            if (orderNum == null || orderNum.isBlank()) {
                log.error("payment死信缺少orderNum，无法落补偿表，请按日志人工核对: body={}", truncateMessage(body));
                return;
            }

            String userId = null;
            BigDecimal amount = null;
            if (paymentService != null) {
                PayRecord record = paymentService.getOne(new LambdaQueryWrapper<PayRecord>()
                        .eq(PayRecord::getOrderNum, orderNum), false);
                if (record != null) {
                    userId = record.getUserId();
                    amount = record.getAmount();
                }
            }
            paymentCompensationService.recordCompensation(orderNum, userId, amount, "PAYMENT_DLX", null,
                    "死信重投超限(需人工介入): event=" + event + ", body=" + truncateMessage(body));
            log.warn("payment死信已落补偿表待人工处理: orderNum={}, userId={}", orderNum, userId);
        } catch (Exception e) {
            log.error("payment死信落补偿表失败(需人工介入): body={}, err={}", truncateMessage(body), e.getMessage(), e);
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
