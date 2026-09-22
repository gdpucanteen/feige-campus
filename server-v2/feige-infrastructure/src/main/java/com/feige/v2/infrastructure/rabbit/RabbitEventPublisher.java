package com.feige.v2.infrastructure.rabbit;

import java.util.Objects;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.platform.port.EventTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * RabbitMQ 事件投递（附录B Task 6 的 {@code RabbitEventPublisher}）。
 *
 * <p>五条硬规则：
 * 1) 消息持久化 + mandatory，队列必须声明成 quorum queue（参数变更需删队列重建，见发布手册）；
 * 2) MQ 里只允许出现密文负载，信封头进 AMQP header，便于 broker 侧检索而不泄漏 PII。
 *    "进 AMQP header"是**契约**而不是一句描述：{@link RabbitEventConsumer#decode} 逐个头判必填，
 *    少发任何一个都会被判成畸形报文直接进 DLX（配对关系由
 *    {@code RabbitEventPublisherConsumerRoundTripTest} 钉住）。载荷由 {@link JacksonEventCodec#seal}
 *    封存，而 {@code seal()} 只产出密文与摘要——信封字段一律由本类发出，别处不再有一份副本；
 * 3) <b>publisher confirm 是投递语义的一部分</b>：连接工厂开了
 *    {@code publisher-confirm-type=correlated} 时，{@link #send} 阻塞等待这条消息的
 *    broker 确认（{@code confirm-timeout} 内）；nack/超时 → 可重试 TransportException，
 *    outbox 按指数退避重投。quorum queue 的 confirm = 多数副本已持久化，"已发布"从此
 *    不再等于"已写进 socket"；未开启 confirm 的工厂（本地/单测）退回发后即忘并 WARN 一次；
 * 4) <b>mandatory 退回是失败</b>：队列不存在/绑定丢失时 broker 退回消息，确认可能仍是
 *    ack——必须在 ReturnsCallback 里把这条消息判败（不可重试：路由是配置错误，重投无意义），
 *    落 outbox 死信由人工处理；
 * 5) 只有连接/超时类异常算可重试，其余（序列化失败）立即失败进死信，
 *    否则一条坏事件会永久占住队列。
 */
public final class RabbitEventPublisher implements EventTransport {

    public static final String HEADER_EVENT_ID = "x-feige-event-id";
    public static final String HEADER_EVENT_TYPE = "x-feige-event-type";
    public static final String HEADER_EVENT_VERSION = "x-feige-event-version";
    public static final String HEADER_AGGREGATE_TYPE = "x-feige-aggregate-type";
    public static final String HEADER_AGGREGATE_ID = "x-feige-aggregate-id";
    public static final String HEADER_TENANT_ID = "x-feige-tenant-id";
    public static final String HEADER_TRACE_ID = "x-feige-trace-id";
    public static final String HEADER_PRODUCER = "x-feige-producer";
    public static final String HEADER_PAYLOAD_HASH = "x-feige-payload-hash";
    /**
     * 事件发生时刻的头名。刻意沿用 {@code occurredAt}（不带 {@code x-feige-} 前缀）：
     * 消费侧 {@link RabbitEventConsumer#decode} 按这个名字读，它历史上就叫 {@code occurredAt}，
     * 改名要三侧同步，收益为零。
     */
    public static final String HEADER_OCCURRED_AT = "occurredAt";

    private static final Logger log = LoggerFactory.getLogger(RabbitEventPublisher.class);
    private static final Duration DEFAULT_CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    private final RabbitTemplate rabbit;
    private final JacksonEventCodec codec;
    private final long confirmTimeoutMillis;
    private final boolean confirmsEnabled;

    /** eventId → 投递终态；confirm/returns 两个回调共同完成它。 */
    private final ConcurrentHashMap<String, CompletableFuture<Boolean>> pending = new ConcurrentHashMap<>();
    private final AtomicLong confirmed = new AtomicLong();
    private final AtomicLong nacked = new AtomicLong();
    private final AtomicLong returned = new AtomicLong();
    private final AtomicReference<Boolean> confirmsWarned = new AtomicReference<>(null);

    public RabbitEventPublisher(RabbitTemplate rabbit, JacksonEventCodec codec) {
        this(rabbit, codec, DEFAULT_CONFIRM_TIMEOUT);
    }

