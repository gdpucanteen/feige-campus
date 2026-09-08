package com.feige.service;

import com.feige.service.ai.ContentModerationTask;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * MessageProducer.sendAiModerationMessage 及其余发送方法
 */
class MessageProducerCoverageTest {

    @Mock private RabbitTemplate rabbitTemplate;
    private MessageProducer producer;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        producer = new MessageProducer();
        ReflectionTestUtils.setField(producer, "rabbitTemplate", rabbitTemplate);
    }

    @Test
    void sendAiModerationMessage_routesCorrectly() {
        ContentModerationTask task = ContentModerationTask.builder()
                .contentId("c1").userId("u1").content("hello").contentType("post").build();
        producer.sendAiModerationMessage(task);
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.ai.moderation.content"), same(task));    }

    @Test
    void sendNotification_routesByType() {
        com.feige.service.mq.NotificationMessage msg = com.feige.service.mq.NotificationMessage.builder()
                .type(com.feige.service.mq.NotificationMessage.NotificationType.LIKE)
                .toUserId("u2").fromUserId("u1").title("t").content("c").build();
        producer.sendNotification(msg);
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.notification.like"), same(msg));
    }

    @Test
    void sendEsIndexMessage_andPaymentCallback() {
        producer.sendEsIndexMessage("c1", "INDEX");
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.es.index.index"), any(MessageProducer.EsIndexMessage.class));
        producer.sendEsIndexMessage("c1", "DELETE");
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.es.index.delete"), any(MessageProducer.EsIndexMessage.class));

        producer.sendPaymentCallbackMessage("O1", "PAY_SUCCESS");
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.payment.callback.pay_success"), any(MessageProducer.PaymentCallbackMessage.class));
        producer.sendPaymentCallbackMessage("O1", "REFUND_SUCCESS");
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.payment.callback.refund_success"), any(MessageProducer.PaymentCallbackMessage.class));
        producer.sendPaymentCallbackMessage("O1", "TRANSFER_SUCCESS");
        verify(rabbitTemplate).convertAndSend(eq("feige.topic.exchange"), eq("feige.payment.callback.transfer_success"), any(MessageProducer.PaymentCallbackMessage.class));
    }
}
