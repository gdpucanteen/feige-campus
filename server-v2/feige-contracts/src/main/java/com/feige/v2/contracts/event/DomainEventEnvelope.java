package com.feige.v2.contracts.event;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * V2 统一事件信封（主执行文档 附录A §5.4）。
 *
 * <p>规则：{@code eventId} 由 UUIDv7 生成且全局唯一；消费者以 {@code eventId} 作为 Inbox 唯一键，
 * 禁止从业务字段拼接消息 ID。{@code eventVersion} 只做递增，字段变更必须升版本而不是改语义。
 * 队列与优先级由 {@link EventKind} 决定，资金事件不得被普通通知阻塞。
 *
 * <p>"禁止拼接"这条不是风格问题，而是存储决定的：{@code outbox_event.id} 是 BINARY(16) 主键，
 * 由 {@code eventId} 编码而来，非 UUID 的键在真实装配下直接把业务事务打断（曾让 DM/评论回复/
 * 关注/点赞四类通知 100% 500，台账 §32.1 → §34）。所以这里在构造期就把形态校住——
 * 让写错的人在单测里看见，而不是让线上事务替他看见。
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
        requireCanonicalUuid(eventId);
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

    /**
     * 只校"能不能被 BINARY(16) 无损编码"这一件事：规范形态的 UUID 字符串。
     *
     * <p>不校验版本号（v7 由 {@code PublicId} 在生成处保证）——存储侧要的是可逆的定长键，
     * 多校一层版本会把"用 UUIDv4 造的测试事件"也一起挡掉，而那不是这条规则要防的东西。
     * 反过来，{@code "dm:" + id}、{@code id + ":reply"} 这类拼接串、以及
     * {@code UUID.fromString} 会宽容接受的省略/大写/花括号形态，一律在这里挡下。
     */
    private static void requireCanonicalUuid(String eventId) {
        UUID parsed;
        try {
            parsed = UUID.fromString(eventId);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "eventId 必须是 UUID 字符串，禁止从业务字段拼接消息 ID: " + eventId, ex);
        }
        if (!parsed.toString().equals(eventId)) {
            throw new IllegalArgumentException("eventId 必须是规范形态的小写 UUID 字符串（否则 BINARY(16) "
                    + "主键与 Inbox 去重键不能双向还原）: " + eventId);
        }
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