    public RabbitEventPublisher(RabbitTemplate rabbit, JacksonEventCodec codec, Duration confirmTimeout) {
        this.rabbit = Objects.requireNonNull(rabbit, "rabbit");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.confirmTimeoutMillis = Objects.requireNonNull(confirmTimeout, "confirmTimeout").toMillis();
        this.confirmsEnabled = publisherConfirmsEnabled(rabbit.getConnectionFactory());
        if (confirmsEnabled) {
            // 投递终态的两个来源：broker 确认（ack/nack）与 mandatory 退回。
            // 回调按 eventId 定位 pending；已完成的 future 二次完成是 no-op（退回先于确认到达）。
            rabbit.setConfirmCallback((correlation, ack, cause) -> {
                if (correlation == null) {
                    return;
                }
                CompletableFuture<Boolean> waiting = pending.get(correlation.getId());
                if (waiting == null) {
                    return;
                }
                if (ack) {
                    confirmed.incrementAndGet();
                    waiting.complete(true);
                } else {
                    nacked.incrementAndGet();
                    log.error("事件未被 broker 确认 eventId={} cause={}", correlation.getId(), cause);
                    waiting.complete(false);
                }
            });
            rabbit.setReturnsCallback(this::onReturned);
        }
    }

    /** 退回即失败：路由错误不可重试，落 outbox 死信由人工处理（见类注释第 4 条）。 */
    private void onReturned(org.springframework.amqp.core.ReturnedMessage returnedMessage) {
        returned.incrementAndGet();
        String eventId = Objects.toString(
                returnedMessage.getMessage().getMessageProperties().getHeader(HEADER_EVENT_ID), null);
        CompletableFuture<Boolean> waiting = eventId == null ? null : pending.get(eventId);
        if (waiting != null) {
            waiting.completeExceptionally(new IllegalStateException(
                    "事件被 broker 退回（路由不可达）routingKey=" + returnedMessage.getRoutingKey()
                            + " " + returnedMessage.getReplyText()));
        }
    }

    private static boolean publisherConfirmsEnabled(ConnectionFactory connectionFactory) {
        return connectionFactory instanceof CachingConnectionFactory caching
                && caching.isPublisherConfirms();
    }

    @Override
    public void send(String queueName, DomainEventEnvelope<?> envelope) throws TransportException {
        JacksonEventCodec.SealedEvent sealed;
        try {
            sealed = codec.seal(envelope);
        } catch (RuntimeException ex) {
            // 封装失败是本地缺陷，重投一万次也不会变好
            throw new TransportException("事件封装失败: " + envelope.eventId(), ex, false);
        }
        if (!confirmsEnabled) {
            if (confirmsWarned.compareAndSet(null, Boolean.FALSE)) {
                log.warn("RabbitMQ 连接工厂未开启 publisher-confirm-type=correlated，"
                        + "事件投递退化为发后即忘（生产/多副本必须开启）");
            }
            sendWithoutConfirm(queueName, sealed, envelope);
            return;
        }
        sendWithConfirm(queueName, sealed, envelope);
    }

    private void sendWithoutConfirm(String queueName, JacksonEventCodec.SealedEvent sealed,
                                    DomainEventEnvelope<?> envelope) throws TransportException {
        try {
            rabbit.send(queueName, toMessage(sealed, envelope));
        } catch (AmqpIOException | AmqpTimeoutException ex) {
            throw new TransportException("MQ 连接或超时: " + queueName, ex, true);
        } catch (AmqpException ex) {
            throw new TransportException("MQ 拒绝投递: " + queueName, ex, false);
        }
    }

    private void sendWithConfirm(String queueName, JacksonEventCodec.SealedEvent sealed,
                                 DomainEventEnvelope<?> envelope) throws TransportException {
        String eventId = envelope.eventId();
        CompletableFuture<Boolean> waiting = new CompletableFuture<>();
        pending.put(eventId, waiting);
        try {
            try {
                rabbit.send(queueName, toMessage(sealed, envelope),
                        new org.springframework.amqp.rabbit.connection.CorrelationData(eventId));
            } catch (AmqpIOException | AmqpTimeoutException ex) {
                throw new TransportException("MQ 连接或超时: " + queueName, ex, true);
            } catch (AmqpException ex) {
                throw new TransportException("MQ 拒绝投递: " + queueName, ex, false);
            }
            try {
                Boolean confirmedByBroker = waiting.get(confirmTimeoutMillis, TimeUnit.MILLISECONDS);
                if (!confirmedByBroker) {
                    // broker nack（持久化失败等）：可重试，outbox 退避重投
                    throw new TransportException("事件未被 broker 确认: " + eventId, true);
                }
            } catch (TimeoutException ex) {
                // 确认超时 = 结果未知：可重试；重复投递由消费侧 Inbox 吸收
                throw new TransportException("broker 确认超时(≥" + confirmTimeoutMillis + "ms): " + eventId, ex, true);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new TransportException("等待 broker 确认被中断: " + eventId, ex, true);
            } catch (java.util.concurrent.ExecutionException ex) {
                // mandatory 退回或未知失败：路由是配置错误，重投无意义 → 死信
                throw new TransportException("事件投递被退回: " + eventId + " 原因: " + ex.getCause().getMessage(),
                        ex.getCause(), false);
            }
        } finally {
            pending.remove(eventId);
        }
    }

