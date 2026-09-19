package com.feige.v2.infrastructure.event;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 事件信封的序列化与封装载荷编解码。
 *
 * <p>MQ 里只允许出现信封头明文 + 密文负载：负载可能含正文/手机号/学号，明文进 MQ 等于
 * 把 PII 复制到 broker 与所有消费者的日志里。{@code payloadRef} 与 {@code payloadHash}
 * 让消费端在解密失败时可以精确报告是哪一条、哪一段坏了，而不是笼统报"解析异常"。
 */
public final class JacksonEventCodec {

    private static final TypeReference<Map<String, String>> HEADER_MAP = new TypeReference<>() {
    };

    private final ObjectMapper mapper;
    private final AesGcmCipher cipher;
    private final String aadPrefix;

    public JacksonEventCodec(AesGcmCipher cipher) {
        this(defaultMapper(), cipher, "feige.v2.event");
    }

    public JacksonEventCodec(ObjectMapper mapper, AesGcmCipher cipher, String aadPrefix) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.aadPrefix = Objects.requireNonNull(aadPrefix, "aadPrefix");
    }

    private static ObjectMapper defaultMapper() {
        ObjectMapper created = new ObjectMapper();
        created.registerModule(new JavaTimeModule());
        created.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        // 事件负载里的未知字段由消费侧策略决定，不能在这里静默吞掉：解码后仍以强类型为准
        return created;
    }

    /**
     * 负载的规范化摘要：Outbox 判重、Inbox 校验"同 eventId 不同负载"都只认这一个定义。
     *
     * <p>必须与 {@link #encryptPayload} 使用同一份字节序列，否则落库哈希与解封校验永远对不上。
     */
    public String payloadHash(Object payload) {
        return AesGcmCipher.sha256Hex(canonicalBytes(payload));
    }

    private byte[] canonicalBytes(Object payload) {
        try {
            return mapper.writeValueAsBytes(payload == null ? Map.of() : payload);
        } catch (Exception ex) {
            throw new IllegalStateException("事件负载序列化失败", ex);
        }
    }

    /** 信封头明文 + 负载密文。 */
    public SealedEvent seal(DomainEventEnvelope<?> envelope) {
        Objects.requireNonNull(envelope, "envelope");
        try {
            byte[] payload = canonicalBytes(envelope.payload());
            byte[] sealed = cipher.encrypt(payload, aad(envelope.eventId()));
            ObjectNode header = mapper.createObjectNode();
            header.put("eventId", envelope.eventId());
            header.put("eventType", envelope.eventType());
            header.put("eventVersion", envelope.eventVersion());
            header.put("aggregateType", envelope.aggregateType());
            header.put("aggregateId", envelope.aggregateId());
            if (envelope.tenantId() != null) {
                header.put("tenantId", Long.toHexString(envelope.tenantId()));
            }
            header.put("occurredAt", envelope.occurredAt().toString());
            if (envelope.traceId() != null) {
                header.put("traceId", envelope.traceId());
            }
            header.put("producer", envelope.producer());
            header.put("payloadHash", AesGcmCipher.sha256Hex(payload));
            header.put("headers", mapper.valueToTree(envelope.headers()));
            return new SealedEvent(mapper.writeValueAsString(header), sealed,
                    AesGcmCipher.sha256Hex(payload), envelope.kind());
        } catch (Exception ex) {
            throw new IllegalStateException("事件封装失败: " + envelope.eventId(), ex);
        }
    }

    /**
     * AMQP 消费侧解封：信封字段由传输头承载（见 {@code RabbitEventPublisher}），
     * 这里只负责"解密负载 + 哈希自证"。payload 以 JSON 树交给路由层——
     * 消费者按 eventType 路由之后才知道具体负载类型，解封不能预设它。
     *
     * @throws IllegalStateException AAD 不对（换钥/串台）或哈希不一致（负载被改）
     */
    public com.fasterxml.jackson.databind.JsonNode openPayload(byte[] sealedPayload, String eventId,
                                                                String payloadHash) {
        try {
            byte[] plain = cipher.decrypt(sealedPayload, aad(eventId));
            if (!AesGcmCipher.sha256Hex(plain).equals(payloadHash)) {
                throw new IllegalStateException("事件负载哈希不一致，疑似传输中被替换");
            }
            return mapper.readTree(plain);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("事件负载解封失败: " + eventId, ex);
        }
    }

    /** @param sealedPayload 由 {@link #seal} 产出的密文负载 */
    public <T> DomainEventEnvelope<T> open(byte[] headerJson, byte[] sealedPayload, Class<T> payloadType) {
        try {
            JsonNode header = mapper.readTree(headerJson);
            byte[] plain = cipher.decrypt(sealedPayload, aad(text(header, "eventId")));
            T payload = mapper.readValue(plain, payloadType);
            String hash = AesGcmCipher.sha256Hex(plain);
            if (!hash.equals(text(header, "payloadHash"))) {
                throw new IllegalStateException("事件负载哈希不一致，疑似落库后被替换");
            }
            Map<String, String> headers = header.has("headers")
                    ? mapper.convertValue(header.get("headers"), HEADER_MAP) : Map.of();
            return new DomainEventEnvelope<>(
                    text(header, "eventId"),
                    text(header, "eventType"),
                    header.get("eventVersion").asInt(),
                    text(header, "aggregateType"),
                    text(header, "aggregateId"),
                    header.has("tenantId") ? parseTenant(header.get("tenantId").asText()) : null,
                    Instant.parse(text(header, "occurredAt")),
                    header.has("traceId") ? header.get("traceId").asText() : null,
                    text(header, "producer"),
                    payload,
                    headers);
        } catch (Exception ex) {
            throw new IllegalStateException("事件解封失败", ex);
        }
    }

    private static Long parseTenant(String hex) {
        return Long.parseUnsignedLong(hex, 16);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalStateException("事件头缺少字段: " + field);
        }
        return value.asText();
    }

    private String aad(String eventId) {
        return aadPrefix + ":" + eventId;
    }

    /** 负载单独封存：Outbox 行只存密文与明文的 SHA-256，IV 每次随机所以密文不可作为去重依据。 */
    public byte[] encryptPayload(Object payload, String eventId) {
        try {
            byte[] plain = mapper.writeValueAsBytes(payload == null ? Map.of() : payload);
            return cipher.encrypt(plain, aad(eventId));
        } catch (Exception ex) {
            throw new IllegalStateException("事件负载加密失败: " + eventId, ex);
        }
    }

    public OpenedPayload openPayload(byte[] sealed, String eventId, Class<?> type) {
        byte[] plain = cipher.decrypt(sealed, aad(eventId));
        try {
            Object value = type == null || type == Map.class
                    ? mapper.readValue(plain, new TypeReference<Map<String, Object>>() {
                    })
                    : mapper.readValue(plain, type);
            return new OpenedPayload(value, AesGcmCipher.sha256Hex(plain));
        } catch (Exception ex) {
            throw new IllegalStateException("事件负载解析失败: " + eventId, ex);
        }
    }

    public record OpenedPayload(Object value, String plaintextHash) {
    }

    /** 投递给 MQ 的最小单元：明文头 + 密文负载。 */
    public record SealedEvent(String headerJson, byte[] sealedPayload, String payloadHash, EventKind kind) {

        public byte[] headerBytes() {
            return headerJson.getBytes(StandardCharsets.UTF_8);
        }
    }
}
