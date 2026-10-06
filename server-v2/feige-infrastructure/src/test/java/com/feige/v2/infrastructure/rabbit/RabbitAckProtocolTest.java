package com.feige.v2.infrastructure.rabbit;

import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * ACK 协议的 AMQP 形状断言（fullaudit-20261006 D-FA-030 后半）：
 * RETRY 的延迟重投必须「幂等声明 wait 队列 → 原件（body/headers 原样）发布进 wait → ack 原消息」，
 * 且 DEAD 仍是 requeue=false（死信表 + DLQ 原件）、旧 nack(requeue=true) 保留为拓扑异常回退路径。
 */
class RabbitAckProtocolTest {

    private static final String QUEUE = "feige.v2.notify.queue";
    private static final String WAIT = "feige.v2.notify.wait";
    private static final long TAG = 42L;

    private final Channel channel = mock(Channel.class);

    @Test
    @DisplayName("延迟重投：幂等全参声明 <queue>.wait（quorum+5s TTL+DLX 回工作队列）→ 原件发布 → ack")
    void retryViaWaitQueueDeclaresPublishesAndAcks() throws IOException {
        Map<String, Object> headers = Map.of("event-id", "evt-1", "tenant-id", 71);

        RabbitAckProtocol.retryViaWaitQueue(channel, TAG, QUEUE,
                "payload-bytes".getBytes(), headers);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> args = ArgumentCaptor.forClass(Map.class);
        verify(channel).queueDeclare(eq(WAIT), eq(true), eq(false), eq(false), args.capture());
        assertThat(args.getValue())
                .containsEntry("x-queue-type", "quorum")
                .containsEntry("x-message-ttl", 5000)
                .containsEntry("x-dead-letter-exchange", "")
                .containsEntry("x-dead-letter-routing-key", QUEUE);

        ArgumentCaptor<AMQP.BasicProperties> props = ArgumentCaptor.forClass(AMQP.BasicProperties.class);
        verify(channel).basicPublish(eq(""), eq(WAIT), props.capture(), eq("payload-bytes".getBytes()));
        assertThat(props.getValue().getHeaders()).containsEntry("event-id", "evt-1");
        assertThat(props.getValue().getDeliveryMode()).as("持久化消息：broker 重启不丢").isEqualTo(2);
        verify(channel).basicAck(TAG, false);
        verify(channel, org.mockito.Mockito.never())
                .basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    @DisplayName("拓扑异常回退：apply(RETRY) 仍是 nack(requeue=true)——wait 队列缺失时的既有语义")
    void legacyRetryStillNacksWithRequeue() throws IOException {
        RabbitAckProtocol.apply(channel, TAG, InboxConsumerTemplate.Result.RETRY);

        verify(channel).basicNack(TAG, false, true);
        verify(channel, org.mockito.Mockito.never()).basicPublish(
                anyString(), anyString(), anyBoolean(), anyBoolean(), any(), any());
    }

    @Test
    @DisplayName("DEAD 语义不变：nack(requeue=false) 把原件交 DLX（死信表已落事实）")
    void deadStillNacksWithoutRequeue() throws IOException {
        RabbitAckProtocol.apply(channel, TAG, InboxConsumerTemplate.Result.DEAD);

        verify(channel).basicNack(TAG, false, false);
    }
}
