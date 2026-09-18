package com.feige.v2.money.port;

import java.time.Instant;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;

/**
 * 领域事件出口。
 *
 * <p>实现方（infrastructure）必须在<b>同一事务</b>内把事件写入 outbox 表，由 relay 投递；
 * 资金事件 {@link EventKind#requiresDurableDelivery()} 为真，禁止"先发 MQ 再提交事务"。
 * 本端口不提供任何 fire-and-forget 语义。
 */
public interface DomainEventPublisher {

    void publish(DomainEventEnvelope<?> event);

    default <T> void publish(EventKind kind, PublicId eventId, PublicId aggregateId, Long tenantId,
                             Instant occurredAt, String traceId, T payload) {
        publish(DomainEventEnvelope.of(kind, eventId.value(), aggregateId.value(), tenantId, occurredAt, traceId,
                payload));
    }
}
