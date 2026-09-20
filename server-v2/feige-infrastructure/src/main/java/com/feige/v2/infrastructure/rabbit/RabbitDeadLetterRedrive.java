package com.feige.v2.infrastructure.rabbit;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.platform.port.DeadLetterRedrive;
import com.feige.v2.platform.port.EventTransport;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

/**
 * {@link DeadLetterRedrive} 的 RabbitMQ 实现：从 DLQ 逐条 basicGet 扫描，命中目标 eventId
 * 后把原始消息（密文负载 + 全部事件头）重发布回工作队列。
 *
 * <p><b>重投必须剥掉 {@code x-death} 头</b>：它记录死信履历（次数/时间/原因），带着重投
 * 会让工作队列把这条消息当"又一层死信履历"处理，且 delivery-limit 的剩余额度被历史污染。
 * 其余头原样保留——消费侧 {@code RabbitEventConsumer} 靠事件四元组 + 载荷哈希验签解码。
 *
 * <p>扫描语义：头不匹配的消息 {@code basicNack(requeue=true)} 原样放回（保持 DLQ 内顺序），
 * 最多扫描 {@code scanLimit} 条；DLQ 是 quorum 队列，requeue 会重新排队到队尾，
 * 深度超过 scanLimit 的目标消息本轮放弃（调用方回退 OPEN 后可再次授权重驱）。
 *
 * <p>整个扫描在<b>非事务</b> channel 上进行——事务化 channel 上 nack(requeue=false) 的
 * 死信会被静默丢弃（§17.3 实证登记），本类只用 autoAck=false + 显式 ack/nack。
 */
public final class RabbitDeadLetterRedrive implements DeadLetterRedrive {

    public static final String DEATH_HEADER = "x-death";

    /** DLQ basicGet 返回空时的小轮询窗口: quorum 队列 nack(requeue=true) 后消息异步回队, 非立即可见。 */
    private static final long EMPTY_QUEUE_WAIT_MS = 2_000;

    private final ConnectionFactory connectionFactory;

    public RabbitDeadLetterRedrive(ConnectionFactory connectionFactory) {
        this.connectionFactory = Objects.requireNonNull(connectionFactory, "connectionFactory");
    }

    @Override
    public int requeue(String deadLetterQueue, String workQueue, String eventId, int scanLimit)
            throws EventTransport.TransportException {
        Objects.requireNonNull(deadLetterQueue, "deadLetterQueue");
        Objects.requireNonNull(workQueue, "workQueue");
        Objects.requireNonNull(eventId, "eventId");
        if (scanLimit < 1) {
            throw new IllegalArgumentException("scanLimit 必须 >= 1");
        }
        try {
            org.springframework.amqp.rabbit.connection.Connection connection =
                    connectionFactory.createConnection();
            Channel channel = connection.createChannel(false);
            try {
                return scanAndRequeue(channel, deadLetterQueue, workQueue, eventId, scanLimit);
            } finally {
                if (channel.isOpen()) {
                    channel.close();
                }
            }
        } catch (IOException ex) {
            throw new EventTransport.TransportException(
                    "DLQ 重驱 IO 失败: " + deadLetterQueue + " -> " + workQueue + ": " + ex.getMessage(), ex, true);
        } catch (Exception ex) {
            throw new EventTransport.TransportException(
                    "DLQ 重驱失败: " + ex.getMessage(), ex, false);
        }
    }

    private int scanAndRequeue(Channel channel, String deadLetterQueue, String workQueue,
                               String eventId, int scanLimit) throws IOException {
        int scanned = 0;
        long emptyPollDeadline = System.currentTimeMillis() + EMPTY_QUEUE_WAIT_MS;
        while (scanned < scanLimit) {
            GetResponse response = channel.basicGet(deadLetterQueue, false);
            if (response == null) {
                // quorum 队列 nack(requeue=true) 后消息异步回队: 短暂轮询等它落位, 超时才判"DLQ 无原件"
                if (System.currentTimeMillis() >= emptyPollDeadline) {
                    return 0;
                }
                try {
                    Thread.sleep(200);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
                continue;
            }
            scanned++;
            Map<String, Object> headers = headersOf(response);
            // AMQP 头值可能是 LongString: 一律 toString 后比较, 否则永假
            Object headerEventId = headers.get(RabbitEventPublisher.HEADER_EVENT_ID);
            if (headerEventId != null && eventId.equals(headerEventId.toString())) {
                republish(channel, workQueue, response, headers);
                channel.basicAck(response.getEnvelope().getDeliveryTag(), false);
                return 1;
            }
            // 不是目标消息：放回队尾继续找
            channel.basicNack(response.getEnvelope().getDeliveryTag(), false, true);
        }
        return 0;
    }

    private void republish(Channel channel, String workQueue, GetResponse response,
                           Map<String, Object> headers) throws IOException {
        Map<String, Object> cleaned = new HashMap<>(headers);
        cleaned.remove(DEATH_HEADER);
        AMQP.BasicProperties original = response.getProps();
        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                .contentType(original.getContentType())
                .contentEncoding(original.getContentEncoding())
                .deliveryMode(2) // persistent：重投的消息与首次投递同等持久化承诺
                .headers(cleaned)
                .build();
        channel.basicPublish("", workQueue, props, response.getBody());
    }

    private static Map<String, Object> headersOf(GetResponse response) {
        Map<String, Object> headers = response.getProps().getHeaders();
        return headers == null ? Map.of() : headers;
    }
}
