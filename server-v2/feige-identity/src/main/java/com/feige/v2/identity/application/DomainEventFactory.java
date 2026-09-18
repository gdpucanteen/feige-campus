package com.feige.v2.identity.application;

import java.security.SecureRandom;
import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 事件信封工厂：统一 eventId / occurredAt / traceId 的来源。
 *
 * <p>集中在这里有两个理由：
 * <ul>
 *   <li>{@code eventId} 必须是 UUIDv7 且全局唯一（消费者拿它做 Inbox 去重键），
 *       任何"从业务字段拼消息 ID"的做法都会在学号重复或状态回环时撞键；</li>
 *   <li>{@code occurredAt} 只能来自 {@link TimeProvider}，否则测试无法冻结时间，
 *       事件时间也会随实例时钟漂移。</li>
 * </ul>
 */
public final class DomainEventFactory {

    private final TimeProvider time;
    private final SecureRandom random = new SecureRandom();

    public DomainEventFactory(TimeProvider time) {
        this.time = Objects.requireNonNull(time, "time");
    }

    public <T> DomainEventEnvelope<T> create(EventKind kind,
                                             String aggregateId,
                                             Long tenantId,
                                             String traceId,
                                             T payload) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(payload, "payload");
        PublicId eventId = PublicId.random(time.now().toEpochMilli(), random);
        return DomainEventEnvelope.of(kind, eventId.value(), aggregateId, tenantId, time.now(), traceId, payload);
    }

    /** PublicId 作为事件与实体的对外标识。 */
    public PublicId nextId() {
        return PublicId.random(time.now().toEpochMilli(), random);
    }
}
