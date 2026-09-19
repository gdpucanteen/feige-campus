package com.feige.v2.bootstrap.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 事件负载字段提取的唯一入口（消费侧）。
 *
 * <p>负载在 MQ 里是信封 + JSON 树（见 {@code RabbitEventConsumer}），消费处理器按
 * {@code eventType} 路由后从这里取字段。<b>缺字段/字段形状不对一律抛
 * {@code VALIDATION_FAILED}</b>——它在 {@code InboxConsumerTemplate} 的分类里是
 * <b>不可重试</b>错误，事件带死信行进死信表：负载不符合契约是登记表与生产者的漂移，
 * 重试一万次也不会长出字段来，绝不允许吞掉或无限重投。
 */
public final class EventPayloads {

    private EventPayloads() {
    }

    /** 消费路径的负载恒为 JSON 树；不是即契约损坏（死信），不做静默转换。 */
    public static JsonNode payloadOf(DomainEventEnvelope<?> envelope) {
        if (!(envelope.payload() instanceof JsonNode payload)) {
            throw ErrorCode.VALIDATION_FAILED
                    .of("事件负载不是 JSON 树，无法解释: " + envelope.eventType() + "@" + envelope.eventId());
        }
        return payload;
    }

    public static String requireText(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("事件负载缺少字段 " + field);
        }
        return value.asText();
    }

    public static String optionalText(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    public static long requireLong(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || value.isNull()) {
            throw ErrorCode.VALIDATION_FAILED.of("事件负载缺少字段 " + field);
        }
        return value.asLong();
    }

    public static PublicId requirePublicId(JsonNode payload, String field) {
        String text = requireText(payload, field);
        return parsePublicId(text, field);
    }

    public static PublicId parsePublicId(String text, String field) {
        try {
            return PublicId.parse(text);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("事件负载字段 " + field + " 不是合法 PublicId: " + text);
        }
    }

    /** 通知事实行 {@code tenant_id NOT NULL}：信封没带租户就无法落事实，按坏消息进死信。 */
    public static long requireTenant(DomainEventEnvelope<?> envelope) {
        Long tenantId = envelope.tenantId();
        if (tenantId == null || tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("事件缺少 tenantId，无法落通知事实: " + envelope.eventId());
        }
        return tenantId;
    }
}
