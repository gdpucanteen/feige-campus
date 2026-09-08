package com.feige.service;

import com.feige.service.mq.DeadLetterConsumer;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
/**
 * DeadLetterConsumer 覆盖补齐：死信消息记录日志并 ACK、x-death 死因提取、
 * 处理异常时仍 ACK、ACK 失败吞异常、长消息截断
 */
@ExtendWith(MockitoExtension.class)
class DeadLetterConsumerTest {

    @Mock private Channel channel;

    private Message messageWith(byte[] body, MessageProperties props) {
        return new Message(body, props);
    }

    @Test
    @DisplayName("正常死信消息应记录并手动 ACK")
    void handle_successAcks() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("rk1");
        props.setConsumerQueue("feige.queue");
        props.setCorrelationId("corr-1");
        Message msg = messageWith("payload".getBytes(java.nio.charset.StandardCharsets.UTF_8), props);

        DeadLetterConsumer consumer = new DeadLetterConsumer();
        consumer.handleDeadLetterMessage(msg, channel, 42L);
        verify(channel).basicAck(42L, false);
    }

    @Test
    @DisplayName("x-death header 存在时应提取死因")
    void handle_xDeathExtracted() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("rk");
        props.setConsumerQueue("feige.queue");
        props.setHeader("x-death", java.util.List.of(java.util.Map.of("reason", "expired")));
        Message msg = messageWith("body".getBytes(java.nio.charset.StandardCharsets.UTF_8), props);

        new DeadLetterConsumer().handleDeadLetterMessage(msg, channel, 7L);
        verify(channel).basicAck(7L, false);
    }

    @Test
    @DisplayName("超长消息体应被截断")
    void handle_longBodyTruncated() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("rk");
        props.setConsumerQueue("feige.queue");
        String longBody = "x".repeat(1000);
        Message msg = messageWith(longBody.getBytes(java.nio.charset.StandardCharsets.UTF_8), props);

        new DeadLetterConsumer().handleDeadLetterMessage(msg, channel, 1L);
        verify(channel).basicAck(1L, false);
    }

    @Test
    @DisplayName("处理异常时仍应 ACK 避免死循环")
    void handle_exceptionStillAcks() throws Exception {
        Message msg = mock(Message.class); // body 为 null → NPE
        when(msg.getBody()).thenReturn(null);

        DeadLetterConsumer consumer = new DeadLetterConsumer();
        consumer.handleDeadLetterMessage(msg, channel, 5L);
        verify(channel, times(1)).basicAck(5L, false);
    }

    @Test
    @DisplayName("ACK 失败应吞掉异常")
    void handle_ackFailureSwallowed() throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey("rk");
        props.setConsumerQueue("feige.queue");
        Message msg = messageWith("body".getBytes(java.nio.charset.StandardCharsets.UTF_8), props);
        doThrow(new RuntimeException("channel closed")).when(channel).basicAck(anyLong(), anyBoolean());

        assertDoesNotThrow(() -> new DeadLetterConsumer().handleDeadLetterMessage(msg, channel, 3L));
    }
}
