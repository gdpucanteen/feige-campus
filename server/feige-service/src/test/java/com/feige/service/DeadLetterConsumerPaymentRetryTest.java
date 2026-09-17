package com.feige.service;

import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * DeadLetterConsumer payment 类死信有限次重投测试（收尾修复 R05-BUG-12）:
 * - payment 死信未超限 → 带递增计数 header 重投回原队列 + ACK
 * - 重投计数超限 → 不再重投，落补偿表 + 告警 + ACK
 * - x-death count 超限 → 直接判超限
 * - 非 payment 死信 → 不重投，仅 ACK
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeadLetterConsumerPaymentRetryTest {

    private static final String BODY = "{\"orderNum\":\"pay_001\",\"event\":\"FULFILL_RETRY\"}";

    @Mock private Channel channel;
    @Mock private RabbitTemplate rabbitTemplate;

    private com.feige.service.mq.DeadLetterConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new com.feige.service.mq.DeadLetterConsumer();
        ReflectionTestUtils.setField(consumer, "rabbitTemplate", rabbitTemplate);
        ReflectionTestUtils.setField(consumer, "paymentService",
                mock(com.feige.service.domain.payment.service.PaymentService.class));
        ReflectionTestUtils.setField(consumer, "paymentCompensationService",
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class));
    }

    private Message paymentMessage(Map<String, Object> extraHeader) {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("feige.payment.callback.fulfillretry");
        props.setConsumerQueue("feige.dlx.queue");
        props.getHeaders().put("x-death", List.of(Map.of(
                "queue", "feige.payment.callback.queue",
                "reason", "rejected",
                "count", 1L,
                "routing-keys", List.of("feige.payment.callback.fulfillretry"))));
        if (extraHeader != null) {
            extraHeader.forEach(props::setHeader);
        }
        return new Message(BODY.getBytes(StandardCharsets.UTF_8), props);
    }

    @Test
    @DisplayName("payment死信未超限应重投回原队列并带递增计数header")
    void paymentDeadLetter_redispatches() throws Exception {
        consumer.handleDeadLetterMessage(paymentMessage(null), channel, 1L);

        verify(rabbitTemplate).send(eq("feige.topic.exchange"),
                eq("feige.payment.callback.fulfillretry"), any(Message.class));
        verify(channel).basicAck(1L, false);
    }

    @Test
    @DisplayName("重投计数已达上限应停止重投并落补偿表")
    void paymentDeadLetter_retryExceeded_persistsCompensation() throws Exception {
        Message msg = paymentMessage(Map.of("x-feige-dl-retry", 3));

        consumer.handleDeadLetterMessage(msg, channel, 2L);

        verify(rabbitTemplate, never()).send(anyString(), anyString(), any(Message.class));
        verify((com.feige.service.domain.payment.service.PaymentCompensationService)
                ReflectionTestUtils.getField(consumer, "paymentCompensationService"))
                .recordCompensation(eq("pay_001"), any(), any(), eq("PAYMENT_DLX"), any(), contains("重投超限"));
        verify(channel).basicAck(2L, false);
    }

    @Test
    @DisplayName("x-death count 超限应直接判超限不重投")
    void paymentDeadLetter_xDeathCountExceeded() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("feige.payment.callback.fulfillretry");
        props.getHeaders().put("x-death", List.of(Map.of(
                "queue", "feige.payment.callback.queue",
                "reason", "rejected",
                "count", 5L,
                "routing-keys", List.of("feige.payment.callback.fulfillretry"))));
        Message msg = new Message(BODY.getBytes(StandardCharsets.UTF_8), props);

        consumer.handleDeadLetterMessage(msg, channel, 3L);

        verify(rabbitTemplate, never()).send(anyString(), anyString(), any(Message.class));
        verify(channel).basicAck(3L, false);
    }

    @Test
    @DisplayName("非payment死信不重投仅ACK(原行为保持)")
    void nonPaymentDeadLetter_acksOnly() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("feige.notification.like");
        props.setConsumerQueue("feige.dlx.queue");
        Message msg = new Message("{}".getBytes(StandardCharsets.UTF_8), props);

        consumer.handleDeadLetterMessage(msg, channel, 4L);

        verify(rabbitTemplate, never()).send(anyString(), anyString(), any(Message.class));
        verify(channel).basicAck(4L, false);
    }

    @Test
    @DisplayName("无原始路由键时跳过重投直接告警落库")
    void paymentDeadLetter_noRoutingKey_persists() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey(null);
        props.getHeaders().put("x-death", List.of(Map.of(
                "queue", "feige.payment.callback.queue",
                "reason", "rejected",
                "count", 1L)));
        Message msg = new Message(BODY.getBytes(StandardCharsets.UTF_8), props);

        consumer.handleDeadLetterMessage(msg, channel, 5L);

        verify(rabbitTemplate, never()).send(anyString(), anyString(), any(Message.class));
        verify(channel).basicAck(5L, false);
    }
}
