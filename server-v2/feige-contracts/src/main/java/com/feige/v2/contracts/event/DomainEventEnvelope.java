package com.feige.v2.contracts.event;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * V2 统一事件信封（主执行文档 附录A §5.4）。
 *
 * <p>规则：{@code eventId} 由 UUIDv7 生成且全局唯一；消费者以 {@code eventId} 作为 Inbox 唯一键，
 * 禁止从业务字段拼接消息 ID。{@code eventVersion} 只做递增，字段变更必须升版本而不是改语义。
 * 队列与优先级由 {@link EventKind} 决定，资金事件不得被普通通知阻塞。
 */
public record DomainEventEnvelope<T>(
        String eventId,
        String eventType,
        int eventVersion,
        String aggregateType,
        String aggregateId,
        Long tenantId,
        Instant occurredAt,
        String traceId,
        String producer,
        T payload,
        Map<String, String> headers) {

    public DomainEventEnvelope {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(producer, "producer");
        if (eventVersion < 1) {
            throw new IllegalArgumentException("事件版本必须 >= 1");
        }
        // 未在 EventKind 登记的事件不允许构造：防止各模块私自定义事件类型绕过契约矩阵。
        EventKind.resolve(eventType, eventVersion);
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public static <T> DomainEventEnvelope<T> of(EventKind kind,
                                                String eventId,
                                                String aggregateId,
                                                Long tenantId,
                                                Instant occurredAt,
                                                String traceId,
                                                T payload) {
        Objects.requireNonNull(kind, "kind");
        return new DomainEventEnvelope<>(eventId, kind.eventType(), kind.eventVersion(), kind.aggregateType(),
                aggregateId, tenantId, occurredAt, traceId, kind.producer(), payload, Map.of());
    }

    public EventKind kind() {
        return EventKind.resolve(eventType, eventVersion);
    }
}
