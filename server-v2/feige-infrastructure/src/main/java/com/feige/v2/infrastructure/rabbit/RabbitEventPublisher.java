package com.feige.v2.infrastructure.rabbit;

import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.platform.port.EventTransport;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * RabbitMQ 事件投递（附录B Task 6 的 {@code RabbitEventPublisher}）。
 *
 * <p>三条硬规则：
 * 1) 消息持久化 + mandatory，队列必须声明成 quorum queue（参数变更需删队列重建，见发布手册）；
 * 2) MQ 里只允许出现密文负载，信封头进 AMQP header，便于 broker 侧检索而不泄漏 PII。
 *    "进 AMQP header"是**契约**而不是一句描述：{@link RabbitEventConsumer#decode} 逐个头判必填，
 *    少发任何一个都会被判成畸形报文直接进 DLX——尤其是 {@link #HEADER_OCCURRED_AT}，
 *    它由 {@link JacksonEventCodec#seal} 写进 headerJson，而 headerJson 在这条链路上根本不上线，
 *    所以必须由本类显式发出去（配对关系由 {@code RabbitEventPublisherConsumerRoundTripTest} 钉住）；
 * 3) 只有连接/超时类异常算可重试，其余（路由不存在、序列化失败）立即失败进死信，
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
     * {@link JacksonEventCodec} 的信封头块与消费侧 {@link RabbitEventConsumer#decode} 都按这个名字读，
     * 改名要三侧同步，收益为零。
     */
    public static final String HEADER_OCCURRED_AT = "occurredAt";

    private final RabbitTemplate rabbit;
    private final JacksonEventCodec codec;

    public RabbitEventPublisher(RabbitTemplate rabbit, JacksonEventCodec codec) {
        this.rabbit = Objects.requireNonNull(rabbit, "rabbit");
        this.codec = Objects.requireNonNull(codec, "codec");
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
        try {
            rabbit.send(queueName, toMessage(sealed, envelope));
        } catch (AmqpIOException | AmqpTimeoutException ex) {
            throw new TransportException("MQ 连接或超时: " + queueName, ex, true);
        } catch (AmqpException ex) {
            throw new TransportException("MQ 拒绝投递: " + queueName, ex, false);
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
        // headerJson 里那一份在这条链路上不落线。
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

    /** AMQP 优先级 0~9；资金事件必须排在通知/统计前面，否则会被普通消息阻塞。 */
    private static int priorityOf(DomainEventEnvelope<?> envelope) {
        return switch (envelope.kind().priority()) {
            case CRITICAL -> 9;
            case HIGH -> 6;
            case NORMAL -> 3;
            case LOW -> 0;
        };
    }
}
