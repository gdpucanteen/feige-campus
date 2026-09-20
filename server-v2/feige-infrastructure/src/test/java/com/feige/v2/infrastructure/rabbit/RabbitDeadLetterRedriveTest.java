package com.feige.v2.infrastructure.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import com.feige.v2.platform.port.EventTransport;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

/**
 * {@link RabbitDeadLetterRedrive} 扫描/命中/放回语义：命中剥 x-death 重投并 ack；
 * 不匹配放回继续找；超过扫描深度如实返回 0；IO 失败转可重试。
 */
class RabbitDeadLetterRedriveTest {

    private ConnectionFactory connectionFactory;
    private Channel channel;
    private RabbitDeadLetterRedrive redrive;

    @BeforeEach
    void setUp() throws IOException {
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        org.springframework.amqp.rabbit.connection.Connection connection =
                mock(org.springframework.amqp.rabbit.connection.Connection.class);
        channel = mock(Channel.class);
        when(connectionFactory.createConnection()).thenReturn(connection);
        when(connection.createChannel(anyBoolean())).thenReturn(channel);
        when(channel.isOpen()).thenReturn(true);
        redrive = new RabbitDeadLetterRedrive(connectionFactory);
    }

    private GetResponse message(String eventId) {
        Map<String, Object> headers = new HashMap<>();
        headers.put(RabbitEventPublisher.HEADER_EVENT_ID, eventId);
        headers.put(RabbitEventPublisher.HEADER_EVENT_TYPE, "payment.succeeded");
        headers.put("x-death", java.util.List.of(Map.of("queue", "feige.v2.money.queue", "count", 5L)));
        return new GetResponse(new Envelope(7L, false, "feige.v2.money.dlq", "feige.v2.money.dlq"),
                new AMQP.BasicProperties.Builder().headers(headers).contentType("application/json").build(),
                new byte[] {1, 2, 3}, 3);
    }

    @Test
    @DisplayName("命中目标 eventId：剥 x-death 重投回工作队列并 ack 原消息")
    void hitRepublishesWithoutDeathHeader() throws Exception {
        when(channel.basicGet("feige.v2.money.dlq", false)).thenReturn(message("evt-1"));

        int result = redrive.requeue("feige.v2.money.dlq", "feige.v2.money.queue", "evt-1", 50);

        assertThat(result).isEqualTo(1);
        ArgumentCaptor<AMQP.BasicProperties> props = ArgumentCaptor.forClass(AMQP.BasicProperties.class);
        verify(channel).basicPublish(eq(""), eq("feige.v2.money.queue"), props.capture(), eq(new byte[] {1, 2, 3}));
        // x-death 必须剥离（死信履历不得污染重投消息的 delivery-limit），事件头必须原样保留
        assertThat(props.getValue().getHeaders()).doesNotContainKey("x-death");
        assertThat(props.getValue().getHeaders()).containsEntry(
                RabbitEventPublisher.HEADER_EVENT_ID, "evt-1");
        assertThat(props.getValue().getDeliveryMode()).isEqualTo(2); // persistent
        verify(channel).basicAck(7L, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    @DisplayName("头不匹配：nack 放回继续找，命中即止")
    void nonMatchingMessagesArePutBack() throws Exception {
        when(channel.basicGet("feige.v2.money.dlq", false))
                .thenReturn(message("other-1"), message("evt-9"));

        int result = redrive.requeue("feige.v2.money.dlq", "feige.v2.money.queue", "evt-9", 50);

        assertThat(result).isEqualTo(1);
        // 只有"other-1"被放回；evt-9 命中后走重投+ack
        verify(channel, times(1)).basicNack(anyLong(), anyBoolean(), eq(true));
        verify(channel).basicAck(7L, false);
    }

    @Test
    @DisplayName("超过扫描深度仍未命中：返回 0，不无限扫描")
    void scanLimitExhaustedReturnsZero() throws Exception {
        when(channel.basicGet("feige.v2.money.dlq", false)).thenReturn(message("other-1"));

        int result = redrive.requeue("feige.v2.money.dlq", "feige.v2.money.queue", "target", 3);

        assertThat(result).isZero();
        verify(channel, times(3)).basicNack(anyLong(), anyBoolean(), eq(true));
        verify(channel, never()).basicPublish(anyString(), anyString(),
                any(com.rabbitmq.client.AMQP.BasicProperties.class), any(byte[].class));
    }

    @Test
    @DisplayName("IO 失败转可重试 TransportException")
    void ioFailureBecomesRetryable() throws Exception {
        when(channel.basicGet("feige.v2.money.dlq", false)).thenThrow(new IOException("connection reset"));

        assertThatThrownBy(() -> redrive.requeue("feige.v2.money.dlq", "feige.v2.money.queue", "evt-1", 5))
                .isInstanceOf(EventTransport.TransportException.class)
                .satisfies(ex -> assertThat(((EventTransport.TransportException) ex).retryable()).isTrue());
    }
}
