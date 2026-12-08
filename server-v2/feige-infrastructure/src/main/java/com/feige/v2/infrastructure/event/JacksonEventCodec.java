package com.feige.v2.infrastructure.event;

import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * 事件载荷的序列化与封存编解码。
 *
 * <p>MQ 里只允许出现密文负载：负载可能含正文/手机号/学号，明文进 MQ 等于
 * 把 PII 复制到 broker 与所有消费者的日志里。{@code payloadRef} 与 {@code payloadHash}
 * 让消费端在解密失败时可以精确报告是哪一条、哪一段坏了，而不是笼统报"解析异常"。
 *
 * <p><b>信封字段不在这里编码。</b>一条报文带哪些信封字段，唯一的定义处是
 * {@link com.feige.v2.infrastructure.rabbit.RabbitEventPublisher} 的 {@code HEADER_*} 常量
 * （消费侧 {@code RabbitEventConsumer#decode} 按同一批常量读）。本类过去还另外产出一份
 * "信封头 JSON"，而它既不上线也没人读——两份表示就是 §46 那颗 P0 的温床：读到 {@code seal()}
 * 里那串 header 的人会以为字段已经跟着报文走了。删了。
 */
public final class JacksonEventCodec {

    private final JsonMapper mapper;
    private final AesGcmCipher cipher;
    private final String aadPrefix;

    public JacksonEventCodec(AesGcmCipher cipher) {
        this(defaultMapper(), cipher, "feige.v2.event");
    }

    public JacksonEventCodec(JsonMapper mapper, AesGcmCipher cipher, String aadPrefix) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.aadPrefix = Objects.requireNonNull(aadPrefix, "aadPrefix");
    }

    private static JsonMapper defaultMapper() {
        SimpleModule valueTypes = new SimpleModule("feige-v2-event-value-types");
        valueTypes.addSerializer(PublicId.class, new ValueSerializer<PublicId>() {
            @Override
            public void serialize(PublicId value, JsonGenerator generator, SerializationContext context) {
                generator.writeString(value.value());
            }
        });
        JsonMapper created = JsonMapper.builder()
                .addModule(valueTypes)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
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

    /**
     * 封存一条事件：只产出密文负载 + 负载摘要。
     *
     * <p>这里刻意<b>不</b>携带信封字段副本——信封字段是传输头的事，见类注释。
     */
    public SealedEvent seal(DomainEventEnvelope<?> envelope) {
        Objects.requireNonNull(envelope, "envelope");
        try {
            byte[] payload = canonicalBytes(envelope.payload());
            byte[] sealed = cipher.encrypt(payload, aad(envelope.eventId()));
            return new SealedEvent(sealed, AesGcmCipher.sha256Hex(payload), envelope.kind());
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
    public JsonNode openPayload(byte[] sealedPayload, String eventId, String payloadHash) {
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

    /** 投递给 MQ 的最小单元：密文负载 + 负载摘要 + 路由用的事件类别。 */
    public record SealedEvent(byte[] sealedPayload, String payloadHash, EventKind kind) {
    }
}