    private static Message toMessage(JacksonEventCodec.SealedEvent sealed, DomainEventEnvelope<?> envelope) {
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(envelope.eventId());
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setContentType("application/octet-stream");
        properties.setPriority(priorityOf(envelope));
        properties.setHeader(HEADER_EVENT_ID, envelope.eventId());
        properties.setHeader(HEADER_EVENT_TYPE, envelope.eventType());
        properties.setHeader(HEADER_EVENT_VERSION, envelope.eventVersion());
        properties.setHeader(HEADER_AGGREGATE_TYPE, envelope.aggregateType());
        properties.setHeader(HEADER_AGGREGATE_ID, envelope.aggregateId());
        properties.setHeader(HEADER_PRODUCER, envelope.producer());
        properties.setHeader(HEADER_PAYLOAD_HASH, sealed.payloadHash());
        // 消费侧把 occurredAt 判成必填头（缺失即畸形报文 → DLX），这里就必须真的发出去：
        // 信封字段只有这一条上线路径，codec 那边不存在第二份可发的副本。
        properties.setHeader(HEADER_OCCURRED_AT, envelope.occurredAt().toString());
        if (envelope.tenantId() != null) {
            properties.setHeader(HEADER_TENANT_ID, Long.toHexString(envelope.tenantId()));
        }
        if (envelope.traceId() != null) {
            properties.setHeader(HEADER_TRACE_ID, envelope.traceId());
        }
        envelope.headers().forEach(properties::setHeader);
        return new Message(sealed.sealedPayload(), properties);
    }

    /**
     * AMQP 优先级 0~9——这是 {@code EventKind.Priority} 随消息带出去的忠实投影，
     * <b>不是 V2 的投递顺序机制</b>。
     *
     * <p>本轮在真 broker 上量过（台账 §66.8）：同一条 quorum 队列上先到 LOW(0)、后到 CRITICAL(9)，
     * 取回顺序就是 {@code [0, 9]}——quorum 按 FIFO 取，消息优先级不参与排序；而且 quorum 队列
     * 连 {@code x-max-priority} 都拒绝（{@code 406 PRECONDITION_FAILED - invalid arg 'x-max-priority'
     * … of queue type rabbit_quorum_queue}），也就是说这个能力没有"打开"的选项。
     * 拓扑侧那条常驻判据（{@code V2EventBackedE2EIT:154}：16 条队列都不许带 x-max-priority）
     * 早就为这颗雷立过牌子。
     *
     * <p>资金事件不被通知/统计拖慢，靠的是"每个 Category 一条独立队列"这层结构
     * （见 {@code EventKind.Category} 与 {@code EventKind:9} 的口径），不是这个字段。
     * 谁要按优先级重排投递，得先换队列类型或加独立队列，改这里的映射不会有任何效果。
     */
    private static int priorityOf(DomainEventEnvelope<?> envelope) {
        return switch (envelope.kind().priority()) {
            case CRITICAL -> 9;
            case HIGH -> 6;
            case NORMAL -> 3;
            case LOW -> 0;
        };
    }

    // ---------------------------------------------------------------- 诊断读数

    /** 累计被 broker 确认的条数（仅 confirm 路径）。 */
    public long confirmedCount() {
        return confirmed.get();
    }

    /** 累计被 broker 拒绝（nack）的条数：非零即 broker 侧持久化故障，需要告警。 */
    public long nackedCount() {
        return nacked.get();
    }

    /** 累计被 mandatory 退回的条数：非零即路由配置漂移，需要人工处理。 */
    public long returnedCount() {
        return returned.get();
    }
}
