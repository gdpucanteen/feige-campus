package com.feige.v2.infrastructure.rabbit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import tools.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import org.springframework.amqp.core.Message;

/**
 * {@link RabbitEventPublisher} 的镜像半区：把 AMQP 报文解回
 * {@link DomainEventEnvelope}（负载为 JSON 树，处理器按 eventType 路由后再解释）。
 *
 * <p>解码失败分两类，消费层据此走不同的死信路径：
 * <ul>
 *   <li><b>缺头/未知事件类型</b>（{@link MalformedEventException}）：无法可靠入 Inbox
 *       ——没有 eventId 就没有幂等键；直接 basicNack(requeue=false) 交 DLX；</li>
 *   <li><b>解密/哈希失败</b>（{@code DecodingException} 之外的一切 IllegalStateException 包装）：
 *       eventId 可用，仍应走 Inbox → 死信<b>表</b>（可复核），而不是让 broker 无限重投。</li>
 * </ul>
 */
public final class RabbitEventConsumer {

    private final JacksonEventCodec codec;

    public RabbitEventConsumer(JacksonEventCodec codec) {
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    public record Decoded(DomainEventEnvelope<JsonNode> envelope, String payloadHash, String queueName) {
    }

    /** 报文缺必需头或事件类型未登记：无法建立 Inbox 幂等事实，只能交 DLX。 */
    public static final class MalformedEventException extends IllegalArgumentException {

        public MalformedEventException(String message) {
            super(message);
        }
    }

    /**
     * 负载解封失败（AAD 不对/换钥/哈希不一致/负载损坏）：报文头与事件类型已全部解析成功，
     * 只有 payload 拿不到。eventId 可用 ⇒ 消费层必须走 Inbox→死信<b>表</b>（可复核）并按 DEAD
     * 确认，绝不许落到"不 ack 不 nack"的无限重投分支（D-B26-001）。
     */
    public static final class PayloadUnsealFailure extends IllegalStateException {

        private final String eventId;
        private final String eventType;
        private final int eventVersion;
        private final String payloadHash;

        PayloadUnsealFailure(String message, String eventId, String eventType, int eventVersion,
                             String payloadHash, Throwable cause) {
            super(message, cause);
            this.eventId = Objects.requireNonNull(eventId, "eventId");
            this.eventType = Objects.requireNonNull(eventType, "eventType");
            this.eventVersion = eventVersion;
            this.payloadHash = payloadHash;
        }

        public String eventId() {
            return eventId;
        }

        public String eventType() {
            return eventType;
        }

        public int eventVersion() {
            return eventVersion;
        }

        public String payloadHash() {
            return payloadHash;
        }
    }

    public Decoded decode(Message message, String queueName) {
        Objects.requireNonNull(message, "message");
        Map<String, Object> rawHeaders = message.getMessageProperties().getHeaders();
        Map<String, String> headers = new LinkedHashMap<>();
        rawHeaders.forEach((name, value) -> {
            if (value != null) {
                headers.put(name, String.valueOf(value));
            }
        });
        String eventId = requireHeader(headers, RabbitEventPublisher.HEADER_EVENT_ID);
        // 事件 ID 同时是 outbox 的 BINARY(16) 主键与 Inbox 幂等键：形态错的报文永远不可能变合法。
        // 必须归到畸形报文这一族交 DLX——落到容器侧"非畸形失败"的 RuntimeException 分支会变成
        // "不 ack 不 nack"的无限重投（见 V2EventConsumerConfiguration 的分支划分）。
        if (!DomainEventEnvelope.isCanonicalEventId(eventId)) {
            throw new MalformedEventException("事件 ID 不是规范 UUID，无法建立 Inbox 幂等键: " + eventId);
        }
        String eventType = requireHeader(headers, RabbitEventPublisher.HEADER_EVENT_TYPE);
        String versionText = requireHeader(headers, RabbitEventPublisher.HEADER_EVENT_VERSION);
        String payloadHash = requireHeader(headers, RabbitEventPublisher.HEADER_PAYLOAD_HASH);
        int eventVersion;
        try {
            eventVersion = Integer.parseInt(versionText);
        } catch (NumberFormatException ex) {
            throw new MalformedEventException("事件版本不是整数: " + versionText);
        }
        // 未登记的事件不允许进入消费链路：这是 EventKind 契约矩阵的消费侧闸门。
        EventKind kind;
        try {
            kind = EventKind.resolve(eventType, eventVersion);
        } catch (IllegalArgumentException ex) {
            throw new MalformedEventException("未登记的事件: " + eventType + "@" + eventVersion);
        }
        JsonNode payload;
        try {
            payload = codec.openPayload(message.getBody(), eventId, payloadHash);
        } catch (IllegalStateException unseal) {
            // 解封失败但事件身份已解析齐备：类型化上抛，让消费层走 Inbox→死信表而不是无限重投。
            throw new PayloadUnsealFailure(unseal.getMessage(), eventId, eventType, eventVersion, payloadHash,
                    unseal);
        }
        String aggregateType = headerOrNull(headers, RabbitEventPublisher.HEADER_AGGREGATE_TYPE);
        String aggregateId = headerOrNull(headers, RabbitEventPublisher.HEADER_AGGREGATE_ID);
        if (aggregateType == null || aggregateId == null) {
            throw new MalformedEventException("事件缺少聚合定位头: " + eventId);
        }
        // 租户头是 decode 链上最后一个不可信入口：外来/被篡改报文的头值可以任意，
        // 裸 NFE 会在容器侧落进"不 ack 不 nack"分支，每条坏报文永久占一个 prefetch 槽位。
        String tenantHeader = headers.get(RabbitEventPublisher.HEADER_TENANT_ID);
        Long tenantId;
        try {
            tenantId = tenantHeader == null ? null : Long.parseUnsignedLong(tenantHeader, 16);
        } catch (NumberFormatException malformedTenant) {
            throw new MalformedEventException("租户头不是十六进制数值: " + eventId);
        }
        String occurredAtHeader = headers.get(RabbitEventPublisher.HEADER_OCCURRED_AT);
        if (occurredAtHeader == null || occurredAtHeader.isBlank()) {
            throw new MalformedEventException("事件缺少 occurredAt 头: " + eventId);
        }
        java.time.Instant occurredAt;
        try {
            occurredAt = java.time.Instant.parse(occurredAtHeader);
        } catch (Exception ex) {
            throw new MalformedEventException("occurredAt 不是合法时刻: " + occurredAtHeader);
        }
        String producer = headerOrNull(headers, RabbitEventPublisher.HEADER_PRODUCER);
        DomainEventEnvelope<JsonNode> envelope = new DomainEventEnvelope<>(eventId, kind.eventType(),
                kind.eventVersion(), aggregateType, aggregateId, tenantId, occurredAt,
                headers.get(RabbitEventPublisher.HEADER_TRACE_ID),
                producer == null ? kind.producer() : producer, payload, Map.of());
        return new Decoded(envelope, payloadHash, queueName);
    }

    private static String requireHeader(Map<String, String> headers, String name) {
        String value = headers.get(name);
        if (value == null || value.isBlank()) {
            throw new MalformedEventException("事件缺少必需头 " + name);
        }
        return value;
    }

    private static String headerOrNull(Map<String, String> headers, String name) {
        String value = headers.get(name);
        return value == null || value.isBlank() ? null : value;
    }
}
