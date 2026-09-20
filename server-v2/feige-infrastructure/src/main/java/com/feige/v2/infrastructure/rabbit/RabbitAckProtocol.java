package com.feige.v2.infrastructure.rabbit;

import java.io.IOException;
import java.util.Objects;

import com.feige.v2.platform.event.InboxConsumerTemplate;
import com.rabbitmq.client.Channel;

/**
 * 消费确认协议：Inbox 模板的四种结论到 AMQP ack/nack 的唯一映射。
 *
 * <ul>
 *   <li>{@code PROCESSED} / {@code DUPLICATE} → <b>ack</b>：业务已生效或幂等命中，消息完成使命；</li>
 *   <li>{@code DEAD} → <b>nack(requeue=false)</b>：事实已进死信<b>表</b>（授权台账），同时
 *       经 x-dead-letter-exchange 把<b>原件</b>留进 DLQ——重放（{@code DeadLetterReplayService}）
 *         需要原件才能重驱，只在表里存 payload 哈希是重放不出来的。requeue=false 保证它
 *       不会回到工作队列无限循环；</li>
 *   <li>{@code RETRY} → <b>nack(requeue=true)</b>：quorum 队列的 {@code x-delivery-limit}
 *       为快速重投兜底，超限自动进 DLX；退避由消费速度天然承担（Inbox 里的 attempts 记录
 *       才是重试预算的唯一事实）。</li>
 * </ul>
 */
public final class RabbitAckProtocol {

    private RabbitAckProtocol() {
    }

    public static void apply(Channel channel, long deliveryTag, InboxConsumerTemplate.Result result)
            throws IOException {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(result, "result");
        switch (result) {
            case PROCESSED, DUPLICATE -> channel.basicAck(deliveryTag, false);
            case DEAD -> channel.basicNack(deliveryTag, false, false);
            case RETRY -> channel.basicNack(deliveryTag, false, true);
        }
    }
}
