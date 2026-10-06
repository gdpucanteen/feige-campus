package com.feige.v2.infrastructure.rabbit;

import java.io.IOException;
import java.util.Map;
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
 *   <li>{@code RETRY} → {@link #retryViaWaitQueue}：原件重发到同毫秒退避的 TTL 等待队列
 *       （{@code <queue>.wait}，TTL 到期经 DLX 回到工作队列），再 ack 原消息——
 *       替代旧的 nack(requeue=true) 毫秒级重投（fullaudit-20261006 D-FA-030 后半：
 *       瞬时故障在旧语义下秒级烧穿 delivery-limit 直进 DLQ）。重试预算的唯一事实仍是
 *       Inbox attempts；wait 队列由本方法幂等全参声明自愈创建（参数与 definitions.json
 *       逐字一致，不教第二套形状）。</li>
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

    /**
     * RETRY 的延迟重投：幂等声明 {@code <queue>.wait}（quorum + 5s TTL + DLX 回工作队列），
     * 原件（body + headers 原样）发布进等待队列，再 ack 原消息。TTL 到期由 broker 经 DLX
     * 送回工作队列重新消费——重投间隔由队列 TTL 承担，不再毫秒级烧穿 delivery-limit。
     *
     * <p>wait 队列命名 = 工作队列名把 {@code .queue} 后缀换成 {@code .wait}
     * （{@code feige.v2.notify.queue} → {@code feige.v2.notify.wait}），与 definitions.json
     * 的声明同源。queueDeclare 同参幂等：已存在为 no-op，缺失时就地自愈创建——
     * 参数即 definitions.json 的逐字镜像。
     */
    public static void retryViaWaitQueue(Channel channel, long deliveryTag, String queueName,
                                         byte[] body, Map<String, Object> headers) throws IOException {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(queueName, "queueName");
        Objects.requireNonNull(body, "body");
        String waitQueue = toWaitQueueName(queueName);
        channel.queueDeclare(waitQueue, true, false, false, Map.of(
                "x-queue-type", "quorum",
                "x-message-ttl", 5000,
                "x-dead-letter-exchange", "",
                "x-dead-letter-routing-key", queueName));
        var props = new com.rabbitmq.client.AMQP.BasicProperties.Builder()
                .headers(headers).deliveryMode(2).build();
        channel.basicPublish("", waitQueue, props, body);
        channel.basicAck(deliveryTag, false);
    }

    /** {@code feige.v2.notify.queue} → {@code feige.v2.notify.wait}（与 definitions.json 同源）。 */
    public static String toWaitQueueName(String workQueueName) {
        return workQueueName.endsWith(".queue")
                ? workQueueName.substring(0, workQueueName.length() - ".queue".length()) + ".wait"
                : workQueueName + ".wait";
    }
}
